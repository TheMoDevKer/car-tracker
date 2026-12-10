package com.cartracker.app;

/**
 * A small offline list of Iranian cities (provincial capitals and
 * major cities) with approximate coordinates. The app has no
 * internet for reverse geocoding, so a trip card names its start
 * and end points by the NEAREST city in this list, with the exact
 * coordinates printed underneath. Coordinates are approximate
 * (good to ~10 km) — that is plenty for naming the nearest city.
 * Pure Java, no Android imports — covered by JVM tests.
 */
public final class Cities {

    private Cities() {}

    private static final class City {
        final String name;
        final double lat;
        final double lon;
        City(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static final City[] CITIES = {
        new City("تهران", 35.6892, 51.3890),
        new City("کرج", 35.8400, 50.9391),
        new City("قم", 34.6416, 50.8746),
        new City("اصفهان", 32.6572, 51.6776),
        new City("شیراز", 29.5918, 52.5837),
        new City("مشهد", 36.2970, 59.6067),
        new City("تبریز", 38.0808, 46.2919),
        new City("اهواز", 31.3183, 48.6706),
        new City("کرمانشاه", 34.3142, 47.0650),
        new City("ارومیه", 37.5527, 45.0759),
        new City("رشت", 37.2808, 49.5832),
        new City("زاهدان", 29.4963, 60.8629),
        new City("همدان", 34.7992, 48.5146),
        new City("اراک", 34.0917, 49.6892),
        new City("یزد", 31.8974, 54.3569),
        new City("اردبیل", 38.2498, 48.2933),
        new City("بندرعباس", 27.1865, 56.2808),
        new City("سنندج", 35.3118, 46.9926),
        new City("خرم‌آباد", 33.4878, 48.3558),
        new City("بوشهر", 28.9234, 50.8203),
        new City("قزوین", 36.2792, 50.0049),
        new City("زنجان", 36.6769, 48.4963),
        new City("ساری", 36.5633, 53.0601),
        new City("گرگان", 36.8417, 54.4378),
        new City("بیرجند", 32.8649, 59.2261),
        new City("ایلام", 33.6367, 46.4226),
        new City("یاسوج", 30.6689, 51.5880),
        new City("شهرکرد", 32.3256, 50.8648),
        new City("بجنورد", 37.4747, 57.3290),
        new City("سمنان", 35.5729, 53.3971),
        new City("کرمان", 30.2839, 57.0830),
        new City("دزفول", 32.3822, 48.3983),
        new City("آبادان", 30.3392, 48.3043),
        new City("کاشان", 33.9850, 51.4100),
        new City("نیشابور", 36.2142, 58.7958),
        new City("سبزوار", 36.2108, 57.6813),
        new City("ساوه", 35.0210, 50.3566),
        new City("بروجرد", 33.8973, 48.7516),
        new City("ملایر", 34.2969, 48.8203),
        new City("چابهار", 25.2919, 60.6430),
        new City("رفسنجان", 30.4067, 55.9939),
        new City("سیرجان", 29.4514, 55.6806),
        new City("بم", 29.1060, 58.3570),
        new City("مراغه", 37.3979, 46.2348),
        new City("خمینی‌شهر", 32.6972, 51.5214),
        new City("شاهرود", 36.4182, 54.9766),
        new City("تربت حیدریه", 35.2794, 59.2195),
        new City("لار", 27.6817, 54.3408),
        new City("کازرون", 29.6192, 51.6550),
    };

    public static final class Nearest {
        public final String name;
        /** Distance to the city in kilometres. */
        public final double distanceKm;
        public Nearest(String name, double distanceKm) {
            this.name = name;
            this.distanceKm = distanceKm;
        }
    }

    /** The nearest city in the list to (lat, lon). Never null. */
    public static Nearest nearest(double lat, double lon) {
        City best = CITIES[0];
        double bestM = Double.MAX_VALUE;
        for (City c : CITIES) {
            double d = TrackMath.haversineMeters(lat, lon, c.lat, c.lon);
            if (d < bestM) {
                bestM = d;
                best = c;
            }
        }
        return new Nearest(best.name, bestM / 1000.0);
    }
}
