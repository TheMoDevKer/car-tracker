import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Regression guard for the 2026-11-26 recycled-bitmap crash
 * ("Canvas: trying to use a recycled bitmap" thrown from an
 * ImageView drawing a BitmapDrawable whose bitmap was recycled
 * while the View still held it). The fix was to drop the
 * recycle calls from the art paths entirely: a displayed
 * bitmap is never recycled; the GC reclaims replaced ones.
 * This test scans every Java source file and fails if any
 * recycle call comes back. If a future change genuinely needs
 * one, it must prove the bitmap is not held by any View and
 * update this test with the justification.
 */
public class NoRecycleGuardTest {
    public static void main(String[] args) throws Exception {
        File root = new File("app/src/main/java");
        if (!root.isDirectory()) {
            throw new AssertionError(
                    "source root not found (run from project root): "
                    + root.getPath());
        }
        List<File> files = new ArrayList<File>();
        collect(root, files);
        if (files.isEmpty()) {
            throw new AssertionError("no Java sources found under " + root);
        }
        for (File f : files) {
            String src = new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
            if (src.contains(".recycle(")) {
                throw new AssertionError("recycle call found in " + f
                        + " — displayed bitmaps must never be recycled");
            }
        }
        System.out.println("NoRecycleGuardTest OK ("
                + files.size() + " files scanned)");
    }

    static void collect(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) collect(k, out);
            else if (k.getName().endsWith(".java")) out.add(k);
        }
    }
}
