// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.content.Context;
import android.os.Build;

/** Which colours the app and widget use. Everything asks here by the pink name and gets the match for the chosen look. */
final class Look {
    static final int AMOLED = 0, PHONE = 1, PINK = 2;
    private static final int[] PINKS = {R.color.ground, R.color.card, R.color.well, R.color.track, R.color.ink, R.color.soft,
            R.color.accent, R.color.on_accent, R.color.good, R.color.low};
    private static final int[] PHONES = {R.color.phone_ground, R.color.phone_card, R.color.phone_well, R.color.phone_track, R.color.phone_ink,
            R.color.phone_soft, R.color.phone_accent, R.color.phone_on_accent, R.color.phone_good, R.color.phone_low};
    private static final int[] BLACKS = {R.color.black_ground, R.color.black_card, R.color.black_well, R.color.black_track, R.color.black_ink,
            R.color.black_soft, R.color.black_accent, R.color.black_on_accent, R.color.black_good, R.color.black_low};

    private Look() { }

    /** Android has had wallpaper colours since version 12. */
    static boolean phoneHasColors() { return Build.VERSION.SDK_INT >= 31; }

    static int now(Context c) {
        int look = Buds.prefs(c).getInt("look", AMOLED);
        return look == PHONE && !phoneHasColors() ? AMOLED : look;
    }

    static void set(Context c, int look) {
        Buds.prefs(c).edit().putInt("look", look).apply();
        BudsWidget.refresh(c, null);
    }

    static int theme(Context c) { int n = now(c); return n == PHONE ? R.style.Phone : n == AMOLED ? R.style.Black : R.style.App; }

    /** The resource to use in place of a pink one. */
    static int id(Context c, int pink) {
        int n = now(c);
        if (n != PINK) for (int i = 0; i < PINKS.length; i++) if (PINKS[i] == pink) return (n == PHONE ? PHONES : BLACKS)[i];
        return pink;
    }

    /** a with some of b in it, from 0 to 1. */
    static int mix(int a, int b, float some) { return (int) new android.animation.ArgbEvaluator().evaluate(some, a, b); }

    static int color(Context c, int pink) { return c.getColor(id(c, pink)); }
}
