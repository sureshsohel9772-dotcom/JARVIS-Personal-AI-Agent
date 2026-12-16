package com.jarvis.ai;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Handles Android image/media read permissions across API <= 32, Android 13 (API 33),
 * and Android 14+ (API 34+ with READ_MEDIA_VISUAL_USER_SELECTED).
 */
public final class MediaPermissionHelper {

    public static final String PERM_READ_EXTERNAL_STORAGE = Manifest.permission.READ_EXTERNAL_STORAGE;
    public static final String PERM_READ_MEDIA_IMAGES = Manifest.permission.READ_MEDIA_IMAGES;
    public static final String PERM_READ_MEDIA_VIDEO = Manifest.permission.READ_MEDIA_VIDEO;
    public static final String PERM_READ_MEDIA_VISUAL_USER_SELECTED =
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED;

    public enum PermissionStatus {
        FULL_GRANTED,
        PARTIAL_USER_SELECTED,
        DENIED
    }

    public interface PermissionGrantChecker {
        boolean isGranted(String permission);
    }

    public interface MediaPermissionController {
        PermissionStatus checkStatus();

        boolean requestPermission();

        default boolean hasWorkflowVideoPermission() {
            return checkStatus() != PermissionStatus.DENIED;
        }
    }

    private MediaPermissionHelper() {
    }

    public static String[] requiredPermissionsForApi(int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return new String[]{
                PERM_READ_MEDIA_IMAGES,
                PERM_READ_MEDIA_VISUAL_USER_SELECTED
            };
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            return new String[]{PERM_READ_MEDIA_IMAGES};
        }
        if (sdkInt >= Build.VERSION_CODES.M) {
            return new String[]{PERM_READ_EXTERNAL_STORAGE};
        }
        return new String[0];
    }

    /** Permissions needed to scan both imported source images and downloaded Flow clips. */
    public static String[] requiredWorkflowMediaPermissionsForApi(int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return new String[]{
                PERM_READ_MEDIA_IMAGES,
                PERM_READ_MEDIA_VIDEO,
                PERM_READ_MEDIA_VISUAL_USER_SELECTED
            };
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            return new String[]{PERM_READ_MEDIA_IMAGES, PERM_READ_MEDIA_VIDEO};
        }
        if (sdkInt >= Build.VERSION_CODES.M) {
            return new String[]{PERM_READ_EXTERNAL_STORAGE};
        }
        return new String[0];
    }

    public static boolean hasVideoReadPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.checkSelfPermission(PERM_READ_MEDIA_VIDEO)
                == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return context.checkSelfPermission(PERM_READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static PermissionStatus evaluatePermissionState(
        int sdkInt,
        PermissionGrantChecker checker
    ) {
        if (sdkInt < Build.VERSION_CODES.M) {
            return PermissionStatus.FULL_GRANTED;
        }
        if (checker == null) {
            return PermissionStatus.DENIED;
        }
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (checker.isGranted(PERM_READ_MEDIA_IMAGES)) {
                return PermissionStatus.FULL_GRANTED;
            }
            if (checker.isGranted(PERM_READ_MEDIA_VISUAL_USER_SELECTED)) {
                return PermissionStatus.PARTIAL_USER_SELECTED;
            }
            return PermissionStatus.DENIED;
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            return checker.isGranted(PERM_READ_MEDIA_IMAGES)
                ? PermissionStatus.FULL_GRANTED
                : PermissionStatus.DENIED;
        }
        return checker.isGranted(PERM_READ_EXTERNAL_STORAGE)
            ? PermissionStatus.FULL_GRANTED
            : PermissionStatus.DENIED;
    }

    public static PermissionStatus checkMediaPermission(Context context) {
        if (context == null) {
            return PermissionStatus.DENIED;
        }
        return evaluatePermissionState(Build.VERSION.SDK_INT, permission -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                return true;
            }
            return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        });
    }

    public static boolean requestMediaPermission(Activity activity, int requestCode) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return false;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false;
        }
        String[] permissions = requiredWorkflowMediaPermissionsForApi(Build.VERSION.SDK_INT);
        if (permissions.length == 0) {
            return false;
        }
        activity.requestPermissions(permissions, requestCode);
        return true;
    }

    public static String permissionRequirementSummary(int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return "Android 14+ Photos/Images (READ_MEDIA_IMAGES / READ_MEDIA_VISUAL_USER_SELECTED)";
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            return "Android 13 Photos/Images (READ_MEDIA_IMAGES)";
        }
        return "Storage Media Read (READ_EXTERNAL_STORAGE)";
    }
}
