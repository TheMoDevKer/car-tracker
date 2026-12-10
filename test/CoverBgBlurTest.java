import com.cartracker.app.CoverBgBlur;

/**
 * JVM tests for CoverBgBlur.blur (v1.10.68): the pure
 * box-blur kernel behind the music page's blurred cover
 * background. The Bitmap wrapper (blurred()) is not
 * testable on the JVM (android.jar is stubbed), so the
 * kernel is the tested part.
 */
public class CoverBgBlurTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static int argb(int a, int r, int g, int b) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static void main(String[] args) {
        // Radius 0 returns an exact copy.
        int[] src = {
                argb(255, 10, 20, 30), argb(255, 40, 50, 60),
                argb(255, 70, 80, 90), argb(255, 100, 110, 120),
        };
        int[] out = CoverBgBlur.blur(src, 2, 2, 0, 1);
        check(out.length == 4, "radius 0 keeps the size");
        for (int i = 0; i < 4; i++) {
            check(out[i] == src[i], "radius 0 is identical");
        }
        // The input array is untouched.
        check(src[0] == argb(255, 10, 20, 30),
                "input is not modified");

        // A uniform image blurs to itself.
        int[] flat = new int[64 * 48];
        java.util.Arrays.fill(flat, argb(255, 200, 100, 50));
        int[] flatOut = CoverBgBlur.blur(flat, 64, 48, 3, 2);
        for (int i = 0; i < flatOut.length; i++) {
            check(flatOut[i] == argb(255, 200, 100, 50),
                    "uniform image is unchanged by blur");
        }

        // One white pixel on black spreads: the centre
        // drops, the neighbours rise, and (integer
        // rounding aside) the total light is conserved.
        // Two passes of radius 3 reach 6 px, so the dot
        // sits 7 px from the corner of a 15x15 canvas.
        int w = 15, h = 15;
        int[] dot = new int[w * h];
        java.util.Arrays.fill(dot, argb(255, 0, 0, 0));
        dot[7 * w + 7] = argb(255, 255, 255, 255);
        int[] dotOut = CoverBgBlur.blur(dot, w, h, 3, 2);
        int centre = (dotOut[7 * w + 7] >> 16) & 0xFF;
        check(centre > 0 && centre < 255,
                "single dot spreads, centre drops");
        int neighbour = (dotOut[7 * w + 8] >> 16) & 0xFF;
        check(neighbour > 0,
                "single dot spreads, neighbour rises");
        int far = (dotOut[0] >> 16) & 0xFF;
        check(far == 0, "blur does not reach past 2x radius");
        long sumIn = 0, sumOut = 0;
        for (int i = 0; i < dot.length; i++) {
            sumIn += (dot[i] >> 16) & 0xFF;
            sumOut += (dotOut[i] >> 16) & 0xFF;
        }
        check(Math.abs(sumOut - sumIn) <= 2 * dot.length,
                "blur conserves total light (rounding only)");

        // Alpha is preserved (opaque covers stay opaque).
        int[] alpha = new int[4];
        java.util.Arrays.fill(alpha, argb(255, 30, 60, 90));
        int[] alphaOut = CoverBgBlur.blur(alpha, 2, 2, 2, 2);
        for (int i = 0; i < 4; i++) {
            check(((alphaOut[i] >>> 24) & 0xFF) == 255,
                    "alpha stays opaque");
        }

        // Zero passes returns a copy of the input.
        int[] nop = CoverBgBlur.blur(src, 2, 2, 3, 0);
        check(nop != src && nop.length == src.length
                        && nop[1] == src[1],
                "zero passes returns a copy");

        System.out.println("CoverBgBlurTest OK (" + checks
                + " checks)");
    }
}
