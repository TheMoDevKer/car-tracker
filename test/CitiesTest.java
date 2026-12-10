import com.cartracker.app.*;

/** JVM tests for the offline city list. Run: javac + java (see run_tests.sh). */
public class CitiesTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        check(Cities.nearest(35.6892, 51.3890).name.equals("تهران"), "nearest to Tehran is تهران");
        check(Cities.nearest(30.2839, 57.0830).name.equals("کرمان"), "nearest to Kerman is کرمان");
        check(Cities.nearest(32.6572, 51.6776).name.equals("اصفهان"), "nearest to Isfahan is اصفهان");
        check(Cities.nearest(29.5918, 52.5837).name.equals("شیراز"), "nearest to Shiraz is شیراز");
        check(Cities.nearest(36.2970, 59.6067).name.equals("مشهد"), "nearest to Mashhad is مشهد");
        // A point in the desert south of Zahedan: Zahedan is the closest listed city.
        Cities.Nearest n = Cities.nearest(29.0, 60.0);
        check(n.name.equals("زاهدان"), "desert point -> زاهدان, got " + n.name);
        check(n.distanceKm > 50 && n.distanceKm < 200,
                "desert point distance sane: " + (int) n.distanceKm + " km");
        // Halfway between Tehran and Karaj: either is fine, but it must be close.
        Cities.Nearest mid = Cities.nearest(35.76, 51.16);
        check(mid.distanceKm < 25, "mid Tehran-Karaj within 25 km, got " + (int) mid.distanceKm);
        System.out.println("CitiesTest: " + checks + " checks passed");
    }
}
