// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.util.Log;
import java.lang.reflect.Method;

/** Reflection access to @hide and vendor-added framework APIs, so plain android.jar is enough. */
final class Hidden {
    private static final String TAG = "HiRM.Hidden";

    private Hidden() {}

    /** Calls a method by name and argument count. Returns null if it is missing or throws. */
    static Object call(Object target, String name, Object... args) {
        if (target == null) return null;
        return invoke(target.getClass(), target, name, args);
    }

    static Object callStatic(String className, String name, Object... args) {
        try {
            return invoke(Class.forName(className), null, name, args);
        } catch (ClassNotFoundException e) {
            Log.w(TAG, "no class " + className);
            return null;
        }
    }

    static int callInt(Object target, String name, int fallback) {
        Object r = call(target, name);
        return r instanceof Integer ? (Integer) r : fallback;
    }

    private static Object invoke(Class<?> cls, Object target, String name, Object[] args) {
        for (Method m : cls.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
            try {
                return m.invoke(target, args);
            } catch (IllegalArgumentException e) {
                continue; // another overload
            } catch (Exception e) {
                Log.w(TAG, name + " failed", e);
                return null;
            }
        }
        Log.w(TAG, "no method " + cls.getName() + "#" + name);
        return null;
    }

    static String prop(String key, String def) {
        Object r = callStatic("android.os.SystemProperties", "get", key, def);
        return r instanceof String ? (String) r : def;
    }

    static void setProp(String key, String value) {
        callStatic("android.os.SystemProperties", "set", key, value);
    }
}
