// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.os.HwBinder;
import android.os.HwParcel;
import android.os.IHwBinder;
import android.util.Log;

/**
 * Minimal hand-written HwBinder client for one HIDL interface.
 * Every failure is logged and turned into -1: a missing HAL must not crash a persistent app.
 */
class Hal {
    private static final String TAG = "HiRM.Hal";
    private static final int ONEWAY = 1;

    private final String descriptor;
    private IHwBinder remote;

    Hal(String descriptor) {
        this.descriptor = descriptor;
    }

    private synchronized IHwBinder remote() throws Exception {
        if (remote == null) remote = HwBinder.getService(descriptor, "default");
        return remote;
    }

    /** Transaction whose reply is a single int32. Args: Integer or String. */
    int call(int code, Object... args) {
        return transact(code, false, args);
    }

    void callOneway(int code, Object... args) {
        transact(code, true, args);
    }

    private int transact(int code, boolean oneway, Object[] args) {
        HwParcel reply = null;
        try {
            HwParcel request = new HwParcel();
            request.writeInterfaceToken(descriptor);
            for (Object a : args) {
                if (a instanceof Integer) request.writeInt32((Integer) a);
                else request.writeString((String) a);
            }
            reply = new HwParcel();
            remote().transact(code, request, reply, oneway ? ONEWAY : 0);
            if (oneway) {
                request.releaseTemporaryStorage();
                return 0;
            }
            reply.verifySuccess();
            request.releaseTemporaryStorage();
            return reply.readInt32();
        } catch (Exception e) {
            Log.w(TAG, descriptor + " #" + code + " failed", e);
            synchronized (this) {
                remote = null; // the HAL may have restarted
            }
            return -1;
        } finally {
            if (reply != null) reply.release();
        }
    }
}
