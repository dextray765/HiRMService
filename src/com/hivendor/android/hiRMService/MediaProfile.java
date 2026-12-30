// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.util.Log;
import java.util.Arrays;
import java.util.List;

/** ION pool, page cache and process limit tuning for video apps. */
final class MediaProfile {
    private static final String TAG = "HiRM.Media";
    private static final String NETFLIX = "com.netflix.ninja";
    private static final String YOUTUBE = "com.google.android.youtube.tv";
    private static final String MOVIES = "com.google.android.videos";
    private static final String SMARTTUBE = "org.smarttube.stable";
    private static final String LAUNCHER = "com.google.android.tvlauncher";
    private static final List<String> VIDEO_APPS =
            Arrays.asList(NETFLIX, YOUTUBE, MOVIES, SMARTTUBE,
                    "com.google.android.exoplayer.demo");
    private static final String POOL_LIMIT = "/proc/sys/vm/ion_pool_limit";
    private static final String DROP_CACHES = "/proc/sys/vm/drop_caches";

    private final ActivityManager am;
    private final Handler handler;
    private final SysHal sys;
    private final AppKiller killer;
    private String cacheSize;

    private final Runnable periodicDrop = new Runnable() {
        @Override public void run() {
            sys.write(DROP_CACHES, "3");
            handler.postDelayed(this, 12_000);
        }
    };

    MediaProfile(Context context, Handler handler, SysHal sys, AppKiller killer) {
        am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        this.handler = handler;
        this.sys = sys;
        this.killer = killer;
    }

    void onTopApp(String previous, String current) {
        if (MOVIES.equals(previous)) {
            handler.removeCallbacks(periodicDrop);
            restoreProcessLimit();
        }
        if (MOVIES.equals(current)) {
            String product = Hidden.prop("ro.product.name", "");
            if (product.equals("Mars") || product.equals("Jupiter")) handler.post(periodicDrop);
            setProcessLimit(0);
        }

        boolean video = VIDEO_APPS.contains(current);
        Hidden.setProp("hiaudio.volchanged.broadcast.disable", String.valueOf(video));
        if (video) {
            prepareForVideo(current);
        } else if (!LAUNCHER.equals(current)) {
            cacheSize = "0x3600000";
            sys.write(POOL_LIMIT, cacheSize);
            sys.ionAlloc(16);
            restoreProcessLimit();
        }
    }

    private void prepareForVideo(String app) {
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mem);
        if (mem.availMem > 600L * 1024 * 1024) {
            resizePool("0xF000000", 0xF000000);
            return;
        }
        String size = Hidden.prop("ro.config.hi.cachesize", "209715200");
        int bytes;
        try {
            bytes = Integer.decode(size);
        } catch (NumberFormatException e) {
            Log.w(TAG, "bad ro.config.hi.cachesize: " + size);
            size = "209715200";
            bytes = 209715200;
        }
        if (NETFLIX.equals(app)) {
            killer.forceStop(YOUTUBE);
            killer.forceStop(MOVIES);
            // Limit (220 MiB) and preallocation (180 MiB) differ in the stock service too.
            size = "0xDC00000";
            bytes = 0xB400000;
        } else if (YOUTUBE.equals(app)) {
            killer.forceStop(MOVIES);
        } else if (MOVIES.equals(app)) {
            killer.forceStop(YOUTUBE);
        }
        resizePool(size, bytes);
        setProcessLimit(0);
    }

    private void resizePool(String limit, int bytes) {
        if (limit.equals(cacheSize)) return;
        cacheSize = limit;
        sys.write(DROP_CACHES, "3");
        sys.write(POOL_LIMIT, limit);
        sys.ionAlloc(bytes);
    }

    private void restoreProcessLimit() {
        setProcessLimit("critical".equals(Hidden.prop("ro.lr.ram_level", "")) ? 2 : -1);
    }

    private void setProcessLimit(int limit) {
        Object service = Hidden.callStatic("android.app.ActivityManager", "getService");
        Hidden.call(service, "setProcessLimit", limit);
    }
}
