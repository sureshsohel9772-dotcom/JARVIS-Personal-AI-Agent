package com.jarvis.ai;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

/**
 * Single source of truth distinguishing JARVIS engine version from Android package VersionCode.
 *
 * GitHub Actions supplies monotonically increasing package codes via
 * `VERSION_CODE = 1000 + GITHUB_RUN_NUMBER` (V1022 Build #516 installed as 1.0.1516).
 * Local builds default to 1523 (> 1516) so in-place upgrades never downgrade.
 */
final class JarvisVersionInfo {
    static final String ENGINE_VERSION = "V1023";
    static final int ENGINE_CODE = 1023;
    static final int DEFAULT_PACKAGE_VERSION_CODE = 1523;
    static final String DEFAULT_PACKAGE_VERSION_NAME = "1.0.1523";
    static final int MIN_DISTRIBUTED_VERSION_CODE = 1517;

    private JarvisVersionInfo() {}

    static int resolvePackageVersionCode(Context context) {
        if (context == null) return DEFAULT_PACKAGE_VERSION_CODE;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info == null) return DEFAULT_PACKAGE_VERSION_CODE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            @SuppressWarnings("deprecation")
            int code = info.versionCode;
            return code > 0 ? code : DEFAULT_PACKAGE_VERSION_CODE;
        } catch (Throwable ignored) {
            return DEFAULT_PACKAGE_VERSION_CODE;
        }
    }

    static String resolvePackageVersionName(Context context) {
        if (context == null) return DEFAULT_PACKAGE_VERSION_NAME;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info != null && info.versionName != null && !info.versionName.trim().isEmpty()) {
                return info.versionName.trim();
            }
        } catch (Throwable ignored) {
        }
        return DEFAULT_PACKAGE_VERSION_NAME;
    }

    static String displayLabel(Context context) {
        return ENGINE_VERSION + " / pkg " + resolvePackageVersionName(context)
            + " (" + resolvePackageVersionCode(context) + ")";
    }
}
