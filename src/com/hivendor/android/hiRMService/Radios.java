// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.util.EnumSet;

/** Turns Wi-Fi, SoftAP, Ethernet and Bluetooth off for deep suspend and brings them back. */
final class Radios extends BroadcastReceiver {
    private static final String TAG = "HiRM.Radios";
    private static final long SHUTDOWN_TIMEOUT_MS = 15_000;
    private static final long DRIVER_POLL_MS = 100;
    private static final long DRIVER_TIMEOUT_MS = 6_000;
    private static final int AP_DISABLED = 11, AP_ENABLING = 12, AP_ENABLED = 13;

    private enum Radio { WIFI, SOFTAP, ETHERNET, BLUETOOTH }

    private final Context context;
    private final Handler handler;
    private final SysHal sys;
    private final WifiManager wifi;
    private final ConnectivityManager connectivity;
    private final Object ethernet; // vendor-extended EthernetManager
    private final BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
    private final WifiP2pManager p2p;
    private WifiP2pManager.Channel p2pChannel;
    private boolean p2pConnected;

    /** Switched off by us, to be switched on again. */
    private final EnumSet<Radio> disabled = EnumSet.noneOf(Radio.class);
    /** Switch-off requested but not yet confirmed. */
    private final EnumSet<Radio> pending = EnumSet.noneOf(Radio.class);
    private Runnable onIdle;

    private final Runnable timeout = () -> {
        Log.w(TAG, "shutdown timed out, still pending: " + pending);
        pending.clear();
        finishIfIdle();
    };

    Radios(Context context, Handler handler, SysHal sys) {
        this.context = context;
        this.handler = handler;
        this.sys = sys;
        wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        ethernet = context.getSystemService("ethernet");
        p2p = (WifiP2pManager) context.getSystemService(Context.WIFI_P2P_SERVICE);
        if (p2p != null) {
            p2pChannel = p2p.initialize(context, context.getMainLooper(), () -> p2pChannel = null);
        }
    }

    void register() {
        IntentFilter f = new IntentFilter();
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
        f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction("android.net.ethernet.ETHERNET_STATE_CHANGE");
        f.addAction("android.net.ethernet.IPV4_STATE_CHANGE");
        f.addAction("android.net.ethernet.IPV6_STATE_CHANGE");
        f.addAction("PPPOE_STATE_CHANGED");
        context.registerReceiver(this, f, null, handler);
    }

    void unregister() {
        cancelShutdown();
        context.unregisterReceiver(this);
    }

    /** Runs {@code then} at once, or after removing the P2P group. */
    void leaveP2p(Runnable then) {
        if (!p2pConnected || p2pChannel == null) {
            then.run();
            return;
        }
        p2p.removeGroup(p2pChannel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() {
                handler.postDelayed(then, 2000);
            }

            @Override public void onFailure(int reason) {
                Log.w(TAG, "removeGroup failed: " + reason);
                then.run();
            }
        });
    }

    /** {@code idle} runs once everything is down (possibly immediately). */
    void shutdown(boolean enabled, Runnable idle) {
        onIdle = idle;
        if (enabled) {
            disableWifi();
            disableSoftAp();
            disableEthernet();
            disableBluetooth();
        }
        if (!pending.isEmpty()) handler.postDelayed(timeout, SHUTDOWN_TIMEOUT_MS);
        finishIfIdle();
    }

    private void markOff(Radio r) {
        disabled.add(r);
        pending.add(r);
    }

    private void disableWifi() {
        // Right after boot the setting can be on before the driver is up.
        for (int i = 0; i < 300 && wifiSetting() == 1 && !wifi.isWifiEnabled(); i++) {
            SystemClock.sleep(10);
        }
        int state = wifi.getWifiState();
        if (state == WifiManager.WIFI_STATE_ENABLING || state == WifiManager.WIFI_STATE_ENABLED) {
            markOff(Radio.WIFI);
            wifi.setWifiEnabled(false);
        }
    }

    private void disableSoftAp() {
        int state = Hidden.callInt(wifi, "getWifiApState", AP_DISABLED);
        if (state != AP_ENABLING && state != AP_ENABLED) return;
        markOff(Radio.SOFTAP);
        if (wifiSetting() == 1) {
            Settings.Global.putInt(context.getContentResolver(), Settings.Global.WIFI_ON, 0);
            sys.syncData();
            wifi.setWifiEnabled(false);
        }
        Hidden.call(wifi, "stopSoftAp");
    }

    private void disableEthernet() {
        NetworkInfo info = connectivity.getNetworkInfo(ConnectivityManager.TYPE_ETHERNET);
        if (Hidden.callInt(ethernet, "getEthernetState", 0) != 1
                || info == null || !info.isConnectedOrConnecting()) return;
        markOff(Radio.ETHERNET);
        Hidden.call(ethernet, "disconnectIpv4");
        Hidden.call(ethernet, "disconnectIpv6");
    }

    private void disableBluetooth() {
        if (bluetooth == null || !"0".equals(Hidden.prop("bluetooth.woble", "0"))) return;
        int state = bluetooth.getState();
        if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_TURNING_ON) {
            markOff(Radio.BLUETOOTH);
            bluetooth.disable();
        }
    }

    void cancelShutdown() {
        onIdle = null;
        pending.clear();
        handler.removeCallbacks(timeout);
    }

    void restore() {
        if (disabled.contains(Radio.ETHERNET)) Hidden.call(ethernet, "setEthernetEnabled", true);
        if (disabled.contains(Radio.WIFI)) wifi.setWifiEnabled(true);
        if (disabled.contains(Radio.SOFTAP)) {
            handler.postDelayed(() -> Hidden.call(wifi, "startSoftAp", (Object) null), 100);
        }
        if (disabled.contains(Radio.BLUETOOTH)) bluetooth.enable();
        disabled.clear();
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
            NetworkInfo info = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
            p2pConnected = info != null && info.isConnected();
        } else if (WifiManager.WIFI_STATE_CHANGED_ACTION.equals(action)) {
            if (pending.contains(Radio.WIFI)
                    && wifi.getWifiState() == WifiManager.WIFI_STATE_DISABLED) {
                awaitDriverUnload(Radio.WIFI, SystemClock.uptimeMillis() + DRIVER_TIMEOUT_MS);
            }
        } else if (action.endsWith("WIFI_AP_STATE_CHANGED")) {
            if (pending.contains(Radio.SOFTAP)
                    && Hidden.callInt(wifi, "getWifiApState", 0) == AP_DISABLED) {
                awaitDriverUnload(Radio.SOFTAP, SystemClock.uptimeMillis() + DRIVER_TIMEOUT_MS);
            }
        } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
            if (pending.contains(Radio.BLUETOOTH)
                    && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                            == BluetoothAdapter.STATE_OFF) {
                // Keep "enabled" persisted so Bluetooth comes back after a restart.
                Settings.Global.putInt(
                        context.getContentResolver(), Settings.Global.BLUETOOTH_ON, 1);
                sys.syncData();
                confirm(Radio.BLUETOOTH);
            }
        } else if (pending.contains(Radio.ETHERNET)
                && Hidden.callInt(ethernet, "getEthernetState", -1) == 0) {
            confirm(Radio.ETHERNET);
        }
    }

    private void awaitDriverUnload(Radio radio, long deadline) {
        if (!pending.contains(radio)) return;
        if ("unloaded".equals(Hidden.prop("wlan.driver.status", ""))
                || SystemClock.uptimeMillis() >= deadline) {
            confirm(radio);
        } else {
            handler.postDelayed(() -> awaitDriverUnload(radio, deadline), DRIVER_POLL_MS);
        }
    }

    private void confirm(Radio radio) {
        pending.remove(radio);
        finishIfIdle();
    }

    private void finishIfIdle() {
        if (!pending.isEmpty() || onIdle == null) return;
        handler.removeCallbacks(timeout);
        Runnable r = onIdle;
        onIdle = null;
        r.run();
    }

    private int wifiSetting() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.WIFI_ON, 0);
    }
}
