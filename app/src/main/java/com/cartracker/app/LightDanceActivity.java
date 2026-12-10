package com.cartracker.app;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Light-dance selection page (v1.10.41): the 8 styles plus
 * off as cards with soft rounded corners, each with a live
 * animated preview, and the «شفافیت رقص نور» slider on
 * top. Opened from the «رقص نور» row in Settings; tapping
 * a card selects that style at once (checkmark + accent
 * border) and the drive panel picks it up live, so the user
 * can try styles without leaving the page.
 *
 * Previews dance to the REAL audio bands when music plays
 * (the same PlayerRouter.lightDanceBands the drive panel
 * uses) and to a simulated beat otherwise, so a card always
 * shows its motion even in silence. One shared 33 ms
 * ticker fetches the bands once per frame and feeds all
 * nine previews — nine separate fetches per frame would be
 * waste on this weak head unit. The ticker only runs while
 * this page is in front (onResume / onPause).
 *
 * (v1.10.53) Two cards per row: the 9 cards lay out as 2
 * per row (the last row holds one card + a spacer, so it
 * stays half-width like the rest). Each card keeps its
 * name, checkmark, accent border, 64 dp live preview and
 * tap-to-select; the transparency slider stays on top.
 * The preview bars read fine at half width —
 * LightDance.barGeometry keeps the 30% gap with a 3 dp
 * minimum, so the columns stay separate. */
public class LightDanceActivity extends Activity {

    private static final int PAINT_MS = 33;

    /** Cards per row on this page (v1.10.53). */
    private static final int CARDS_PER_ROW = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout cardsContainer;
    private final View[] cardRoots = new View[LightDance.NAMES.length];
    private final TextView[] cardChecks =
            new TextView[LightDance.NAMES.length];
    private final LightDancePreviewView[] previews =
            new LightDancePreviewView[LightDance.NAMES.length];
    private long startMs;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            try {
                tick();
            } catch (Exception ignored) {
                // A preview must never crash the page.
            }
            handler.postDelayed(this, PAINT_MS);
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Rtl.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_light_dance);
        startMs = SystemClock.elapsedRealtime();

        Button back = (Button) findViewById(R.id.lightDanceBackButton);
        if (back != null) {
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }

        // (v1.10.41) Light-dance transparency, same pattern
        // as the island slider in Settings: the slider shows
        // transparency percent, the bars fade live, no
        // restart. Default 0% (fully opaque bars).
        final TextView transparencyValue = (TextView)
                findViewById(R.id.lightDanceTransparencyValue);
        final SeekBar transparencyBar = (SeekBar)
                findViewById(R.id.lightDanceTransparencyBar);
        if (transparencyBar != null) {
            transparencyBar.setMax(100);
            final Runnable refreshTransparency = new Runnable() {
                @Override
                public void run() {
                    int pct = MainActivity.getLightDanceTransparencyPct(
                            LightDanceActivity.this);
                    transparencyBar.setProgress(pct);
                    if (transparencyValue != null) {
                        transparencyValue.setText(
                                Coords.fa(String.valueOf(pct)) + "٪");
                    }
                    applyPreviewAlpha();
                }
            };
            refreshTransparency.run();
            transparencyBar.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar bar,
                                                      int pct,
                                                      boolean fromUser) {
                            if (!fromUser) return;
                            MainActivity.setLightDanceTransparencyPct(
                                    LightDanceActivity.this, pct);
                            if (transparencyValue != null) {
                                transparencyValue.setText(
                                        Coords.fa(String.valueOf(pct))
                                                + "٪");
                            }
                            applyPreviewAlpha();
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar bar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar bar) {
                        }
                    });
        }

        cardsContainer =
                (LinearLayout) findViewById(R.id.lightDanceCards);
        if (cardsContainer != null) {
            LayoutInflater inflater = LayoutInflater.from(this);
            int margin = (int) (12f * getResources()
                    .getDisplayMetrics().density + 0.5f);
            int gap = margin / 2;
            LinearLayout row = null;
            for (int style = 0; style < LightDance.NAMES.length; style++) {
                final int s = style;
                // (v1.10.53) Two cards per row: start a new
                // horizontal row every CARDS_PER_ROW cards.
                if (style % CARDS_PER_ROW == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowLp =
                            new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams
                                            .MATCH_PARENT,
                                    LinearLayout.LayoutParams
                                            .WRAP_CONTENT);
                    rowLp.bottomMargin = margin;
                    row.setLayoutParams(rowLp);
                    cardsContainer.addView(row);
                }
                View card = inflater.inflate(R.layout.item_light_dance,
                        row, false);
                TextView name = (TextView)
                        card.findViewById(R.id.cardStyleName);
                if (name != null) name.setText(LightDance.NAMES[s]);
                cardChecks[s] = (TextView)
                        card.findViewById(R.id.cardStyleCheck);
                previews[s] = (LightDancePreviewView)
                        card.findViewById(R.id.cardStylePreview);
                if (previews[s] != null) previews[s].setStyle(s);
                card.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        MainActivity.setLightDanceStyle(
                                LightDanceActivity.this, s);
                        refreshSelection();
                    }
                });
                // Half-width card: weight 1 in the row, with
                // half the row gap on the side facing its
                // neighbour, so the two cards share one
                // 12 dp gap between them.
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f);
                if (style % CARDS_PER_ROW == 0) {
                    lp.setMarginEnd(gap);
                } else {
                    lp.setMarginStart(gap);
                }
                card.setLayoutParams(lp);
                row.addView(card);
                cardRoots[s] = card;
            }
            // A lone card in the last row gets a spacer
            // beside it, so it stays half-width like the
            // rest instead of stretching across the row.
            if (LightDance.NAMES.length % CARDS_PER_ROW == 1
                    && row != null) {
                View spacer = new View(this);
                spacer.setLayoutParams(
                        new LinearLayout.LayoutParams(0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f));
                row.addView(spacer);
            }
        }
        refreshSelection();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSelection();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    /** Mark the selected card (accent border + checkmark)
     * and plain borders on the rest. */
    private void refreshSelection() {
        int selected = MainActivity.getLightDanceStyle(this);
        for (int s = 0; s < LightDance.NAMES.length; s++) {
            boolean on = (s == selected);
            if (cardRoots[s] != null) {
                cardRoots[s].setBackgroundResource(on
                        ? R.drawable.card_light_dance_selected
                        : R.drawable.card_light_dance);
            }
            if (cardChecks[s] != null) {
                cardChecks[s].setVisibility(
                        on ? View.VISIBLE : View.GONE);
            }
        }
    }

    /** Push the stored transparency onto every preview. */
    private void applyPreviewAlpha() {
        float alpha = MainActivity.lightDanceAlpha(this);
        for (int s = 0; s < previews.length; s++) {
            if (previews[s] != null) previews[s].setAlphaFactor(alpha);
        }
    }

    /** One frame for all nine previews: the real 16-band
     * spectrum when the music is audible, a simulated
     * spectrum otherwise, then per-style bar levels from
     * the same mapping the drive panel uses. */
    private void tick() {
        float[] bands = PlayerRouter.lightDanceBands(this);
        boolean audible = bands.length > LightDance.SPECTRUM_BANDS
                && bands[LightDance.SPECTRUM_BANDS] > 0f;
        float[] spectrum;
        if (audible) {
            spectrum = new float[LightDance.SPECTRUM_BANDS];
            System.arraycopy(bands, 0, spectrum, 0,
                    Math.min(bands.length,
                            LightDance.SPECTRUM_BANDS));
        } else {
            spectrum = LightDance.simulatedSpectrum(
                    IslandCallPolicy.eqPhase(
                            SystemClock.elapsedRealtime()));
        }
        float t = (SystemClock.elapsedRealtime() - startMs) / 1000f;
        for (int s = 0; s < previews.length; s++) {
            if (previews[s] == null) continue;
            previews[s].setLevels(
                    LightDance.barLevels(spectrum, s), t);
        }
    }
}
