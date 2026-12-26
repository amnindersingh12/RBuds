// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.os.Build;
import android.util.SizeF;
import android.widget.RemoteViews;
import java.io.IOException;
import java.util.Map;

/** Battery rings and a noise control button for the home screen. */
public class BudsWidget extends AppWidgetProvider {
    static final String NEXT = "app.budscontrol.NEXT";
    private static final int[] RINGS = {R.id.ring0, R.id.ring1, R.id.ring2}, NUMBERS = {R.id.num0, R.id.num1, R.id.num2};
    private static final String[] WHO = {"L", "R", "Case"}, WHOLE = {"Left", "Right", "Case"};

    @Override public void onEnabled(Context c) { Buds.wire(c); }
    @Override public void onDisabled(Context c) { Buds.wire(c); }
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Buds.wire(c); refresh(c, null); }

    @Override public void onReceive(Context c, Intent i) {
        if (!NEXT.equals(i.getAction())) { super.onReceive(c, i); return; }
        refresh(c, "Switching…");
        BudsReceiver.later(this, () -> {
            try { Buds.nextMode(c); refresh(c, null); }
            catch (IOException e) { refresh(c, "No answer"); }
        });
    }

    private static int[] ids(Context c) {
        AppWidgetManager m = c.getSystemService(AppWidgetManager.class);
        return m == null ? new int[0] : m.getAppWidgetIds(new ComponentName(c, BudsWidget.class));
    }

    static boolean placed(Context c) { return ids(c).length > 0; }

    static void refresh(Context c, String message) {
        int[] ids = ids(c);
        if (ids.length > 0) c.getSystemService(AppWidgetManager.class).updateAppWidget(ids, views(c, message));
    }

    static RemoteViews views(Context c, String message) {
        if (Build.VERSION.SDK_INT < 31) return fill(c, R.layout.widget_wide, message);
        return new RemoteViews(Map.of(
                new SizeF(100, 40), fill(c, R.layout.widget_small, message),
                new SizeF(130, 125), fill(c, R.layout.widget_tall, message),
                new SizeF(255, 40), fill(c, R.layout.widget_wide, message)));
    }

    /** Android looks these up when it draws, so the widget follows light, dark and the wallpaper by itself. */
    @android.annotation.TargetApi(31)
    private static void paint(Context c, RemoteViews v, int layout) {
        v.setColorStateList(R.id.root, "setBackgroundTintList", Look.id(c, R.color.card));
        int rings = layout == R.layout.widget_wide ? 3 : 2;
        for (int n = 0; n < rings; n++) {
            v.setColorStateList(RINGS[n], "setProgressTintList", Look.id(c, R.color.accent));
            v.setColorStateList(RINGS[n], "setProgressBackgroundTintList", Look.id(c, R.color.track));
            v.setColor(NUMBERS[n], "setTextColor", Look.id(c, R.color.ink));
        }
        if (layout == R.layout.widget_small) return;
        v.setColorStateList(R.id.noise, "setBackgroundTintList", Look.id(c, R.color.well));
        v.setColorStateList(R.id.icon, "setImageTintList", Look.id(c, R.color.ink));
        v.setColor(R.id.mode, "setTextColor", Look.id(c, R.color.ink));
    }

    private static RemoteViews fill(Context c, int layout, String message) {
        boolean on = Buds.connected(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), layout);
        if (Build.VERSION.SDK_INT >= 31) paint(c, v, layout);
        for (int i = 0; i < (layout == R.layout.widget_wide ? 3 : 2); i++) {
            int raw = Buds.battery(c, i);
            v.setProgressBar(RINGS[i], 100, Buds.known(raw) ? Buds.percent(raw) : 0, false);
            v.setTextViewText(NUMBERS[i], (Buds.known(raw) ? Buds.percent(raw) + (Buds.charging(raw) ? "⚡\uFE0E" : "") : "–") + "\n" + WHO[i]);
            v.setContentDescription(NUMBERS[i], WHOLE[i] + " " + Buds.say(raw));
            if (Build.VERSION.SDK_INT >= 31) v.setFloat(RINGS[i], "setAlpha", on ? 1f : .35f);
        }
        v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (layout != R.layout.widget_small) {
            v.setImageViewResource(R.id.icon, on ? Buds.MODE_ICONS[Buds.mode(c)] : R.drawable.tile);
            v.setTextViewText(R.id.mode, message != null ? message : on ? Buds.MODES[Buds.mode(c)] : "Not connected");
            v.setContentDescription(R.id.noise, on ? "Noise control: " + Buds.MODES[Buds.mode(c)] + ". Tap to switch." : "Earbuds not connected");
            v.setOnClickPendingIntent(R.id.noise, PendingIntent.getBroadcast(c, 0, new Intent(c, BudsWidget.class).setAction(NEXT), PendingIntent.FLAG_IMMUTABLE));
        }
        return v;
    }
}
