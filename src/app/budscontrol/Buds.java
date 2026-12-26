// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.IOException;
import java.util.Map;

/** The last thing the earbuds said, shared by the screen, tile, widget and alerts so nobody has to ask twice. */
final class Buds {
    static final int UNKNOWN = 0xFF;
    static final String[] MODES = {"Noise control", "ANC", "Off", "Transparent", "Wind"};
    static final int[] MODE_ICONS = {R.drawable.anc, R.drawable.anc, R.drawable.off, R.drawable.clear, R.drawable.wind};
    private static final int NOTE = 1, POPUP = 2;

    private Buds() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("tile", 0); }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 31
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    static int mode(Context c) {
        int m = prefs(c).getInt("mode", 0);
        return m > 0 && m < MODES.length ? m : 0;
    }

    /** Raw battery byte: low 7 bits percent, high bit charging, 0xFF unknown. 0 left, 1 right, 2 case. */
    static int battery(Context c, int which) { return prefs(c).getInt("battery" + which, UNKNOWN); }
    static boolean known(int raw) { return raw != UNKNOWN; }
    static int percent(int raw) { return Math.min(100, raw & 0x7F); }
    static boolean charging(int raw) { return known(raw) && raw > 0x7F; }

    /** Saves a report and passes on what changed. Partial reports are fine. */
    static void remember(Context c, Map<Integer, byte[]> m) {
        SharedPreferences.Editor e = prefs(c).edit();
        boolean changed = !prefs(c).getBoolean("connected", false);
        byte[] mode = m.get(Proto.ANC), b = m.get(Proto.BATTERY);
        if (mode != null && mode.length > 0 && mode[0] != prefs(c).getInt("mode", 0)) { e.putInt("mode", mode[0]); changed = true; }
        for (int i = 0; b != null && i < 3; i++) {
            int raw = i < b.length ? b[i] & 0xFF : UNKNOWN;
            if (raw != battery(c, i)) { e.putInt("battery" + i, raw); changed = true; }
        }
        e.putBoolean("connected", true).putLong("time", System.currentTimeMillis()).apply();
        if (changed) BudsWidget.refresh(c, null);
        if (b != null) checkLow(c, battery(c, 0), battery(c, 1));
    }

    static void gone(Context c) {
        if (!prefs(c).getBoolean("connected", false)) return;
        prefs(c).edit().putBoolean("connected", false).apply();
        BudsWidget.refresh(c, null);
        c.getSystemService(NotificationManager.class).cancel(NOTE);
        c.getSystemService(NotificationManager.class).cancel(POPUP);
    }

    static boolean connected(Context c) { return prefs(c).getBoolean("connected", false) && Link.headphonesConnected(c); }

    /** One short connection. Skipped if the last answer is newer than maxAge. */
    static void read(Context c, long maxAge) throws IOException {
        long age = System.currentTimeMillis() - prefs(c).getLong("time", 0);
        if (prefs(c).getBoolean("connected", false) && age >= 0 && age < maxAge) return;
        Link.use(c, l -> remember(c, l.status()));
    }

    /** ANC, transparent, off, starting from the mode the earbuds are really in. */
    static void nextMode(Context c) throws IOException {
        Link.use(c, l -> {
            byte[] now = l.status().get(Proto.ANC);
            int mode = now == null || now.length == 0 ? 2 : now[0];
            remember(c, l.set(Proto.ANC, mode == 1 ? 3 : mode == 3 ? 2 : 1));
        });
    }

    // Battery alerts

    /** Percent to warn at, or 0 for off. */
    static int alertAt(Context c) { return prefs(c).getInt("alert", 0); }

    static void setAlertAt(Context c, int percent) {
        prefs(c).edit().putInt("alert", percent).putBoolean("warned", false).apply();
        wire(c);
        if (percent == 0) c.getSystemService(NotificationManager.class).cancel(NOTE);
        else if (connected(c)) checkLow(c, battery(c, 0), battery(c, 1));
    }

    // Battery pop-up

    static boolean popup(Context c) { return prefs(c).getBoolean("popup", false); }

    static void setPopup(Context c, boolean on) {
        prefs(c).edit().putBoolean("popup", on).apply();
        wire(c);
    }

    /** Shows the charge for a few seconds. Silent, because a sound would play in the earbuds just put in. */
    static void showPopup(Context c) {
        int left = battery(c, 0), right = battery(c, 1), box = battery(c, 2);
        if (!popup(c) || Link.hold || !known(left) && !known(right)) return;    // off, or the app is already showing it
        NotificationManager n = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel("popup", "Battery when they connect", NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
        n.createNotificationChannel(ch);
        n.notify(POPUP, new Notification.Builder(c, "popup").setSmallIcon(R.drawable.tile).setColor(Look.color(c, R.color.accent))
                .setContentTitle("Left " + say(left) + ", right " + say(right))
                .setContentText(known(box) ? "Case " + say(box) : "Earbuds connected")
                .setTimeoutAfter(8000).setAutoCancel(true).setLocalOnly(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }

    /** Lets Android wake the app for earbud events only while something needs them. */
    static void wire(Context c) {
        boolean on = alertAt(c) > 0 || popup(c) || BudsWidget.placed(c);
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, BudsReceiver.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    /** True for a bud in use at or below the limit. Zero can mean "no reading", so it never warns. */
    static boolean isLow(int raw, int limit) { return known(raw) && !charging(raw) && percent(raw) > 0 && percent(raw) <= limit; }

    /** Warns once each time the charge runs down, and takes the warning back once they've charged. */
    static void checkLow(Context c, int left, int right) {
        int at = alertAt(c);
        if (at == 0) return;
        boolean low = isLow(left, at) || isLow(right, at);
        boolean warned = prefs(c).getBoolean("warned", false);
        NotificationManager n = c.getSystemService(NotificationManager.class);
        if (low && !warned) {
            prefs(c).edit().putBoolean("warned", true).apply();
            n.createNotificationChannel(new NotificationChannel("battery", "Low earbud battery", NotificationManager.IMPORTANCE_DEFAULT));
            String text = left == right ? percent(left) + "% left" : "Left " + say(left) + ", right " + say(right);
            n.notify(NOTE, new Notification.Builder(c, "battery").setSmallIcon(R.drawable.tile).setColor(Look.color(c, R.color.accent))
                    .setContentTitle("Earbuds are running low").setContentText(text).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
        } else if (!low && warned && !isLow(left, at + 5) && !isLow(right, at + 5)) {
            prefs(c).edit().putBoolean("warned", false).apply();
            n.cancel(NOTE);
        }
    }

    static String say(int raw) { return known(raw) ? percent(raw) + "%" + (charging(raw) ? ", charging" : "") : "unknown"; }
}
