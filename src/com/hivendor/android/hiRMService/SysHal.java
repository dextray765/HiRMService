// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

/** vendor.hivendor.hardware.hwsysmanager@1.0 (only what this service uses). */
final class SysHal extends Hal {
    SysHal() {
        super("vendor.hivendor.hardware.hwsysmanager@1.0::IHwSysManager");
    }

    int enterSmartStandby() { return call(4); }
    int quitSmartStandby() { return call(5); }
    int syncData() { return call(21); }
    int write(String node, String value) { return call(29, node, value); } // adjustDevState
    int ionAlloc(int bytes) { return call(78, bytes); }
    int initCodecDevice() { return call(103); }
    int setSuspendMode(String mode) { return call(107, mode); }
}
