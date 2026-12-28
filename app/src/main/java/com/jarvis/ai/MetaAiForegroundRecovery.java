package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;

/** Bounded native Meta AI read-only foreground reacquisition.
 * No launch, no cached package, no gesture replay and no unrelated app access. */
final class MetaAiForegroundRecovery {
    private MetaAiForegroundRecovery() {}
    static boolean isRecoverableRootPackage(String pkg) {
        // System bars/IME transitions can momentarily own the active root.
        // Retrying is observation only: never act on this package or an unrelated app.
        return pkg == null || pkg.isEmpty() || "com.android.systemui".equals(pkg);
    }

    static boolean isTransientMissingWindow(ActionOutcome result) {
        return result != null && !result.ok
            && "TARGET_APP_UNAVAILABLE".equals(result.code)
            && isRecoverableRootPackage(result.targetPackage);
    }

    static ActionOutcome refresh(AutomationDriver driver, long pollIntervalMs) {
        ActionOutcome result = driver.inspectScreen("meta_ai");
        for (int i=0; i<2 && isTransientMissingWindow(result)
            && !Thread.currentThread().isInterrupted(); i++) {
            if (pollIntervalMs>0) {
                try { Thread.sleep(Math.min(350L,Math.max(100L,pollIntervalMs))); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return ActionOutcome.error("TASK_INTERRUPTED","Native window recovery interrupted","");
                }
            }
            result=driver.inspectScreen("meta_ai");
        }
        return result;
    }
}
