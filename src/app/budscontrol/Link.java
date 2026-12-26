// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One blocking connection to the earbuds. Call only from {@link #IO}. */
@SuppressLint("MissingPermission")
final class Link {
    interface Job { void run(Link link) throws IOException; }

    /** A failure the screen can explain and offer a fix for. */
    static final class Trouble extends IOException {
        static final int OFF = 1, UNPAIRED = 2, SILENT = 3, REFUSED = 4, DENIED = 5;
        final int kind;
        Trouble(int kind, String text) { super(text); this.kind = kind; }
    }

    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    /** True while the screen is open, so the connection stays up between taps. */
    static volatile boolean hold;
    /** Told what the earbuds report without being asked, or null when they drop the connection. Runs on {@link #IO}. */
    static volatile Consumer<Map<Integer, byte[]>> push;
    private static Link current;

    static final UUID SPP = UUID.fromString("0cf12d31-fac3-4553-bd80-d6832e7b3931");
    /** The earbuds drop commands that arrive back to back. */
    private static final long GAP = 45;

    private final BlockingQueue<byte[]> in = new LinkedBlockingQueue<>();
    private static final byte[] CLOSED = new byte[0];
    private final Proto.Decoder decoder = new Proto.Decoder();
    private BluetoothSocket socket;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writer;
    private volatile boolean dead;
    private volatile boolean asking;
    private Map<Integer, byte[]> first;
    private long lastSent;
    private int seq;

    /** Connects if needed, runs the job, and disconnects again unless the screen is open. */
    static void use(Context c, Job job) throws IOException {
        try {
            if (current == null || current.dead) { drop(); current = open(c.getApplicationContext()); }
            job.run(current);
        } catch (IOException | RuntimeException e) {
            // A refused setting says nothing about the connection, so keep that one.
            if (!(e instanceof Trouble) || ((Trouble) e).kind != Trouble.REFUSED) drop();
            if (e instanceof SecurityException) throw new Trouble(Trouble.DENIED, "Allow Nearby devices so the app can reach your earbuds.");
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        } finally {
            if (!hold) drop();
        }
    }

    static void drop() {
        if (current != null) current.close();
        current = null;
    }

    private static Link open(Context c) throws IOException {
        BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
        if (a == null || !a.isEnabled()) throw new Trouble(Trouble.OFF, "Bluetooth is off.");
        List<BluetoothDevice> found = new ArrayList<>();
        for (BluetoothDevice d : a.getBondedDevices()) if (isRose(d)) found.add(d);
        if (found.isEmpty()) throw new Trouble(Trouble.UNPAIRED, "No ROSE earbuds are paired with this phone yet.");
        // Serial first, then the control service that the Linux tool uses on this model.
        // With no headphones connected one try is enough: more only pages an earbud that's asleep in its case.
        boolean here = headphonesConnected(c);
        for (BluetoothDevice d : found) {
            for (int way = 0; way < (here ? 3 : 1); way++) {    // serial, serial again, control service
                Link l = new Link();
                boolean opened = false;
                try {
                    if (way < 2) l.openSerial(d); else l.openGatt(c, d);
                    opened = true;
                    if (l.greet()) return l;
                } catch (IOException e) {
                    android.util.Log.w("Buds", (way < 2 ? "serial" : "gatt") + " failed", e);
                }
                l.close();
                if (opened) way = Math.max(way, 1);             // it opened but stayed silent: a second go won't help
            }
        }
        throw new Trouble(Trouble.SILENT, here
                ? "The earbuds are connected but don't answer. They talk to one app at a time, so force stop ROSELINK first."
                : "The earbuds aren't connected. Take them out of the case and they'll show up here.");
    }

    /** They need a moment after the channel opens, and sometimes answer only the second or third time. */
    private boolean greet() throws IOException {
        pause(150);
        for (int i = 0; i < 3; i++) {
            Map<Integer, byte[]> m = ask();
            if (first == null) first = m; else first.putAll(m);
            if (first.containsKey(Proto.FULL)) break;
        }
        return !first.isEmpty();
    }

    /** True if any headphones are playing through this phone. Cheap: doesn't wake paired earbuds. */
    static boolean headphonesConnected(Context c) {
        if (!Buds.allowed(c)) return false;
        BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
        return a != null && a.isEnabled() && a.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED;
    }

    static boolean isRose(BluetoothDevice d) {
        if (d == null) return false;
        if (d.getUuids() != null)
            for (android.os.ParcelUuid u : d.getUuids()) if (SPP.equals(u.getUuid())) return true;
        String n = d.getName() == null ? "" : d.getName().toLowerCase(Locale.ROOT);
        return n.startsWith("rose") || n.contains("ceramics");
    }

    private void openSerial(BluetoothDevice d) throws IOException {
        socket = d.createRfcommSocketToServiceRecord(SPP);
        socket.connect();
        InputStream s = socket.getInputStream();
        Thread t = new Thread(() -> {
            byte[] b = new byte[1024];
            try {
                for (int n; (n = s.read(b)) > 0; ) heard(Arrays.copyOf(b, n));
            } catch (IOException ignored) { }
            lost();
        }, "buds-read");
        t.setDaemon(true);
        t.start();
    }

    private void heard(byte[] b) {
        in.add(b);
        if (!asking && push != null) IO.execute(this::unasked);
    }

    private void lost() {
        if (dead) return;                                       // we hung up ourselves
        dead = true;
        in.add(CLOSED);
        if (push != null) IO.execute(() -> { Consumer<Map<Integer, byte[]>> p = push; if (p != null && current == this) p.accept(null); });
    }

    /** Hands over whatever arrived between two questions, such as a mode changed by touch. */
    private void unasked() {
        Map<Integer, byte[]> m = new HashMap<>();
        for (byte[] b; (b = in.poll()) != null; ) if (b != CLOSED) m.putAll(decoder.feed(b, b.length));
        m.remove(Proto.ACK);
        Consumer<Map<Integer, byte[]>> p = push;
        if (p != null && !m.isEmpty()) p.accept(m);
    }

    private void openGatt(Context c, BluetoothDevice d) throws IOException {
        CountDownLatch ready = new CountDownLatch(1);
        BluetoothGattCallback cb = new BluetoothGattCallback() {
            @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
                if (state == BluetoothProfile.STATE_CONNECTED) { if (!g.requestMtu(247)) g.discoverServices(); }
                else { lost(); ready.countDown(); }
            }
            @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) { g.discoverServices(); }
            @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
                BluetoothGattService s = g.getService(uuid16(0x00FE));
                BluetoothGattCharacteristic r = s == null ? null : s.getCharacteristic(uuid16(0x00F2));
                BluetoothGattDescriptor cc = r == null ? null : r.getDescriptor(uuid16(0x2902));
                BluetoothGattCharacteristic w = s == null ? null : s.getCharacteristic(uuid16(0x00F1));
                if (w == null || cc == null) { ready.countDown(); return; }
                w.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                g.setCharacteristicNotification(r, true);
                cc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                writer = w;
                if (!g.writeDescriptor(cc)) ready.countDown();
            }
            @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor x, int status) { ready.countDown(); }
            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) { heard(ch.getValue().clone()); }
        };
        gatt = d.connectGatt(c, false, cb, BluetoothDevice.TRANSPORT_BREDR);
        try {
            if (gatt == null || !ready.await(8, TimeUnit.SECONDS) || writer == null || dead)
                throw new IOException("Control service not available");
        } catch (InterruptedException e) { throw new IOException(e); }
    }

    private static UUID uuid16(int v) { return UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", v)); }

    private void close() {
        dead = true;
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        if (gatt != null) { gatt.disconnect(); gatt.close(); }
    }

    /** Sends one message and gathers replies until doneKey shows up or time runs out. */
    private Map<Integer, byte[]> request(int key, byte[] value, int doneKey, long ms) throws IOException {
        asking = true;
        try {
            unasked();
            long wait = lastSent + GAP - System.nanoTime() / 1_000_000;
            if (wait > 0 && lastSent != 0) pause(wait);
            if (dead) throw new IOException("The earbuds disconnected.");
            byte[] f = Proto.frame(seq++ & 0xFF, key, value);
            if (socket != null) socket.getOutputStream().write(f);
            else { writer.setValue(f); if (!gatt.writeCharacteristic(writer)) throw new IOException("Couldn't send to the earbuds."); }
            Map<Integer, byte[]> got = new HashMap<>();
            long end = System.nanoTime() + ms * 1_000_000;
            while (!got.containsKey(doneKey)) {
                byte[] b = in.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (b == null) break;
                if (b == CLOSED) throw new IOException("The earbuds disconnected.");
                got.putAll(decoder.feed(b, b.length));
            }
            return got;
        } catch (InterruptedException e) { throw new IOException(e);
        } finally {
            lastSent = System.nanoTime() / 1_000_000;
            asking = false;
        }
    }

    private Map<Integer, byte[]> ask(byte... keys) throws IOException {
        Map<Integer, byte[]> m = keys.length == 0 ? request(Proto.QUERY, Proto.QUERY_KEYS, Proto.FULL, 1500)
                : request(Proto.QUERY, keys, keys[keys.length - 1], 1500);
        m.remove(Proto.ACK);
        return m;
    }

    /** All settings the earbuds report. The answer that opened the connection counts once, to save a second question. */
    Map<Integer, byte[]> status() throws IOException {
        Map<Integer, byte[]> m = first;
        first = null;
        if (m == null) m = ask();
        if (m.isEmpty()) throw new IOException("The earbuds stopped answering.");
        return m;
    }

    /** Only what can change by itself: battery, and settings with a touch control. */
    Map<Integer, byte[]> quick() throws IOException {
        if (first != null) return status();
        Map<Integer, byte[]> m = ask(Proto.QUICK_KEYS);
        return m.isEmpty() ? status() : m;
    }

    byte[] customEq() throws IOException { return ask((byte) Proto.CUSTOM_EQ).get(Proto.CUSTOM_EQ); }

    private byte[] command(int key, byte... value) throws IOException {
        first = null;
        return request(key, value, Proto.ACK, 1500).get(Proto.ACK);
    }

    /** Changes a setting, then reads it back: the earbuds apply it about half a second after replying. */
    Map<Integer, byte[]> set(int key, int value) throws IOException {
        byte[] want = {(byte) value};
        command(key, want);
        for (int i = 0; i < 6; i++) {
            Map<Integer, byte[]> m = status();
            byte[] now = m.get(key);
            if (now != null && now.length > 0 && now[0] == want[0]) return m;
            pause(300);
        }
        throw new Trouble(Trouble.REFUSED, "The earbuds didn't apply the change.");
    }

    /** Plays or stops the find sound: 1 left, 2 right, 3 both, 4 off. There is no state to read back. */
    void find(int what) throws IOException {
        byte[] ack = command(Proto.FIND, (byte) what);
        if (ack == null) throw new Trouble(Trouble.REFUSED, "The earbuds didn't answer the find command.");
        if (what != 4 && ack.length > 0 && ack[ack.length - 1] == 4)
            throw new Trouble(Trouble.REFUSED, "Your earbuds' firmware can't play a find sound.");
    }

    Map<Integer, byte[]> setCustomEq(int[] db) throws IOException {
        byte[] want = Proto.eqBytes(db);
        command(Proto.EQ, (byte) 4);
        command(Proto.CUSTOM_EQ, want);
        for (int i = 0; i < 6; i++) {
            if (Arrays.equals(customEq(), want)) {
                Map<Integer, byte[]> m = new HashMap<>();
                m.put(Proto.EQ, new byte[]{4});
                m.put(Proto.CUSTOM_EQ, want);
                return m;
            }
            pause(300);
        }
        throw new Trouble(Trouble.REFUSED, "The earbuds didn't save the custom EQ.");
    }

    /** Codec and dual connection restart the earbuds, so a dropped link is expected. */
    void setAndRestart(int key, int value) throws IOException {
        if (dead) throw new IOException("The earbuds disconnected.");
        try { command(key, (byte) value); }
        catch (IOException e) { if (!dead) throw e; }
        drop();
    }

    static void pause(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IOException(e); }
    }
}
