// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

/** vendor.hivendor.hardware.hwdisplay@1.0 (only what this service uses). */
final class DisplayHal extends Hal {
    DisplayHal() {
        super("vendor.hivendor.hardware.hwdisplay@1.0::IHwdisplay");
    }

    int reset() { return call(37); }
    int setOutputEnable(int port, int enable) { return call(39, port, enable); }
    int stopHdmi() { return call(45); }
    int attachInterface() { return call(47); }
    int setSuspendState(int state) { return call(51, state); }
    int getSuspendState() { return call(52); }
}
