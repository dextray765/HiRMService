// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class AppKiller {
    private static final String TAG = "HiRM.AppKiller";

    private final Context context;
    private final ActivityManager am;

    AppKiller(Context context) {
        this.context = context;
        am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
    }

    void forceStop(String pkg) {
        Hidden.call(am, "forceStopPackage", pkg);
    }

    /** Force-stops every running non-persistent app except the whitelist and live wallpapers. */
    void killForSuspend() {
        boolean thirdParty = "true".equals(Hidden.prop("ro.thirdparty.dhcp", "false"));
        Set<String> keep = new HashSet<>(Arrays.asList(context.getResources().getStringArray(
                thirdParty ? R.array.keep_on_suspend_thirdparty : R.array.keep_on_suspend)));
        keep.add("android");
        keep.add(context.getPackageName());

        List<ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
        if (processes == null) return;
        Set<String> victims = new HashSet<>();
        for (ActivityManager.RunningAppProcessInfo p : processes) {
            // Bit 1 of the hidden "flags" field is RunningAppProcessInfo.FLAG_PERSISTENT.
            int flags = 0;
            try {
                flags = p.getClass().getField("flags").getInt(p);
            } catch (ReflectiveOperationException e) {
                Log.w(TAG, "cannot read process flags", e);
            }
            if ((flags & 2) != 0 || keep.contains(p.processName)) {
                keep.addAll(Arrays.asList(p.pkgList));
            } else {
                victims.addAll(Arrays.asList(p.pkgList));
            }
        }
        victims.removeAll(keep);
        for (String pkg : victims) {
            if (isPersistent(pkg) || isLiveWallpaper(pkg)) continue;
            Log.i(TAG, "stopping " + pkg);
            forceStop(pkg);
        }
    }

    private boolean isPersistent(String pkg) {
        try {
            ApplicationInfo ai = context.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_PERSISTENT) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    private boolean isLiveWallpaper(String pkg) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(pkg, PackageManager.GET_CONFIGURATIONS);
            if (info.reqFeatures != null) {
                for (FeatureInfo f : info.reqFeatures) {
                    if (PackageManager.FEATURE_LIVE_WALLPAPER.equals(f.name)) return true;
                }
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // uninstalled meanwhile
        }
        return false;
    }
}
