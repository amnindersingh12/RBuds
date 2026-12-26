// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;
import static org.junit.Assert.*; import static org.robolectric.Shadows.shadowOf;
import android.Manifest; import android.app.*; import android.appwidget.*; import android.bluetooth.*; import android.content.*; import android.graphics.*; import android.os.*; import android.view.*; import android.widget.*;
import java.io.*; import java.time.Duration; import java.util.*; import java.util.function.*;
import org.junit.*; import org.junit.rules.TestName; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.android.controller.ActivityController; import org.robolectric.annotation.*; import org.robolectric.shadows.*; import org.robolectric.shadow.api.Shadow;
@RunWith(RobolectricTestRunner.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = {29, 35, 37}, qualifiers = "w411dp-h923dp-420dpi", shadows = {FakeBuds.Sock.class})
public class AppTest {
    @Rule public TestName name = new TestName();
    Application app; ActivityController<MainActivity> c; MainActivity a; BluetoothDevice dev; BluetoothAdapter bt;
    @Before public void up() {
        app = RuntimeEnvironment.getApplication(); FakeBuds.reset();
        bt = app.getSystemService(BluetoothManager.class).getAdapter();
        shadowOf(bt).setEnabled(true); shadowOf(bt).setProfileConnectionState(BluetoothProfile.A2DP, BluetoothProfile.STATE_CONNECTED);
        dev = bt.getRemoteDevice("00:11:22:33:44:55"); shadowOf(dev).setName("ROSE Ceramics U"); shadowOf(bt).setBondedDevices(Set.of(dev));
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT);
    }
    @After public void down() throws Exception { if (c != null && a != null && !a.isDestroyed()) { try { c.pause().stop().destroy(); } catch (Throwable t) { } } Link.hold = false; Link.push = null; Link.IO.submit(Link::drop).get(); }
    void open() { c = Robolectric.buildActivity(MainActivity.class).setup(); a = c.get(); }
    void ready() { open(); until("connected", () -> has("Connected")); }
    void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    void pass(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }
    void until(String what, BooleanSupplier ok) { long end = System.currentTimeMillis() + 20000; while (System.currentTimeMillis() < end) { idle(); if (ok.getAsBoolean()) return; try { Thread.sleep(10); } catch (InterruptedException e) { } } shot("FAIL-" + name.getMethodName()); fail("never: " + what + "; screen says " + words(root())); }
    View root() { return a.getWindow().getDecorView(); }
    static void walk(View v, Consumer<View> f) { if (v.getVisibility() != View.VISIBLE) return; f.accept(v); if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(((ViewGroup) v).getChildAt(i), f); }
    static List<String> words(View r) { List<String> o = new ArrayList<>(); walk(r, v -> { if (v instanceof TextView && ((TextView) v).getText().length() > 0) o.add(((TextView) v).getText().toString()); }); return o; }
    boolean has(String s) { return words(root()).contains(s); }
    boolean near(String s) { return words(root()).stream().anyMatch(x -> x.contains(s)); }
    View see(String s) { View[] f = {null}; walk(root(), v -> { boolean t = v instanceof TextView && s.contentEquals(((TextView) v).getText()) || s.equals(String.valueOf(v.getContentDescription())); if (t && v.isClickable() && f[0] == null) f[0] = v; }); assertNotNull("no " + s + " in " + words(root()), f[0]); return f[0]; }
    void tap(String s) { View v = see(s); assertTrue(s + " enabled", v.isEnabled()); assertTrue(v.performClick()); }
    void yes() { idle(); AlertDialog d = (AlertDialog) ShadowDialog.getLatestDialog(); assertTrue("dialog up", d.isShowing()); d.getButton(DialogInterface.BUTTON_POSITIVE).performClick(); idle(); }
    boolean picked(String d) { boolean[] r = {false}; walk(root(), v -> { if (d.equals(String.valueOf(v.getContentDescription())) && v.isSelected()) r[0] = true; }); return r[0]; }
    int buds(int k) { return FakeBuds.s.get(k)[0]; }
    void shot(String n) { shot(root(), n); }
    static void shot(View v, String n) { if (System.getProperty("shots") == null) return; Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888); v.draw(new Canvas(b)); try (OutputStream o = new FileOutputStream(System.getProperty("shots") + "/" + n + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, o); } catch (IOException e) { throw new RuntimeException(e); } }
    void event(String action, int state) { app.sendBroadcast(new Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, dev).putExtra(BluetoothProfile.EXTRA_STATE, state)); idle(); }
    void a2dp(int s) { shadowOf(bt).setProfileConnectionState(BluetoothProfile.A2DP, s); event(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, s); }
    void settle() throws Exception { for (int i = 0; i < 4; i++) { Link.IO.submit(() -> { }).get(); idle(); } }

    @Test public void showsBatteryAndMode() { ready(); assertTrue(has("82%") && has("79%") && has("64%, charging")); assertTrue(picked("Noise control, ANC")); assertTrue(picked("ANC strength, Deep")); assertEquals("one question to open, one for the curve", 1, FakeBuds.fullQueries); }
    @Test public void slowStarter() { FakeBuds.ignoreFirst = 1; ready(); }
    @Test public void oddChecksum() { FakeBuds.noHeaderSum = true; ready(); }
    @Test public void changeShowsAtOnceThenSticks() { ready(); tap("Noise control, Transparent"); assertTrue("instant", picked("Noise control, Transparent")); until("applied", () -> buds(9) == 3); assertTrue(has("Transparent")); until("strength swaps", () -> picked("Transparency, Less")); }
    @Test public void quickTapsKeepTheLast() throws Exception { ready(); tap("Noise control, Transparent"); tap("Noise control, Off"); tap("Noise control, Wind"); until("wind", () -> buds(9) == 4); settle(); pass(300); assertTrue(picked("Noise control, Wind")); assertEquals("nothing sent too tightly", 0, FakeBuds.dropped); }
    @Test public void touchShowsUpUnasked() { ready(); int q = FakeBuds.queries; FakeBuds.touch(9, 2); until("off", () -> picked("Noise control, Off")); assertEquals(q, FakeBuds.queries); }
    @Test public void pollIsRareAndSmall() throws Exception { ready(); settle(); int q = FakeBuds.queries, f = FakeBuds.fullQueries; FakeBuds.put(0x0C, 60, 61, 62); pass(9000); settle(); assertEquals("quiet for nine seconds", q, FakeBuds.queries); pass(1500); until("polled", () -> has("60%")); assertEquals("small question", f, FakeBuds.fullQueries); assertTrue("still there", picked("Noise control, ANC")); }
    @Test public void lostAndBack() { ready(); FakeBuds.vanish(); until("told", () -> near("disconnected")); assertTrue(has("82%")); a2dp(BluetoothProfile.STATE_DISCONNECTED); a2dp(BluetoothProfile.STATE_CONNECTED); pass(1600); until("back by itself", () -> has("Connected")); assertFalse(near("disconnected")); }
    @Test public void silentEarbudsExplain() { FakeBuds.silent = true; ((ShadowBluetoothDevice) shadowOf(dev)).setName("ROSE Ceramics U"); open(); until("explains", () -> near("force stop ROSELINK")); FakeBuds.silent = false; tap("Try again"); until("connected", () -> has("Connected")); }
    @Test public void inTheCase() { shadowOf(bt).setProfileConnectionState(BluetoothProfile.A2DP, BluetoothProfile.STATE_DISCONNECTED); FakeBuds.refuse = true; open(); until("explains", () -> near("out of the case")); shot("away"); }
    @Test public void bluetoothOff() { shadowOf(bt).setEnabled(false); open(); until("off", () -> near("Bluetooth is off")); tap("Turn on"); assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, shadowOf(a).getNextStartedActivity().getAction()); }
    @Test public void notPaired() { shadowOf(bt).setBondedDevices(Set.of()); open(); until("unpaired", () -> near("paired")); tap("Pair earbuds"); }
    @Test @Config(sdk = {35, 37}) public void permissionRefused() { shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT); open(); assertTrue(near("Allow Nearby devices")); a.onRequestPermissionsResult(1, new String[]{Manifest.permission.BLUETOOTH_CONNECT}, new int[]{-1}); idle(); assertTrue(has("Open settings")); tap("Open settings"); assertFalse(near("SecurityException")); }
    @Test public void equaliser() {
        ready(); tap("Sound tab"); idle(); tap("Sound, Custom"); until("custom", () -> buds(0x2A) == 4 && has("Drag the dots to shape the sound.")); shot("eq");
        EqView[] q = {null}; walk(root(), v -> { if (v instanceof EqView && ((EqView) v).getChildCount() == 10) q[0] = (EqView) v; });
        float w = q[0].getWidth(), x = w * .55f, d = a.getResources().getDisplayMetrics().density, mid = q[0].getHeight() / 2f, step = (q[0].getHeight() - 52 * d) / 12;
        long t = SystemClock.uptimeMillis(); q[0].dispatchTouchEvent(MotionEvent.obtain(t, t, 0, x, mid, 0)); q[0].dispatchTouchEvent(MotionEvent.obtain(t, t, 2, x, mid - 4 * step, 0)); q[0].dispatchTouchEvent(MotionEvent.obtain(t, t, 1, x, mid - 4 * step, 0)); idle();
        assertTrue(near("Tap Apply")); assertEquals("not sent yet", 0, buds(0x3E + 0) == 3 ? 0 : 1);
        c.configurationChange(a.getResources().getConfiguration()); idle(); assertTrue("unsent curve survives", near("Tap Apply"));
        tap("Apply"); until("saved", () -> FakeBuds.s.get(0x3E)[5] == 4); until("done", () -> has("Drag the dots to shape the sound."));
        tap("Save as…"); idle(); yes(); until("listed", () -> has("Curve 1")); shot("eq-saved");
        tap("Sound, Rock"); until("rock", () -> buds(0x2A) == 2 && picked("Sound, Rock")); tap("Curve 1"); until("curve back", () -> buds(0x2A) == 4); tap("Delete Curve 1"); yes(); assertFalse(has("Curve 1"));
    }
    @Test public void find() throws Exception { ready(); tap("Device tab"); idle(); shot("device"); tap("Left"); yes(); until("playing", () -> FakeBuds.finds.equals(List.of(1))); idle(); yes(); until("stopped", () -> FakeBuds.finds.equals(List.of(1, 4))); }
    @Test public void findUnsupported() throws Exception { FakeBuds.noFind = true; ready(); tap("Device tab"); idle(); tap("Both"); yes(); until("says so", () -> near("can't play a find sound")); settle(); assertTrue(has("Connected")); assertFalse(near("Couldn't stop")); }
    @Test public void leavingStopsTheSoundAndLetsGo() throws Exception { ready(); tap("Device tab"); idle(); tap("Left"); yes(); until("playing", () -> FakeBuds.finds.size() == 1); c.pause().stop(); settle(); assertEquals(List.of(1, 4), FakeBuds.finds); assertNull("hung up", FakeBuds.live); int q = FakeBuds.queries; pass(120_000); settle(); assertEquals("silent in the background", q, FakeBuds.queries); }
    @Test public void restartComesBack() { ready(); tap("Device tab"); idle(); tap("Two devices at once"); yes(); until("restarting", () -> near("Restarting")); assertFalse(has("Try again")); FakeBuds.vanish(); a2dp(0); a2dp(2); pass(1600); until("back", () -> has("Connected")); assertEquals(1, buds(0x32)); tap("Preferred codec, LHDC"); idle(); assertTrue(((AlertDialog) ShadowDialog.getLatestDialog()).isShowing()); }
    @Test public void oldFirmwareHidesWhatItLacks() { for (int k : new int[]{0x3E, 0x45, 0x2D, 0x2E, 0x32}) FakeBuds.s.remove(k); ready(); tap("Sound tab"); idle(); tap("Sound, Custom"); until("custom", () -> buds(0x2A) == 4); assertFalse(has("Your curve")); tap("Device tab"); idle(); assertFalse(has("Loudness")); assertFalse(has("Voice prompt volume")); assertFalse(has("Two devices at once")); }

    @Test public void alertOnceThenAgainAfterCharging() throws Exception {
        NotificationManager n = app.getSystemService(NotificationManager.class); shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS");
        ready(); tap("Device tab"); idle(); assertEquals(Intent.class, Intent.class); tap("Low battery alert, 20%"); idle(); assertTrue(picked("Low battery alert, 20%")); assertEquals(0, shadowOf(n).size());
        settle(); FakeBuds.put(0x0C, 18, 35, 60); settle(); pass(10_500); until("warned", () -> shadowOf(n).size() == 1);
        assertEquals("Left 18%, right 35%", shadowOf(n).getAllNotifications().get(0).extras.getString("android.text")); n.cancelAll();
        FakeBuds.put(0x0C, 17, 34, 60); settle(); pass(10_500); until("read", () -> Buds.battery(app, 0) == 17); assertEquals("not twice", 0, shadowOf(n).size());
        FakeBuds.put(0x0C, 0x80 | 60, 0x80 | 60, 60); settle(); pass(10_500); until("read", () -> Buds.battery(app, 0) == (0x80 | 60)); FakeBuds.put(0x0C, 15, 15, 60); settle(); pass(10_500); until("again", () -> shadowOf(n).size() == 1);
        assertEquals("15% left", shadowOf(n).getAllNotifications().get(0).extras.getString("android.text"));
    }
    @Test @Config(sdk = {35, 37}) public void alertAsksFirst() { ready(); tap("Device tab"); idle(); tap("Low battery alert, 10%"); idle(); assertEquals("not on without permission", 0, Buds.alertAt(app)); assertArrayEquals(new String[]{"android.permission.POST_NOTIFICATIONS"}, shadowOf(a).getLastRequestedPermission().requestedPermissions); shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS"); a.onRequestPermissionsResult(2, new String[]{""}, new int[]{0}); idle(); assertEquals("the level that was tapped", 10, Buds.alertAt(app)); }
    int receiver() { return app.getPackageManager().getComponentEnabledSetting(new ComponentName(app, BudsReceiver.class)); }
    void wake(Intent i) throws Exception { new BudsReceiver().onReceive(app, i.putExtra(BluetoothDevice.EXTRA_DEVICE, dev)); settle(); Thread.sleep(50); settle(); }
    @Test public void backgroundAlert() throws Exception {
        NotificationManager n = app.getSystemService(NotificationManager.class); Buds.setAlertAt(app, 20); assertEquals("listening", 1, receiver()); FakeBuds.put(0x0C, 12, 30, 40);
        wake(new Intent(BudsReceiver.LEVEL).putExtra("android.bluetooth.device.extra.BATTERY_LEVEL", 10)); assertEquals(1, shadowOf(n).size()); assertNull("hung up", FakeBuds.live); assertEquals(1, FakeBuds.connects);
        wake(new Intent(BudsReceiver.LEVEL).putExtra("android.bluetooth.device.extra.BATTERY_LEVEL", 10)); assertEquals("not again within a minute", 1, FakeBuds.connects);
        a2dp(0); wake(new Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(BluetoothProfile.EXTRA_STATE, 0)); assertEquals("cleared", 0, shadowOf(n).size());
        Buds.setAlertAt(app, 0); assertEquals("not listening", 2, receiver());
    }
    @Test public void backgroundAlertWhenAnotherAppHoldsThem() throws Exception { NotificationManager n = app.getSystemService(NotificationManager.class); Buds.setAlertAt(app, 20); FakeBuds.refuse = true; BluetoothDevice d = dev; new BudsReceiver().onReceive(app, new Intent(BudsReceiver.LEVEL).putExtra(BluetoothDevice.EXTRA_DEVICE, d).putExtra("android.bluetooth.device.extra.BATTERY_LEVEL", 20)); long end = System.currentTimeMillis() + 20000; while (shadowOf(n).size() == 0 && System.currentTimeMillis() < end) { Thread.sleep(50); idle(); } assertEquals("20% left", shadowOf(n).getAllNotifications().get(0).extras.getString("android.text")); }
    static String extra(NotificationManager n, String k) { return shadowOf(n).getAllNotifications().get(0).extras.getString("android." + k); }
    void connect() throws Exception { new BudsReceiver().onReceive(app, new Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(BluetoothDevice.EXTRA_DEVICE, dev).putExtra(BluetoothProfile.EXTRA_STATE, 2)); settle(); }
    @Test public void popupOnConnect() throws Exception {
        NotificationManager n = app.getSystemService(NotificationManager.class); assertFalse("off at first", Buds.popup(app));
        connect(); assertEquals("nothing while off", 0, shadowOf(n).size());
        Buds.setPopup(app, true); assertEquals("listening", 1, receiver()); Buds.prefs(app).edit().putBoolean("connected", false).apply(); int was = FakeBuds.connects;
        connect(); assertEquals(1, shadowOf(n).size()); assertEquals("Left 82%, right 79%", extra(n, "title")); assertEquals("Case 64%, charging", extra(n, "text"));
        Notification x = shadowOf(n).getAllNotifications().get(0); assertEquals(8000, x.getTimeoutAfter()); NotificationChannel ch = n.getNotificationChannel(x.getChannelId()); assertEquals(NotificationManager.IMPORTANCE_HIGH, ch.getImportance()); assertNull("silent", ch.getSound());
        assertEquals("one short connection", was + 1, FakeBuds.connects); assertNull("hung up", FakeBuds.live);
        a2dp(0); wake(new Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(BluetoothProfile.EXTRA_STATE, 0)); assertEquals("gone with the earbuds", 0, shadowOf(n).size());
        Buds.setPopup(app, false); assertEquals("not listening", 2, receiver());
    }
    @Test public void popupKeepsQuietWithoutAnAnswer() throws Exception { NotificationManager n = app.getSystemService(NotificationManager.class); Buds.setPopup(app, true); FakeBuds.refuse = true; new BudsReceiver().onReceive(app, new Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(BluetoothDevice.EXTRA_DEVICE, dev).putExtra(BluetoothProfile.EXTRA_STATE, 2)); settle(); assertEquals(0, shadowOf(n).size()); }
    @Test public void popupNotOverTheApp() throws Exception { shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS"); ready(); tap("Device tab"); idle(); tap("Battery pop-up"); idle(); assertTrue(Buds.popup(app)); connect(); assertEquals(0, shadowOf(app.getSystemService(NotificationManager.class)).size()); tap("Battery pop-up"); idle(); assertFalse(Buds.popup(app)); }
    @Test @Config(sdk = {35, 37}) public void popupAsksFirst() { ready(); tap("Device tab"); idle(); tap("Battery pop-up"); idle(); assertFalse(Buds.popup(app)); a.onRequestPermissionsResult(2, new String[]{""}, new int[]{0}); idle(); assertTrue(Buds.popup(app)); assertEquals("only what was asked for", 0, Buds.alertAt(app)); }
    @Test public void promptVolume() { ready(); tap("Device tab"); idle(); assertTrue(picked("Voice prompt volume, 3")); tap("Voice prompt volume, 5"); until("five", () -> buds(0x2E) == 5 && picked("Voice prompt volume, 5")); tap("Voice prompt volume, Off"); until("off", () -> buds(0x2E) == 0); }
    @Test public void otherHeadphonesIgnored() throws Exception { BluetoothDevice o = bt.getRemoteDevice("00:11:22:33:44:66"); shadowOf(o).setName("Speaker"); new BudsReceiver().onReceive(app, new Intent(BudsReceiver.LEVEL).putExtra(BluetoothDevice.EXTRA_DEVICE, o).putExtra("android.bluetooth.device.extra.BATTERY_LEVEL", 5)); settle(); assertEquals(0, FakeBuds.connects); }

    @Test public void widget() throws Exception {
        AppWidgetManager m = AppWidgetManager.getInstance(app); ShadowAppWidgetManager sm = shadowOf(m);
        Buds.read(app, 0); View[] v = new View[1];
        for (String s : new String[]{"small:150:64", "wide:340:76", "tall:160:160"}) { String[] p = s.split(":"); View w = widgetView(Integer.parseInt(p[1]), Integer.parseInt(p[2])); assertTrue(s + words(w), words(w).contains("82\nL")); shot(w, "widget-" + p[0]); v[0] = w; }
        new BudsWidget().onReceive(app, new Intent(BudsWidget.NEXT)); settle(); long end = System.currentTimeMillis() + 5000; while (buds(9) != 3 && System.currentTimeMillis() < end) Thread.sleep(20); assertEquals(3, buds(9)); settle(); assertTrue(words(widgetView(340, 76)).contains("Transparent"));
        shadowOf(bt).setProfileConnectionState(BluetoothProfile.A2DP, 0); Buds.gone(app); assertTrue(words(widgetView(340, 76)).contains("Not connected"));
    }
    View widgetView(int w, int h) { Context x = app; float d = app.getResources().getDisplayMetrics().density; RemoteViews r = BudsWidget.views(app, null); FrameLayout f = new FrameLayout(x);
        int layout = w >= 255 ? R.layout.widget_wide : h >= 125 ? R.layout.widget_tall : R.layout.widget_small; if (Build.VERSION.SDK_INT >= 31) try { java.lang.reflect.Method g = null; for (java.lang.reflect.Method q : BudsWidget.class.getDeclaredMethods()) if (q.getName().equals("fill")) g = q; g.setAccessible(true); r = (RemoteViews) g.invoke(null, app, layout, null); } catch (Exception e) { throw new RuntimeException(e); }
        f.addView(r.apply(x, f)); f.measure(View.MeasureSpec.makeMeasureSpec((int) (w * d), 1 << 30), View.MeasureSpec.makeMeasureSpec((int) (h * d), 1 << 30)); f.layout(0, 0, f.getMeasuredWidth(), f.getMeasuredHeight()); return f; }
    @Test public void launcherIcon() { android.graphics.drawable.Drawable d = app.getDrawable(R.drawable.icon); Bitmap b = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888); d.setBounds(0, 0, 300, 300); d.draw(new Canvas(b)); FrameLayout f = new FrameLayout(app); f.setBackground(new android.graphics.drawable.BitmapDrawable(app.getResources(), b)); f.layout(0, 0, 300, 300); shot(f, "icon"); }
    @Test @Config(qualifiers = "w411dp-h923dp-night-420dpi") public void widgetDark() throws Exception { FakeBuds.put(9, 3); Buds.read(app, 0); shot(widgetView(340, 80), "widget-dark"); }
    @Test public void tile() throws Exception { NoiseTile t = Robolectric.setupService(NoiseTile.class); t.onStartListening(); settle(); assertEquals("ANC", String.valueOf(t.getQsTile().getSubtitle())); int q = FakeBuds.connects; t.onStartListening(); settle(); assertEquals("no second look so soon", q, FakeBuds.connects); t.onClick(); settle(); idle(); assertEquals(3, buds(9)); assertEquals("Transparent", String.valueOf(t.getQsTile().getSubtitle())); shadowOf(bt).setProfileConnectionState(BluetoothProfile.A2DP, 0); t.onStartListening(); idle(); assertEquals("Not connected", String.valueOf(t.getQsTile().getSubtitle())); assertEquals(1, t.getQsTile().getState()); }

    int pixel(int x, int y) { Bitmap b = Bitmap.createBitmap(root().getWidth(), root().getHeight(), Bitmap.Config.ARGB_8888); root().draw(new Canvas(b)); return b.getPixel(x, y); }
    void again() { c.recreate(); a = c.get(); idle(); }
    @Test public void looks() throws Exception {
        ready(); assertEquals("opens in AMOLED", Look.AMOLED, Look.now(app)); assertEquals("pure black in daylight", 0xFF000000, pixel(4, 300)); int was = FakeBuds.connects;
        tap("Device tab"); idle(); assertTrue(picked("Theme, AMOLED")); View card = (View) ((View) see("Theme, AMOLED").getParent()).getParent(); int[] at = new int[2]; card.getLocationInWindow(at); assertEquals("cards too", 0xFF000000, pixel(at[0] + card.getWidth() / 2, at[1] + 20));
        again(); assertTrue("still connected at once", has("Connected")); settle(); assertEquals("never let go", was, FakeBuds.connects); assertTrue("same tab", has("Find my earbuds"));
        Look.set(app, Look.PINK); again(); assertEquals(a.getColor(R.color.ground), pixel(4, 300)); assertTrue(picked("Theme, Pink"));
    }
    @Test public void volume() {
        android.media.AudioManager am = app.getSystemService(android.media.AudioManager.class); int s = android.media.AudioManager.STREAM_MUSIC, max = am.getStreamMaxVolume(s); am.setStreamVolume(s, 5, 0);
        ready(); SeekBar[] b = {null}; walk(root(), v -> { if (v instanceof SeekBar) b[0] = (SeekBar) v; }); assertEquals(5, b[0].getProgress()); assertEquals(max, b[0].getMax());
        tap("Volume up"); assertEquals(6, am.getStreamVolume(s)); assertEquals(6, b[0].getProgress()); tap("Volume down"); tap("Volume down"); assertEquals(4, am.getStreamVolume(s)); assertTrue(has(Math.round(400f / max) + "%"));
        am.setStreamVolume(s, 9, 0); app.sendBroadcast(new Intent("android.media.VOLUME_CHANGED_ACTION")); idle(); assertEquals("follows the phone's buttons", 9, b[0].getProgress());
        float d = a.getResources().getDisplayMetrics().density; long t = SystemClock.uptimeMillis(); for (int k : new int[]{0, 2, 1}) b[0].dispatchTouchEvent(MotionEvent.obtain(t, t, k, b[0].getWidth() / 2f, 24 * d, 0)); idle(); assertEquals("dragged to the middle", max / 2f, am.getStreamVolume(s), 1);
        am.setStreamVolume(s, max, 0); app.sendBroadcast(new Intent("android.media.VOLUME_CHANGED_ACTION")); idle(); assertFalse(see("Volume up").isEnabled()); assertEquals(s, a.getVolumeControlStream());
        FakeBuds.vanish(); until("told", () -> near("disconnected")); assertFalse("not the speaker", b[0].isEnabled()); assertFalse(see("Volume down").isEnabled());
    }
    @Test public void volumeCanBeSwitchedOff() { ready(); see("Volume up"); tap("Device tab"); idle(); tap("Volume control"); idle(); tap("Listen tab"); idle(); assertFalse(has("Volume")); c.recreate(); a = c.get(); idle(); assertFalse("stays off", has("Volume")); tap("Device tab"); idle(); tap("Volume control"); idle(); tap("Listen tab"); idle(); see("Volume up"); }
    @Test public void firmware() { FakeBuds.s.remove(0x45); ready(); tap("Device tab"); idle(); assertTrue(has("Version 3.3.0")); assertTrue(near("Custom EQ")||near("custom EQ")); assertTrue(has("Not reported: Loudness")); }
    @Test @Config(sdk = {35, 37}) public void phoneLook() { Look.set(app, Look.PHONE); ready(); assertEquals(a.getColor(android.R.color.system_neutral1_50), pixel(4, 300)); assertEquals(a.getColor(android.R.color.system_accent1_600), Look.color(a, R.color.accent)); tourAs("phone-light"); }
    @Test @Config(sdk = {35, 37}, qualifiers = "w411dp-h923dp-night-420dpi") public void phoneLookDark() throws Exception { Look.set(app, Look.PHONE); ready(); assertEquals(a.getColor(android.R.color.system_neutral1_900), pixel(4, 300)); tourAs("phone-dark"); Buds.read(app, 0); shot(widgetView(340, 80), "widget-phone-dark"); Look.set(app, Look.AMOLED); shot(widgetView(340, 80), "widget-amoled"); }
    @Test public void pinkTour() { Look.set(app, Look.PINK); tour("pink"); }
    void tour(String n) { ready(); tourAs(n); }
    void tourAs(String n) { app.getSystemService(android.media.AudioManager.class).setStreamVolume(3, 9, 0); app.sendBroadcast(new Intent("android.media.VOLUME_CHANGED_ACTION")); idle(); shot(n + "-listen"); tap("Sound tab"); idle(); tap("Sound, Custom"); until("c", () -> has("Drag the dots to shape the sound.")); a.store("Bass", new int[]{6, 5, 3, 1, 0, 0, 0, 1, 2, 2}); a.store("Late night calls", new int[]{-4, -3, -1, 2, 4, 4, 3, 1, -2, -4}); see("Flat"); FakeBuds.touch(0x0E, 1); until("game", () -> has("Bass")); shot(n + "-sound"); tap("Device tab"); idle(); shot(n + "-device"); ScrollView[] sv = {null}; walk(root(), v -> { if (v instanceof ScrollView) sv[0] = (ScrollView) v; }); sv[0].scrollTo(0, 99999); idle(); shot(n + "-device2"); }
    @Test public void tourLight() { tour("light"); }
    @Test @Config(qualifiers = "w411dp-h923dp-night-420dpi") public void tourDark() { tour("dark"); }
    @Test @Config(qualifiers = "w923dp-h411dp-land-night-420dpi") public void tourLandscape() { tour("land"); }
    @Test @Config(qualifiers = "w320dp-h640dp-320dpi") public void tourSmall() { RuntimeEnvironment.setFontScale(1.3f); tour("small"); }
}
