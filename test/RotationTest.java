import com.cartracker.app.*;
import java.util.*;

/** JVM tests for Rotation (the 1 GB cap decision). */
public class RotationTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        long cap = 1024L * 1024L * 1024L;
        List<Rotation.TripSize> trips = new ArrayList<Rotation.TripSize>();
        trips.add(new Rotation.TripSize(1, 400L * 1024 * 1024));
        trips.add(new Rotation.TripSize(2, 400L * 1024 * 1024));
        trips.add(new Rotation.TripSize(3, 400L * 1024 * 1024));
        // Total 1200 MB > 1024: delete oldest (id 1) only.
        List<Long> kill = Rotation.selectToDelete(trips, 1200L * 1024 * 1024, cap);
        check(kill.size() == 1 && kill.get(0) == 1L, "deletes oldest only: " + kill);
        // Under the cap: nothing.
        kill = Rotation.selectToDelete(trips, 900L * 1024 * 1024, cap);
        check(kill.isEmpty(), "under cap deletes nothing");
        // 1800 MB total: delete oldest two (800 MB) -> 1000 MB under cap.
        kill = Rotation.selectToDelete(trips, 1800L * 1024 * 1024, cap);
        check(kill.size() == 2 && kill.get(0) == 1L && kill.get(1) == 2L,
                "deletes oldest two: " + kill);
        kill = Rotation.selectToDelete(new ArrayList<Rotation.TripSize>(), 5L * cap, cap);
        check(kill.isEmpty(), "empty list deletes nothing");
        System.out.println("RotationTest: " + checks + " checks passed");
    }
}
