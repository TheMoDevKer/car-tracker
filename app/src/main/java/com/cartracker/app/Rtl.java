package com.cartracker.app;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * The app is Persian, so its layout direction is RTL no matter
 * what locale the head unit is set to. Applied in every
 * Activity's attachBaseContext: the fa locale makes the
 * configuration RTL, so layouts, dialogs and NumberPickers all
 * mirror. (The manifest already declares supportsRtl.)
 */
public final class Rtl {

    private Rtl() {}

    public static Context wrap(Context base) {
        Locale fa = new Locale("fa");
        Configuration cfg = new Configuration(
                base.getResources().getConfiguration());
        cfg.setLocale(fa);
        cfg.setLayoutDirection(fa);
        return base.createConfigurationContext(cfg);
    }
}
