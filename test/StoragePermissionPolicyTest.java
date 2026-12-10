import com.cartracker.app.StoragePermissionPolicy;

/** JVM tests for StoragePermissionPolicy (v1.10.46): the
 * storage-permission window for the device player. Local
 * music "does not play" when the permission is missing —
 * the library is empty and the play press silently falls
 * through — so the window must appear at the moment it
 * matters, with the right action button. */
public class StoragePermissionPolicyTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // needsDialog: only when the permission is missing
        // AND the local source is selected.
        check(StoragePermissionPolicy.needsDialog(false, "local"),
                "missing + local -> dialog");
        check(StoragePermissionPolicy.needsDialog(false, null),
                "missing + null source clamps to local -> dialog");
        check(StoragePermissionPolicy.needsDialog(false, ""),
                "missing + empty source clamps to local -> dialog");
        check(!StoragePermissionPolicy.needsDialog(false, "carlink"),
                "missing + phone source -> no dialog");
        check(!StoragePermissionPolicy.needsDialog(true, "local"),
                "granted + local -> no dialog");
        check(!StoragePermissionPolicy.needsDialog(true, "carlink"),
                "granted + phone -> no dialog");

        // dialogAction: the system request can still be
        // fired while never asked, or while the rationale
        // is still shown; once denied with "don't ask
        // again" (asked before AND no rationale) the button
        // must open Settings instead.
        check(StoragePermissionPolicy.dialogAction(false, false)
                        .equals(StoragePermissionPolicy.ACTION_REQUEST),
                "never asked -> request");
        check(StoragePermissionPolicy.dialogAction(false, true)
                        .equals(StoragePermissionPolicy.ACTION_REQUEST),
                "never asked + rationale -> request");
        check(StoragePermissionPolicy.dialogAction(true, true)
                        .equals(StoragePermissionPolicy.ACTION_REQUEST),
                "asked + rationale shown -> request");
        check(StoragePermissionPolicy.dialogAction(true, false)
                        .equals(StoragePermissionPolicy.ACTION_SETTINGS),
                "asked + no rationale -> settings");

        // queueWhenNoPermission: the factory queue shows
        // only while the factory player is genuinely
        // playing; otherwise the list is honestly empty,
        // never a borrowed factory list presented as
        // device music.
        check(StoragePermissionPolicy.queueWhenNoPermission(true)
                        .equals("factory"),
                "factory genuinely playing -> factory queue");
        check(StoragePermissionPolicy.queueWhenNoPermission(false)
                        .equals("empty"),
                "factory not playing -> empty queue");

        System.out.println("StoragePermissionPolicyTest: "
                + checks + " checks passed");
    }
}
