// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Accessibility service used only to learn which app is in front. It reads the package
 * name and bounds of the active window and nothing else.
 */
public class HiRMService extends AccessibilityService {
    private static final String TAG = "HiRMService";
    /** Set by the original service; meaning is not part of the public API. */
    private static final int VENDOR_FLAG = 0x10000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Rect screen = new Rect();
    private String topApp = "";
    private SuspendController suspend;
    private MediaProfile media;
    private boolean lowStorageShown;

    private final BroadcastReceiver system = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_DEVICE_STORAGE_LOW.equals(action)) {
                showLowStorage();
            } else if ("android.intent.action.FACTORY_RESET".equals(action)) {
                new DisplayHal().reset();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        SysHal sys = new SysHal();
        AppKiller killer = new AppKiller(this);
        sys.initCodecDevice();

        suspend = new SuspendController(this, handler, sys, killer);
        suspend.register();
        media = new MediaProfile(this, handler, sys, killer);

        IntentFilter f = new IntentFilter(Intent.ACTION_DEVICE_STORAGE_LOW);
        f.addAction("android.intent.action.FACTORY_RESET");
        registerReceiver(system, f);

        Point size = new Point();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealSize(size);
        screen.set(0, 0, size.x, size.y);

        // The stock service does this on every start; the TV home screen depends on it.
        Settings.Secure.putInt(getContentResolver(), "tv_user_setup_complete", 1);
        Settings.Secure.putInt(getContentResolver(), "user_setup_complete", 1);

        // Kept for clients that look the name up; the stock handler takes no external messages.
        Hidden.callStatic("android.os.ServiceManager", "addService", "hirmservice", new Binder());
    }

    @Override
    protected void onServiceConnected() {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        info.flags |= VENDOR_FLAG;
        setServiceInfo(info);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        Rect bounds = new Rect();
        root.getBoundsInScreen(bounds);
        CharSequence name = root.getPackageName();
        root.recycle();
        // Dialogs, toasts and the volume bar do not cover the screen.
        if (name == null || !bounds.equals(screen) || topApp.contentEquals(name)) return;

        String previous = topApp;
        topApp = name.toString();
        Log.i(TAG, "top app: " + topApp);
        media.onTopApp(previous, topApp);
    }

    private void showLowStorage() {
        if (lowStorageShown) return;
        lowStorageShown = true;
        AlertDialog dialog = new AlertDialog.Builder(
                        this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.low_storage_title)
                .setMessage(R.string.low_storage_msg)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(R.string.clean_storage, (d, w) -> startActivity(
                        new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
                .create();
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
        dialog.show();
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        unregisterReceiver(system);
        suspend.release();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
