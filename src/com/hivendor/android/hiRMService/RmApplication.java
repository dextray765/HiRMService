// SPDX-License-Identifier: Apache-2.0
package com.hivendor.android.hiRMService;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.provider.Settings;

/** Starts the service and makes sure it is enabled as an accessibility service. */
public class RmApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        startService(new Intent(this, HiRMService.class));
        if (!"0".equals(Hidden.prop("sys.disable.filter_service", "0"))) return;

        String self = new ComponentName(this, HiRMService.class).flattenToString();
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) {
            enabled = self;
        } else if ((":" + enabled + ":").contains(":" + self + ":")) {
            return;
        } else {
            enabled += ":" + self;
        }
        Settings.Secure.putString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled);
    }
}
