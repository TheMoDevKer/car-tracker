import com.cartracker.app.*;
import java.util.*;

/** JVM tests for NativeMapStyle: the vectorStyles port.
 *  (v1.10.74, native-map branch) */
public class NativeMapStyleTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    static Map<String, Object> props(Object... kv) {
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    public static void main(String[] args) {
        // Water: fill + stroke at every zoom.
        NativeMapStyle.DrawOp w =
                NativeMapStyle.styleFor("water", props(), 6);
        check(w != null && w.fill && w.fillColor == 0xFFA0C8F0
                && w.strokeColor == 0xFFA0C8F0 && w.strokeWidth == 1,
                "water #a0c8f0 fill+stroke w1");
        // Waterway: line, no fill.
        NativeMapStyle.DrawOp ww =
                NativeMapStyle.styleFor("waterway", props(), 10);
        check(ww != null && !ww.fill && ww.strokeWidth == 2
                && ww.strokeColor == 0xFFA0C8F0,
                "waterway w2 no fill");
        // Landcover classes.
        check(NativeMapStyle.styleFor("landcover",
                props("class", "wood"), 8).fillColor == 0xFFC8E6C9,
                "landcover wood #c8e6c9");
        check(NativeMapStyle.styleFor("landcover",
                props("class", "sand"), 8).fillColor == 0xFFF5E9C8,
                "landcover sand #f5e9c8");
        check(NativeMapStyle.styleFor("landcover",
                props("class", "ice"), 8).fillColor == 0xFFEEF4F7,
                "landcover ice #eef4f7");
        check(NativeMapStyle.styleFor("landcover",
                props("class", "other"), 8).fillColor == 0xFFE8E8E0,
                "landcover default #e8e8e0");
        // Landuse.
        check(NativeMapStyle.styleFor("landuse",
                props("class", "park"), 8).fillColor == 0xFFC8E6C9,
                "landuse park #c8e6c9");
        check(NativeMapStyle.styleFor("landuse",
                props("class", "residential"), 8).fillColor == 0xFFEFEFEF,
                "landuse residential #efefef");
        // Buildings: hidden below z15, drawn at z15+.
        check(NativeMapStyle.styleFor("building", props(), 14) == null,
                "building hidden z14");
        NativeMapStyle.DrawOp b =
                NativeMapStyle.styleFor("building", props(), 15);
        check(b != null && b.fillColor == 0xFFD9D0C9
                && b.strokeColor == 0xFFB8A99C && b.strokeWidth == 1,
                "building z15 #d9d0c9/#b8a99c w1");
        // Transportation zoom tiers.
        check(NativeMapStyle.styleFor("transportation",
                props("class", "motorway"), 6).strokeWidth == 4,
                "motorway w4 at z6");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "primary"), 6).strokeColor == 0xFFFCD6A4,
                "primary #fcd6a4 at z6");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "secondary"), 9) == null,
                "secondary hidden z9");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "secondary"), 10) != null,
                "secondary shown z10");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "tertiary"), 11) == null,
                "tertiary hidden z11");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "tertiary"), 12).strokeColor == 0xFFFFFFFF,
                "tertiary white z12");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "rail"), 11) == null,
                "rail hidden z11");
        NativeMapStyle.DrawOp rail = NativeMapStyle.styleFor(
                "transportation", props("class", "rail"), 12);
        check(rail != null && rail.dash != null
                && rail.dash.length == 2 && rail.dash[0] == 6
                && rail.dash[1] == 3,
                "rail dashed 6,3 z12");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "path"), 14) == null,
                "path hidden z14");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "path"), 15).strokeColor == 0xFFD8D8D8,
                "path #d8d8d8 z15");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "minor"), 13) == null,
                "minor hidden z13");
        check(NativeMapStyle.styleFor("transportation",
                props("class", "minor"), 14) != null,
                "minor shown z14");
        // Boundary: dashed, no fill.
        NativeMapStyle.DrawOp bd =
                NativeMapStyle.styleFor("boundary", props(), 6);
        check(bd != null && !bd.fill && bd.strokeColor == 0xFF9B8F7A
                && bd.dash != null && bd.dash[0] == 4 && bd.dash[1] == 3,
                "boundary dashed 4,3 no fill");
        // Aeroway.
        check(NativeMapStyle.styleFor("aeroway",
                props(), 10).strokeColor == 0xFF999999,
                "aeroway #999999");
        // Name layers are skipped — names come from the label pass.
        for (String layer : new String[]{"transportation_name",
                "water_name", "place", "poi", "mountain_peak",
                "housenumber", "aerodrome_label"}) {
            check(NativeMapStyle.styleFor(layer, props(), 12) == null,
                    "name layer skipped: " + layer);
        }
        // Unknown layers are skipped, never default-blue.
        check(NativeMapStyle.styleFor("nonsense_layer", props(), 12) == null,
                "unknown layer skipped");
        // Colour parser: 6-digit hex only; anything else is
        // opaque black (the styles never use short hex).
        check(NativeMapStyle.color("#a0c8f0") == 0xFFA0C8F0,
                "color #a0c8f0");
        check(NativeMapStyle.color("#fff") == 0xFF000000,
                "color #fff (short hex) -> black");
        check(NativeMapStyle.color("bogus") == 0xFF000000,
                "color bogus -> black");
        System.out.println("NativeMapStyleTest: " + checks + " checks passed");
    }
}
