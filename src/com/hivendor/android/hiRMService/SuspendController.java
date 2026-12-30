// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Handler;
import android.os.PowerManager;
import android.util.Log;

/** Implements the four persist.suspend.mode variants on screen off/on. */
final class SuspendController extends BroadcastReceiver {
    private static final String TAG = "HiRM.Suspend";
    private static final String GOVERNOR = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor";
    private static final String INPUT_BLOCK = "/proc/inputblock/status";

    private final Context context;
    private final Handler handler;
    private final SysHal sys;
    private final DisplayHal display = new DisplayHal();
    private final Radios radios;
    private final AppKiller killer;
    private final PowerManager power;
    private final AudioManager audio;
    private final PowerManager.WakeLock wakeLock;

    private boolean smartSuspended;
    private boolean firstScreenOn = true;

    SuspendController(Context context, Handler handler, SysHal sys, AppKiller killer) {
        this.context = context;
        this.handler = handler;
        this.sys = sys;
        this.killer = killer;
        radios = new Radios(context, handler, sys);
        power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG);
        wakeLock.setReferenceCounted(false);
    }

    void register() {
        radios.register();
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        context.registerReceiver(this, f, null, handler);
    }

    void release() {
        context.unregisterReceiver(this);
        radios.unregister();
        if (wakeLock.isHeld()) wakeLock.release();
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        boolean off = Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
        // Ignore stale broadcasts when the screen has already flipped back.
        if (off == power.isInteractive()) return;
        String mode = Hidden.prop("persist.suspend.mode", "deep_restart");
        Log.i(TAG, (off ? "screen off, " : "screen on, ") + mode);
        if (off) suspend(mode);
        else resume(mode);
    }

    private void suspend(String mode) {
        sys.setSuspendMode(mode);
        wakeLock.acquire();
        switch (mode) {
            case "smart_suspend":
                smartSuspend();
                // The stock service holds the wake lock for the whole smart
                // suspend and does not run radio teardown here.
                return;
            case "deep_resume":
                display.stopHdmi();
                sys.write(GOVERNOR, "userspace");
                break;
            case "deep_restart":
                killer.killForSuspend();
                break;
            case "deep_launcher":
                context.startActivity(new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                display.stopHdmi();
                sys.write(GOVERNOR, "userspace");
                killer.killForSuspend();
                break;
            default:
                Log.e(TAG, "unknown persist.suspend.mode: " + mode);
        }
        boolean cutRadios = mode.startsWith("deep_")
                && !"true".equals(Hidden.prop("ro.thirdparty.dhcp", "false"));
        radios.shutdown(cutRadios, this::allowSleep);
    }

    private void smartSuspend() {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
        smartSuspended = true;
        if (display.getSuspendState() != 1) {
            display.setOutputEnable(1, 0);
            display.stopHdmi();
            if ("true".equals(Hidden.prop("persist.vendor.suspend.state", "false"))) {
                firstScreenOn = false;
            }
        }
        display.setSuspendState(1);
        radios.leaveP2p(() -> {
            // The user may have woken the box while the P2P group was being removed.
            if (power.isInteractive()) return;
            sys.enterSmartStandby();
        });
        sys.write(INPUT_BLOCK, "2");
    }

    private void allowSleep() {
        if ("0".equals(Hidden.prop("bluetooth.woble", "0"))) {
            Hidden.setProp("prop.rmbtdriver.enable", "true");
        }
        if (wakeLock.isHeld()) wakeLock.release();
    }

    private void resume(String mode) {
        radios.cancelShutdown();
        if (wakeLock.isHeld()) wakeLock.release();

        if ("smart_suspend".equals(mode)) {
            if (!smartSuspended) return;
            if (firstScreenOn && display.getSuspendState() == 1) {
                display.attachInterface();
                firstScreenOn = false;
            } else {
                display.setOutputEnable(1, 1);
            }
            display.setSuspendState(0);
            smartSuspended = false;
            sys.quitSmartStandby();
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
            sys.write(INPUT_BLOCK, "0");
            return;
        }
        if ("deep_resume".equals(mode) || "deep_launcher".equals(mode)) {
            if ("0".equals(Hidden.prop("bluetooth.woble", "0"))) {
                Hidden.setProp("prop.rmbtdriver.enable", "false");
            }
            radios.restore();
        }
        sys.write(GOVERNOR, "interactive");
    }
}
