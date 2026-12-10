import com.cartracker.app.*;
import java.util.*;

/** JVM tests for PinCrypto + Rotation. */
public class PinCryptoTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        String salt = PinCrypto.newSaltHex();
        check(salt.length() == 32, "salt is 16 bytes hex");
        String h1 = PinCrypto.hashPin(salt, "1234");
        String h2 = PinCrypto.hashPin(salt, "1234");
        check(h1.equals(h2), "same pin+same salt = same hash");
        check(h1.length() == 64, "sha-256 hex length");
        check(!PinCrypto.hashPin(salt, "1235").equals(h1), "wrong pin differs");
        check(!PinCrypto.hashPin(PinCrypto.newSaltHex(), "1234").equals(h1),
                "different salt differs");
        System.out.println("PinCryptoTest: " + checks + " checks passed");
    }
}
