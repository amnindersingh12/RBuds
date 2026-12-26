// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private static final int LISTEN = 0, SOUND = 1, DEVICE = 2;
    private static final String[] TABS = {"Listen", "Sound", "Device"};
    private static final int[] TAB_ICONS = {R.drawable.tile, R.drawable.eq, R.drawable.box};
    /** Changes made by touch should arrive unasked. This only catches the ones that don't. */
    private static final long POLL = 10_000;

    /** What the earbuds last reported. */
    private final Map<Integer, byte[]> state = new HashMap<>();
    /** What was just tapped, shown at once and dropped when the earbuds answer. */
    private final Map<Integer, Integer> wish = new HashMap<>();
    /** The newest tap for each setting, so a queued older one can be skipped. */
    private final Map<Integer, Integer> newest = new ConcurrentHashMap<>();
    /** Each part of the screen adds how to refresh itself here. */
    private final List<Runnable> parts = new ArrayList<>();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::poll, load = this::load;
    private int tab, jobs, taps;
    private boolean connected, asked;
    /** EQ dots moved but not sent yet. Kept when you leave the tab. */
    private int[] draft;
    private String trouble, fixLabel;
    private Runnable fix;
    private long restartingUntil;
    private AlertDialog finding;
    private ScrollView scroll;

    // Life of the screen

    @SuppressWarnings("unchecked")
    @Override protected void onCreate(Bundle b) {
        setTheme(Look.theme(this));
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 31) getSplashScreen().setSplashScreenTheme(Look.theme(this));
        Object kept = getLastNonConfigurationInstance();        // a new look or dark mode: same earbuds, still connected
        if (kept instanceof Map) { state.putAll((Map<Integer, byte[]>) kept); connected = true; }
        if (b != null) { tab = b.getInt("tab"); draft = b.getIntArray("draft"); asked = b.getBoolean("asked"); }
        setVolumeControlStream(AudioManager.STREAM_MUSIC);      // the phone's own buttons change the same thing
        build();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("tab", tab);
        b.putIntArray("draft", draft);
        b.putBoolean("asked", asked);
    }

    @Override public Object onRetainNonConfigurationInstance() { return connected ? new HashMap<>(state) : null; }

    /** Rotating or folding lays the page out again but keeps the connection. */
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); build(); }

    @Override protected void onStart() {
        super.onStart();
        Link.hold = true;
        Link.push = m -> ui.post(() -> { if (!Link.hold) return; if (m != null) merge(m); else gone(); });
        IntentFilter f = new IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(VOLUME);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(events, f, RECEIVER_EXPORTED); else registerReceiver(events, f);
        if (Buds.allowed(this)) load();
        else if (!asked) askForBluetooth();
        else denied();
    }

    /** Frees the earbuds for other apps as soon as the screen is left. */
    @Override protected void onStop() {
        super.onStop();
        stopFind();
        ui.removeCallbacks(poll);
        ui.removeCallbacks(load);
        unregisterReceiver(events);
        Link.push = null;
        if (isChangingConfigurations()) return;                 // back in a moment
        Link.hold = false;
        Link.IO.execute(() -> { if (!Link.hold) Link.drop(); });
    }

    /** Sent by Android whenever any volume changes, whoever changed it. */
    private static final String VOLUME = "android.media.VOLUME_CHANGED_ACTION";

    /** Android tells us when the earbuds come and go, so there's no need to keep trying. */
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (VOLUME.equals(i.getAction())) { render(); return; }
            if (!Buds.allowed(c)) return;
            boolean adapter = BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction());
            int s = i.getIntExtra(adapter ? BluetoothAdapter.EXTRA_STATE : BluetoothProfile.EXTRA_STATE, -1);
            if (!adapter && !Link.isRose(i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE))) return;
            if (adapter ? s == BluetoothAdapter.STATE_OFF : s == BluetoothProfile.STATE_DISCONNECTED) {
                if (adapter) load(); else gone();
            } else if (!adapter && s == BluetoothProfile.STATE_CONNECTED && !connected) {
                ui.removeCallbacks(load);
                ui.postDelayed(load, 1500);
            }
        }
    };

    private void askForBluetooth() {
        asked = true;
        say("Allow Nearby devices so the app can reach your earbuds.", "Allow", this::askForBluetooth);
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
    }

    private void denied() {
        boolean again = shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT);
        say(getString(R.string.app_name) + " can't reach your earbuds until you allow Nearby devices.", again ? "Allow" : "Open settings",
                again ? this::askForBluetooth : this::openSettings);
    }

    private void openSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        boolean yes = r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 1) { if (yes) load(); else denied(); }
        else if (yes) { if (afterNotes != null) afterNotes.run(); }
        else {
            render();
            new AlertDialog.Builder(this).setTitle("Notifications are off")
                    .setMessage("The battery pop-up and alerts need permission to show notifications.")
                    .setNegativeButton("Not now", null).setPositiveButton("Open settings", (d, w) -> openSettings()).show();
        }
    }

    // Talking to the earbuds

    private interface Ask { Map<Integer, byte[]> of(Link l) throws IOException; }

    /** Asks in the background, then shows the answer. An answer of null changes nothing. */
    private void run(Ask ask, Runnable after) {
        jobs++;
        ui.removeCallbacks(poll);
        render();
        Link.IO.execute(() -> {
            Map<Integer, byte[]> got = new HashMap<>();
            IOException error = null;
            try { Link.use(this, l -> { Map<Integer, byte[]> m = ask.of(l); if (m != null) got.putAll(m); }); }
            catch (IOException e) { error = e; }
            IOException err = error;
            ui.post(() -> {
                jobs--;
                if (isDestroyed()) return;
                if (after != null) after.run();
                if (err != null) failed(err);
                else if (!got.isEmpty()) merge(got);
                else { render(); if (Link.hold && connected && jobs == 0) ui.postDelayed(poll, POLL); }
            });
        });
    }

    private void load() {
        ui.removeCallbacks(load);
        run(l -> {
            Map<Integer, byte[]> m = new HashMap<>(l.status());
            byte[] curve = l.customEq();
            if (curve != null) m.put(Proto.CUSTOM_EQ, curve);
            return m;
        }, null);
    }

    private void poll() {
        ui.removeCallbacks(poll);
        if (Link.hold && connected && jobs == 0 && finding == null) run(Link::quick, null);
    }

    private void merge(Map<Integer, byte[]> m) {
        state.putAll(m);
        connected = true;
        trouble = null;
        restartingUntil = 0;
        Buds.remember(this, m);
        render();
        ui.removeCallbacks(poll);
        if (Link.hold && jobs == 0) ui.postDelayed(poll, POLL);
    }

    private void failed(IOException e) {
        if (finding != null) { AlertDialog d = finding; finding = null; d.dismiss(); }   // nothing is playing
        int kind = e instanceof Link.Trouble ? ((Link.Trouble) e).kind : 0;
        if (kind == Link.Trouble.REFUSED) {                     // still connected, only this one change failed
            say(e.getMessage(), "OK", () -> { trouble = null; render(); });
            if (Link.hold && jobs == 0) ui.postDelayed(poll, 1000);
            return;
        }
        connected = false;
        if (SystemClock.uptimeMillis() < restartingUntil) {
            render();
            ui.removeCallbacks(load);
            if (Link.hold) ui.postDelayed(load, 3000);
        } else if (kind == Link.Trouble.OFF)
            say(e.getMessage(), "Turn on", () -> startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 1));
        else if (kind == Link.Trouble.UNPAIRED)
            say(e.getMessage(), "Pair earbuds", () -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        else if (kind == Link.Trouble.DENIED) denied();
        else if (kind == 0) say("Lost touch with the earbuds.", "Try again", this::load);
        else say(e.getMessage(), "Try again", this::load);
    }

    @Override protected void onActivityResult(int code, int result, Intent i) { if (result == RESULT_OK) ui.postDelayed(load, 1500); }

    private void gone() {
        connected = false;
        Buds.gone(this);
        if (SystemClock.uptimeMillis() < restartingUntil) { render(); return; }
        say("The earbuds disconnected. They'll show up here when they're back.", "Try again", this::load);
    }

    private void say(String text, String label, Runnable what) {
        trouble = text;
        fixLabel = label;
        fix = what;
        render();
    }

    private boolean has(int key) { byte[] v = state.get(key); return v != null && v.length > 0; }

    private int value(int key) {
        Integer w = wish.get(key);
        return w != null ? w : has(key) ? state.get(key)[0] & 0xFF : -1;
    }

    private void change(int key, int v) {
        if (!connected || value(key) == v) return;
        if (key == Proto.DUAL || key == Proto.CODEC) { restart(key, v); return; }
        int tap = ++taps;
        newest.put(key, tap);
        wish.put(key, v);
        run(l -> newest.get(key) == tap ? l.set(key, v) : null, () -> { if (newest.get(key) == tap) wish.remove(key); });
    }

    private void restart(int key, int v) {
        if (key == Proto.CODEC && v != 0 && value(Proto.DUAL) == 1) {
            new AlertDialog.Builder(this).setTitle("Turn off two devices first")
                    .setMessage("LDAC and LHDC only work with one device connected.").setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Restart earbuds?")
                .setMessage("Sound will stop for a few seconds while they reconnect."
                        + (key == Proto.DUAL && v == 1 ? " With two devices, only AAC and SBC work." : ""))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restart", (d, w) -> {
                    wish.put(key, v);
                    run(l -> { l.setAndRestart(key, v); return null; }, () -> {
                        wish.remove(key);
                        connected = false;
                        restartingUntil = SystemClock.uptimeMillis() + 30_000;
                        ui.postDelayed(load, 8000);             // in case Android doesn't say that they're back
                    });
                }).show();
    }

    // Find

    private void startFind(int what, String where) {
        finding = new AlertDialog.Builder(this).setTitle("Playing a sound")
                .setMessage("Listen for " + where + ", then tap Stop.")
                .setPositiveButton("Stop", null).setOnDismissListener(d -> stopFind()).show();
        run(l -> { l.find(what); return null; }, null);
    }

    private void stopFind() {
        if (finding == null) return;
        AlertDialog d = finding;
        finding = null;                                         // dismissing calls back here
        d.dismiss();
        Link.IO.execute(() -> {
            try { Link.use(this, l -> l.find(4)); }
            catch (IOException e) { ui.post(() -> say("Couldn't stop the sound. Put the earbuds in the case.", "OK", () -> { trouble = null; render(); })); }
        });
        ui.postDelayed(poll, POLL);
    }

    // Saved curves live on the phone. The earbuds only hold one custom curve at a time.

    private SharedPreferences curves() { return getSharedPreferences("eq", 0); }

    void store(String name, int[] db) {
        StringBuilder s = new StringBuilder();
        for (int v : db) s.append(s.length() == 0 ? "" : ",").append(v);
        curves().edit().putString(name, s.toString()).apply();
    }

    private static int[] parse(Object saved) {
        return Arrays.stream(((String) saved).split(",")).mapToInt(Integer::parseInt).toArray();
    }

    private int[] onBuds() { return Proto.eqGains(state.get(Proto.CUSTOM_EQ)); }
    private int[] curve() { int[] now = onBuds(); return draft != null ? draft : now != null ? now : new int[10]; }

    private void sendCurve(int[] db) {
        int tap = ++taps;
        newest.put(Proto.EQ, tap);
        wish.put(Proto.EQ, 4);
        draft = db;                                             // if it fails, the curve is still on screen to try again
        run(l -> newest.get(Proto.EQ) == tap ? l.setCustomEq(db) : null, () -> {
            if (newest.get(Proto.EQ) == tap) wish.remove(Proto.EQ);
        });
    }

    private void saveAs() {
        int[] db = curve().clone();
        EditText name = new EditText(this);
        name.setHint("Name, such as Bass");
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        FrameLayout pad = new FrameLayout(this);
        pad.setPadding(dp(20), dp(8), dp(20), 0);
        pad.addView(name);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Save this curve").setView(pad)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (x, w) -> {
                    String n = name.getText().toString().trim();
                    for (int i = 1; n.isEmpty(); i++) if (!curves().contains("Curve " + i)) n = "Curve " + i;
                    store(n, db);
                    if (connected) sendCurve(db); else render();
                }).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        name.requestFocus();
    }

    // Alerts and widget

    private Runnable afterNotes;

    /** Turns something on that shows notifications, asking for the permission first if it's missing. */
    private void withNotes(Runnable what) {
        afterNotes = () -> { afterNotes = null; what.run(); render(); };
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        else afterNotes.run();
    }

    private void alertAt(int percent) {
        if (percent > 0) withNotes(() -> Buds.setAlertAt(this, percent));
        else { Buds.setAlertAt(this, 0); render(); }
    }

    private void popup(boolean on) {
        if (on) withNotes(() -> Buds.setPopup(this, true));
        else { Buds.setPopup(this, false); render(); }
    }

    // The page

    private void render() { for (Runnable r : parts) r.run(); }

    private void build() {
        parts.clear();
        boolean wide = getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(Look.color(this, R.color.ground));
        root.setFitsSystemWindows(true);

        LinearLayout left = column(), right = wide && tab != SOUND ? column() : left;
        LinearLayout page = new LinearLayout(this);
        page.setPadding(dp(16), dp(12), dp(16), dp(24));
        page.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        if (right != left) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMarginStart(dp(12));
            page.addView(right, p);
        }
        header(left);
        banner(left);
        if (tab == LISTEN) { hero(left); volume(left); noise(right); extras(right); }
        else if (tab == SOUND) { presets(left); equaliser(left); saved(left); }
        else { look(left); volumeSwitch(left); find(left); alerts(left); connection(right); firmware(right); about(right); }

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.addView(page);
        LinearLayout nav = nav(wide);
        if (wide) { root.addView(nav, new LinearLayout.LayoutParams(dp(88), -1)); root.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1)); }
        else { root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); root.addView(nav, new LinearLayout.LayoutParams(-1, -2)); }
        setContentView(root);
        render();
    }

    private LinearLayout nav(boolean wide) {
        LinearLayout n = new LinearLayout(this);
        n.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        n.setGravity(Gravity.CENTER);
        n.setPadding(dp(8), dp(4), dp(8), dp(4));
        for (int i = 0; i < TABS.length; i++) {
            int to = i;
            TextView t = text(TABS[i], 12, i == tab ? R.color.accent : R.color.soft);
            t.setTypeface(medium());
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(9), 0, dp(7));
            t.setCompoundDrawablePadding(dp(3));
            t.setCompoundDrawables(null, icon(TAB_ICONS[i], 24, i == tab ? R.color.accent : R.color.soft), null, null);
            t.setBackground(press(0, 18));
            t.setSelected(i == tab);
            t.setContentDescription(TABS[i] + " tab");
            t.setOnClickListener(v -> { if (tab == to) { scroll.smoothScrollTo(0, 0); return; } tab = to; build(); });
            n.addView(t, wide ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        }
        return n;
    }

    private void header(LinearLayout to) {
        TextView title = text(getString(R.string.app_name), 28, R.color.ink);
        title.setTypeface(medium());
        title.setAccessibilityHeading(true);
        to.addView(title, below(4));
        TextView s = text("", 14, R.color.soft);
        s.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        to.addView(s, below(2));
        parts.add(() -> {
            boolean restarting = SystemClock.uptimeMillis() < restartingUntil;
            long time = Buds.prefs(this).getLong("time", 0);
            String now = connected ? "Connected" : restarting ? "Restarting the earbuds…" : jobs > 0 ? "Connecting…"
                    : time == 0 ? "Not connected" : "Last seen " + (System.currentTimeMillis() - time < 86_400_000L
                            ? DateFormat.getTimeFormat(this).format(new Date(time)) : DateFormat.getMediumDateFormat(this).format(new Date(time)));
            if (!now.contentEquals(s.getText())) s.setText(now);
            s.setTextColor(Look.color(this, connected ? R.color.good : R.color.soft));
        });
    }

    /** What's wrong and the one thing that fixes it. */
    private void banner(LinearLayout to) {
        LinearLayout c = card(to);
        TextView t = text("", 15, R.color.ink);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        c.addView(t);
        TextView b = button("", true, v -> { Runnable r = fix; trouble = null; render(); if (r != null) r.run(); });
        c.addView(b, below(14));
        parts.add(() -> {
            c.setVisibility(trouble == null ? View.GONE : View.VISIBLE);
            if (trouble == null) return;
            t.setText(trouble);
            b.setText(fixLabel);
        });
    }

    private void hero(LinearLayout to) {
        LinearLayout c = card(to);
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < 2; i++) {
            int n = i;
            LinearLayout one = column();
            one.setGravity(Gravity.CENTER_HORIZONTAL);
            BudView bud = new BudView(this, i == 1);
            one.addView(bud, new LinearLayout.LayoutParams(-1, dp(142)));
            TextView pct = text("", 34, R.color.ink);
            pct.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            pct.setGravity(Gravity.CENTER);
            one.addView(pct, below(6));
            TextView who = text("", 13, R.color.soft);
            who.setGravity(Gravity.CENTER);
            one.addView(who, below(0));
            one.setFocusable(true);
            row.addView(one, new LinearLayout.LayoutParams(0, -2, 1));
            parts.add(() -> {
                int raw = Buds.battery(this, n);
                bud.show(raw);
                bud.setAlpha(connected ? 1 : .45f);
                pct.setText(Buds.known(raw) ? Buds.percent(raw) + "%" : "–");
                pct.setTextColor(Look.color(this, !connected ? R.color.soft : Buds.isLow(raw, 20) ? R.color.low : R.color.ink));
                who.setText((n == 0 ? "Left" : "Right") + (connected && Buds.charging(raw) ? ", charging" : ""));
                one.setContentDescription((n == 0 ? "Left" : "Right") + " earbud battery " + Buds.say(raw));
            });
        }
        c.addView(row);
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        ImageView im = new ImageView(this);
        im.setImageDrawable(icon(R.drawable.box, 24, R.color.soft));
        box.addView(im, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView name = text("Case", 14, R.color.ink);
        name.setPadding(dp(10), 0, dp(14), 0);
        box.addView(name);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(Look.color(this, R.color.accent)));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Look.color(this, R.color.track)));
        box.addView(bar, new LinearLayout.LayoutParams(0, dp(20), 1));
        TextView pct = text("", 14, R.color.ink);
        pct.setPadding(dp(14), 0, 0, 0);
        box.addView(pct);
        box.setFocusable(true);
        c.addView(box, below(18));
        parts.add(() -> {
            int raw = Buds.battery(this, 2);
            box.setVisibility(Buds.known(raw) ? View.VISIBLE : View.GONE);
            box.setAlpha(connected ? 1 : .55f);
            bar.setProgress(Buds.percent(raw), true);
            pct.setText(Buds.percent(raw) + "%" + (Buds.charging(raw) ? ", charging" : ""));
            box.setContentDescription("Case battery " + Buds.say(raw));
        });
    }

    private boolean volumeOn() { return Buds.prefs(this).getBoolean("volume", true); }

    /** The phone's media volume, which is what the earbuds play at. */
    private void volume(LinearLayout to) {
        AudioManager am = getSystemService(AudioManager.class);
        if (am.isVolumeFixed() || !volumeOn()) return;
        LinearLayout c = card(to);
        LinearLayout top = new LinearLayout(this);
        heading(top, "Volume", null);
        TextView pct = text("", 15, R.color.soft);
        pct.setGravity(Gravity.END);
        top.addView(pct, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(top);

        SeekBar bar = new SeekBar(this);
        bar.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        bar.setMin(am.getStreamMinVolume(AudioManager.STREAM_MUSIC));
        bar.setContentDescription("Volume");
        bar.setProgressTintList(ColorStateList.valueOf(Look.color(this, R.color.accent)));
        bar.setThumbTintList(ColorStateList.valueOf(Look.color(this, R.color.accent)));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Look.color(this, R.color.soft)));
        IntConsumer set = v -> {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
            render();                                           // Android may hold it back at its safe hearing limit
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean finger) { if (finger) set.accept(v); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { render(); }
        });
        TextView down = button("\u2212", false, v -> set.accept(Math.max(bar.getMin(), am.getStreamVolume(AudioManager.STREAM_MUSIC) - 1)));
        TextView up = button("+", false, v -> set.accept(Math.min(bar.getMax(), am.getStreamVolume(AudioManager.STREAM_MUSIC) + 1)));
        down.setContentDescription("Volume down");
        up.setContentDescription("Volume up");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(down, new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
        row.addView(up, new LinearLayout.LayoutParams(dp(48), dp(48)));
        c.addView(row, below(10));
        parts.add(() -> {
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (!bar.isPressed()) bar.setProgress(now);         // a finger is on it
            pct.setText(Math.round(now * 100f / bar.getMax()) + "%");
            bar.setEnabled(connected);                          // with the earbuds away this would change the speaker
            usable(down, connected && now > bar.getMin());
            usable(up, connected && now < bar.getMax());
            c.setAlpha(connected ? 1 : .5f);
        });
    }

    private void noise(LinearLayout to) {
        LinearLayout c = card(to);
        heading(c, "Noise control", null);
        choice(c, "Noise control", Proto.ANC, new String[]{"ANC", "Off", "Transparent", "Wind"},
                new int[]{R.drawable.anc, R.drawable.off, R.drawable.clear, R.drawable.wind}, 1, 2, 3, 4);
        LinearLayout deep = column(), open = column();
        c.addView(deep);
        c.addView(open);
        choice(small(deep, "ANC strength"), "ANC strength", Proto.LEVEL, new String[]{"Light", "Medium", "Deep"}, null, 1, 3, 5);
        choice(small(open, "How much you hear"), "Transparency", Proto.CLEAR_LEVEL, new String[]{"Less", "More"}, null, 1, 5);
        parts.add(() -> {
            deep.setVisibility(value(Proto.ANC) == 1 && has(Proto.LEVEL) ? View.VISIBLE : View.GONE);
            open.setVisibility(value(Proto.ANC) == 3 && has(Proto.CLEAR_LEVEL) ? View.VISIBLE : View.GONE);
        });
        shownWith(c, Proto.ANC);
    }

    private void extras(LinearLayout to) {
        LinearLayout c = card(to);
        toggle(c, "Game mode", "Less delay between picture and sound", () -> value(Proto.GAME) == 1, on -> change(Proto.GAME, on ? 1 : 0));
        shownWith(c, Proto.GAME);
    }

    private void presets(LinearLayout to) {
        LinearLayout c = card(to);
        heading(c, "Sound", null);
        choice(c, "Sound", Proto.EQ, new String[]{"HiFi", "Pop", "Rock", "Classic", "Custom"}, null, 0, 1, 2, 3, 4);
        shownWith(c, Proto.EQ);
    }

    private void equaliser(LinearLayout to) {
        LinearLayout c = card(to);
        TextView note = heading(c, "Your curve", "");
        TextView[] send = new TextView[1];
        EqView eq = new EqView(this, false, db -> { draft = db; render(); });
        c.addView(eq, below(12));
        LinearLayout row = new LinearLayout(this);
        TextView flat = button("Flat", false, v -> { draft = new int[10]; render(); });
        send[0] = button("Apply", true, v -> sendCurve(curve().clone()));
        TextView keep = button("Save as…", false, v -> saveAs());
        row.addView(flat, share(0));
        row.addView(keep, share(8));
        row.addView(send[0], share(8));
        c.addView(row, below(14));
        parts.add(() -> {
            if (draft != null && Arrays.equals(draft, onBuds())) draft = null;
            c.setVisibility(onBuds() != null && value(Proto.EQ) == 4 ? View.VISIBLE : View.GONE);
            eq.show(curve());
            eq.setEnabled(connected);
            boolean waiting = wish.containsKey(Proto.EQ);
            note.setText(waiting ? "Sending to the earbuds…" : draft != null ? "Changed. Tap Apply to hear it." : "Drag the dots to shape the sound.");
            usable(send[0], connected && draft != null && !waiting);
        });
    }

    private void saved(LinearLayout to) {
        LinearLayout c = card(to);
        heading(c, "Saved curves", null);
        TextView none = text("Pick Custom, shape a curve, then save it here to switch with one tap.", 14, R.color.soft);
        c.addView(none, below(4));
        LinearLayout list = column();
        c.addView(list);
        String[] last = {null};
        parts.add(() -> {
            Map<String, ?> all = new TreeMap<>(curves().getAll());
            c.setVisibility(state.isEmpty() || onBuds() != null ? View.VISIBLE : View.GONE);
            String key = all + Arrays.toString(onBuds()) + value(Proto.EQ) + connected;
            if (key.equals(last[0])) return;                    // drawing it again would swallow a tap in progress
            last[0] = key;
            none.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
            list.removeAllViews();
            for (Map.Entry<String, ?> e : all.entrySet()) list.addView(savedRow(e.getKey(), parse(e.getValue())), below(8));
        });
    }

    private View savedRow(String name, int[] db) {
        boolean on = value(Proto.EQ) == 4 && Arrays.equals(onBuds(), db);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), 0, dp(4), 0);
        r.setMinimumHeight(dp(60));
        r.setBackground(press(Look.color(this, R.color.well), 18));
        TextView t = text(name, 15, on ? R.color.accent : R.color.ink);
        t.setTypeface(medium());
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        EqView pic = new EqView(this, true, null);
        pic.show(db);
        r.addView(pic, new LinearLayout.LayoutParams(dp(84), dp(38)));
        ImageButton del = new ImageButton(this);
        del.setImageDrawable(icon(R.drawable.trash, 20, R.color.soft));
        del.setBackground(press(0, 24));
        del.setContentDescription("Delete " + name);
        del.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Delete " + name + "?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> { curves().edit().remove(name).apply(); render(); }).show());
        r.addView(del, new LinearLayout.LayoutParams(dp(48), dp(48)));
        r.setContentDescription(name + (on ? ", in use" : ""));
        r.setSelected(on);
        r.setEnabled(connected);
        r.setOnClickListener(v -> { if (!on) sendCurve(db); });
        return r;
    }

    private void find(LinearLayout to) {
        LinearLayout c = card(to);
        heading(c, "Find my earbuds", "Plays a sound. It only reaches earbuds that are still connected.");
        LinearLayout row = new LinearLayout(this);
        String[] names = {"Left", "Right", "Both"}, where = {"the left earbud", "the right earbud", "both earbuds"};
        TextView[] b = new TextView[3];
        for (int i = 0; i < 3; i++) {
            int n = i;
            b[i] = button(names[i], false, v -> new AlertDialog.Builder(this).setTitle("Play a sound?")
                    .setMessage("Take the earbuds out of your ears first. The sound may be loud.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Play sound", (d, w) -> startFind(n + 1, where[n])).show());
            row.addView(b[i], share(i == 0 ? 0 : 8));
        }
        c.addView(row, below(14));
        parts.add(() -> { for (TextView t : b) usable(t, connected); });
    }

    private void look(LinearLayout to) {
        LinearLayout c = card(to);
        boolean phone = Look.phoneHasColors();                  // no wallpaper colours to follow before Android 12
        heading(c, "Theme", phone ? "AMOLED is pure black with your phone's accent. Phone follows Android in light and dark." : "AMOLED is pure black, day and night.");
        int[] looks = phone ? new int[]{Look.AMOLED, Look.PHONE, Look.PINK} : new int[]{Look.AMOLED, Look.PINK};
        Seg s = new Seg(this, "Theme", phone ? new String[]{"AMOLED", "Phone", "Pink"} : new String[]{"AMOLED", "Pink"}, null, i -> {
            if (looks[i] == Look.now(this)) return;
            Look.set(this, looks[i]);
            recreate();
        });
        s.pick(Arrays.binarySearch(looks, Look.now(this)));
        c.addView(s, below(14));
    }

    private void volumeSwitch(LinearLayout to) {
        toggle(card(to), "Volume control", "Shows a volume slider on the Listen tab", this::volumeOn, on -> {
            Buds.prefs(this).edit().putBoolean("volume", on).apply();
            render();
        });
    }

    /** Read only. Updates stay with ROSELINK: a failed firmware write can't be undone. */
    private void firmware(LinearLayout to) {
        LinearLayout c = card(to);
        heading(c, "Earbud firmware", null);
        TextView v = text("", 24, R.color.ink);
        v.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        c.addView(v, below(6));
        TextView yes = text("", 14, R.color.soft), no = text("", 14, R.color.soft);
        c.addView(yes, below(8));
        c.addView(no, below(4));
        c.addView(text("Updates come through ROSELINK. This app never changes firmware.", 14, R.color.soft), below(12));
        String[] names = {"Noise modes", "ANC strength", "Transparency strength", "Custom EQ", "Game mode", "Two devices", "Codec choice", "Loudness", "Prompt volume"};
        int[] keys = {Proto.ANC, Proto.LEVEL, Proto.CLEAR_LEVEL, Proto.CUSTOM_EQ, Proto.GAME, Proto.DUAL, Proto.CODEC, Proto.GAIN, Proto.PROMPT};
        parts.add(() -> {
            StringBuilder n = new StringBuilder(), has = new StringBuilder(), lacks = new StringBuilder();
            if (has(Proto.FIRMWARE)) for (byte x : state.get(Proto.FIRMWARE)) n.append(n.length() == 0 ? "" : ".").append(x & 0xFF);
            for (int i = 0; i < keys.length; i++) {
                StringBuilder s = has(keys[i]) ? has : lacks;
                s.append(s.length() == 0 ? "" : ", ").append(s.length() == 0 ? names[i] : names[i].startsWith("ANC") ? names[i] : names[i].substring(0, 1).toLowerCase(Locale.ROOT) + names[i].substring(1));
            }
            v.setText(n.length() == 0 ? "Version not reported" : "Version " + n);
            yes.setText("Reported by your earbuds: " + has);
            no.setText("Not reported: " + lacks);
            no.setVisibility(lacks.length() == 0 ? View.GONE : View.VISIBLE);
            c.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    private void alerts(LinearLayout to) {
        toggle(card(to), "Battery pop-up", "Shows left, right and case for a few seconds when they connect", () -> Buds.popup(this), this::popup);
        LinearLayout c = card(to);
        heading(c, "Low battery alert", "One notification when an earbud drops to this level. Nothing runs in the background.");
        int[] at = {0, 10, 20, 30};
        Seg s = new Seg(this, "Low battery alert", new String[]{"Off", "10%", "20%", "30%"}, null, i -> alertAt(at[i]));
        c.addView(s, below(14));
        parts.add(() -> s.pick(Arrays.binarySearch(at, Buds.alertAt(this))));
        AppWidgetManager m = getSystemService(AppWidgetManager.class);
        if (m == null || !m.isRequestPinAppWidgetSupported()) return;
        LinearLayout w = card(to);
        heading(w, "Home screen widget", "Battery levels and a noise control button.");
        w.addView(button("Add widget", false, v -> m.requestPinAppWidget(new ComponentName(this, BudsWidget.class), null, null)), below(14));
    }

    private void connection(LinearLayout to) {
        LinearLayout c = card(to);
        toggle(c, "Two devices at once", "Changing this restarts the earbuds", () -> value(Proto.DUAL) == 1, on -> change(Proto.DUAL, on ? 1 : 0));
        shownWith(c, Proto.DUAL);
        LinearLayout k = card(to);
        heading(k, "Preferred codec", "LDAC for detail, AAC for longer battery. Changing it restarts the earbuds.");
        choice(k, "Preferred codec", Proto.CODEC, new String[]{"AAC/SBC", "LDAC", "LHDC"}, null, 0, 1, 2);
        shownWith(k, Proto.CODEC);
        LinearLayout g = card(to);
        heading(g, "Loudness", "High is louder at the same volume step. Start low.");
        choice(g, "Loudness", Proto.GAIN, new String[]{"Low", "Medium", "High"}, null, 0, 1, 2);
        shownWith(g, Proto.GAIN);
        LinearLayout v = card(to);
        heading(v, "Voice prompt volume", "How loud the earbuds' own messages and beeps are.");
        choice(v, "Voice prompt volume", Proto.PROMPT, new String[]{"Off", "1", "2", "3", "4", "5"}, null, 0, 1, 2, 3, 4, 5);
        shownWith(v, Proto.PROMPT);
    }

    private void about(LinearLayout to) {
        TextView t = text("", 13, R.color.soft);
        t.setPadding(dp(4), dp(16), dp(4), 0);
        to.addView(t);
        t.setText(getString(R.string.app_name) + " " + version()
                + "\nFor ROSESELSA Ceramics Ultra earbuds. Unofficial, and not made by ROSESELSA.\nFree software under the GNU GPL, with no warranty. No internet access.");
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return ""; }
    }

    // Building blocks

    private void choice(LinearLayout to, String what, int key, String[] names, int[] icons, int... values) {
        Seg s = new Seg(this, what, names, icons, i -> change(key, values[i]));
        to.addView(s, below(14));
        parts.add(() -> {
            int at = -1;
            for (int i = 0; i < values.length; i++) if (values[i] == value(key)) at = i;
            s.pick(at);
        });
    }

    private void toggle(LinearLayout to, String title, String note, BooleanSupplier now, Consumer<Boolean> set) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = column();
        heading(words, title, note);
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        Switch s = new Switch(this);
        s.setContentDescription(title);
        s.setMinHeight(dp(48));
        s.setOnClickListener(v -> { boolean on = s.isChecked(); s.setChecked(now.getAsBoolean()); set.accept(on); });
        r.addView(s);
        to.addView(r);
        parts.add(() -> { if (s.isChecked() != now.getAsBoolean()) s.setChecked(now.getAsBoolean()); });
    }

    /** Hides a card this firmware has nothing to say about, and dims it while the earbuds are away. */
    private void shownWith(View c, int key) {
        parts.add(() -> {
            c.setVisibility(has(key) ? View.VISIBLE : View.GONE);
            c.setAlpha(connected ? 1 : .5f);
        });
    }

    private TextView heading(LinearLayout to, String title, String note) {
        TextView t = text(title, 17, R.color.ink);
        t.setTypeface(medium());
        to.addView(t);
        if (note == null) return t;
        TextView n = text(note, 14, R.color.soft);
        to.addView(n, below(2));
        return n;
    }

    private LinearLayout small(LinearLayout to, String title) {
        TextView t = text(title, 14, R.color.soft);
        to.addView(t, below(16));
        LinearLayout c = column();
        to.addView(c, below(-6));
        return c;
    }

    private LinearLayout card(LinearLayout to) {
        LinearLayout c = column();
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        c.setBackground(Look.now(this) == Look.AMOLED ? glass() : Seg.round(Look.color(this, R.color.card), dp(26)));
        to.addView(c, below(12));
        return c;
    }

    /** Black on black, so the card is drawn by its edge: a hairline that catches the light at the top. */
    private Drawable glass() {
        int edge = Look.color(this, R.color.track), black = Look.color(this, R.color.card);
        GradientDrawable rim = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Look.mix(edge, 0xFFFFFFFF, .07f), Look.mix(edge, black, .45f)});
        rim.setCornerRadius(dp(26));
        LayerDrawable l = new LayerDrawable(new Drawable[]{rim, Seg.round(black, dp(25))});
        l.setLayerInset(1, dp(1), dp(1), dp(1), dp(1));
        l.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        return l;
    }

    private TextView button(String s, boolean main, View.OnClickListener click) {
        TextView t = new Button(this, null, 0, 0);
        t.setText(s);
        t.setTypeface(medium());
        t.setTextColor(Look.color(this, main ? R.color.on_accent : R.color.ink));
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        t.setHeight(dp(48));
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setBackground(press(Look.color(this, main ? R.color.accent : R.color.well), 18));
        t.setFocusable(true);
        t.setOnClickListener(click);
        return t;
    }

    private static void usable(View v, boolean yes) { v.setEnabled(yes); v.setAlpha(yes ? 1 : .4f); }

    private Drawable press(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(Look.color(this, R.color.track)), color == 0 ? null : Seg.round(color, dp(radius)), Seg.round(-1, dp(radius)));
    }

    private Drawable icon(int id, int size, int color) {
        Drawable d = getDrawable(id).mutate();
        d.setTint(Look.color(this, color));
        d.setBounds(0, 0, dp(size), dp(size));
        return d;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Look.color(this, color));
        return t;
    }

    private static Typeface medium() { return Typeface.create("sans-serif-medium", Typeface.NORMAL); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout.LayoutParams below(int gap) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(gap); return p; }
    private LinearLayout.LayoutParams share(int gap) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.setMarginStart(dp(gap)); return p; }
}
