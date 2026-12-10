package com.cartracker.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.widget.Button;

/**
 * Shared dark rounded-card styling for the native
 * dialogs (v1.10.73, user order): the sync dialog and
 * the sort dialog must look like the rest of the native
 * UI — a dark card with soft rounded corners — not the
 * default light rectangular dialog. One place, one
 * look: both dialogs call style() and build their
 * buttons from primaryButton()/secondaryButton().
 *
 * Colours (the app's existing palette): card #1E293B
 * on the #0F172A page, 1 dp #334155 stroke, 16 dp
 * corners (the same radius as the light-dance cards);
 * primary buttons #0284C7 (accent), secondary buttons
 * #334155 — the old sync-dialog cancel button was
 * #1E293B, which is INVISIBLE on the #1E293B card, so
 * it is #334155 now. Text on the card is #E2E8F0,
 * secondary text #94A3B8 (the colours the sync dialog
 * already used).
 */
public final class DialogCard {

    /** Card background. */
    public static final int CARD_COLOR = 0xFF1E293B;
    /** Card stroke / divider on the card. */
    public static final int STROKE_COLOR = 0xFF334155;
    /** Soft corner radius, dp. */
    public static final int CORNER_RADIUS_DP = 16;
    /** Text on the card. */
    public static final int TEXT_COLOR = 0xFFE2E8F0;
    /** Secondary text on the card. */
    public static final int MUTED_COLOR = 0xFF94A3B8;
    /** Primary (accent) button background. */
    public static final int PRIMARY_COLOR = 0xFF0284C7;
    /** Secondary button background (visible on the
     * card — NOT the card colour itself). */
    public static final int SECONDARY_COLOR = 0xFF334155;
    /** Check-mark / accent on the card. */
    public static final int CHECK_COLOR = 0xFF38BDF8;

    private DialogCard() {
    }

    /** Style an AlertDialog as a dark rounded card.
     * The window background goes TRANSPARENT so the
     * rounded corners actually show — a rectangular
     * window background would square them off (the
     * classic bug) — and the dialog's content view gets
     * the rounded card drawable. Call AFTER dialog
     * .show(): the window only exists then. */
    public static void style(AlertDialog dialog,
                             View contentView) {
        if (dialog == null) return;
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
        }
        if (contentView != null) {
            contentView.setBackgroundResource(
                    R.drawable.dialog_card_dark);
        }
    }

    /** Accent button (confirm / retry): #0284C7, white
     * bold 16 sp text, 10 dp vertical padding — the
     * sync dialog's old confirm/retry buttons, shared. */
    public static Button primaryButton(Context c,
                                       String text) {
        return dialogButton(c, text, PRIMARY_COLOR);
    }

    /** Secondary button (cancel / close): #334155,
     * white bold 16 sp text — visible on the #1E293B
     * card, unlike the old #1E293B cancel button. */
    public static Button secondaryButton(Context c,
                                         String text) {
        return dialogButton(c, text, SECONDARY_COLOR);
    }

    private static Button dialogButton(Context c,
                                       String text,
                                       int bg) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(null,
                android.graphics.Typeface.BOLD);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(bg);
        float density = c.getResources()
                .getDisplayMetrics().density;
        int vPad = (int) (10 * density + 0.5f);
        b.setPadding(0, vPad, 0, vPad);
        return b;
    }
}
