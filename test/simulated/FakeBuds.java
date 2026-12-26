// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;
import java.io.*; import java.util.*; import java.util.concurrent.*;
import org.robolectric.annotation.*; import android.bluetooth.BluetoothSocket;
/** Pretend earbuds that follow the public protocol notes, awkward habits included. */
public class FakeBuds {
    static final Map<Integer, byte[]> s = new ConcurrentHashMap<>();
    static volatile boolean refuse, silent, noHeaderSum, noFind; static volatile int ignoreFirst, connects, queries, fullQueries, dropped;
    static final List<Integer> finds = new CopyOnWriteArrayList<>();
    static final ScheduledExecutorService T = Executors.newScheduledThreadPool(2, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
    static volatile Sock live;
    static void reset() {
        s.clear(); refuse = silent = noHeaderSum = noFind = false; ignoreFirst = connects = queries = fullQueries = dropped = 0; finds.clear(); live = null;
        put(1, 0x11, 1); put(9, 1); put(0x0C, 82, 79, 0x80 | 64); put(0x0D, 3, 3, 0); put(0x0E, 0); put(0x2A, 0); put(0x2B, 1); put(0x2C, 5); put(0x2D, 1); put(0x2E, 3); put(0x32, 0); put(0x45, 1);
        put(0x3E, 3, 2, 1, 0, 0x81, 0, 1, 2, 3, 2);
    }
    static void put(int k, int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < b.length; i++) b[i] = (byte) v[i]; s.put(k, b); }
    static byte[] frame(int seq, int[] keys) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(0xDD); o.write(seq);
        for (int k : keys) { byte[] v = k == 0xFE ? new byte[]{0} : k == -4 ? new byte[]{4} : s.get(k); if (v == null) continue; o.write(v.length + 1); o.write(k < 0 ? 0xFE : k); o.write(v, 0, v.length); }
        byte[] b = o.toByteArray(); if (b.length < 4) return new byte[0]; int sum = 0; for (int i = noHeaderSum ? 1 : 0; i < b.length; i++) sum += b[i]; o.write(sum); o.write(0xAA); return o.toByteArray();
    }
    /** Something changed by touching an earbud. */
    static void touch(int k, int v) { put(k, v); Sock x = live; if (x != null) x.out(frame(9, new int[]{k})); }
    static void vanish() { Sock x = live; if (x != null) x.end(); }

    @Implements(BluetoothSocket.class)
    public static class Sock {
        volatile BlockingQueue<Integer> q = new LinkedBlockingQueue<>(); volatile boolean closed; long opened, last;
        @Implementation protected void connect() throws IOException { if (refuse) throw new IOException("read failed, socket might closed or timeout, read ret: -1"); connects++; q = new LinkedBlockingQueue<>(); closed = false; last = 0; opened = System.nanoTime(); live = this; }
        @Implementation protected boolean isConnected() { return live == this; }
        @Implementation protected void close() { end(); }
        void end() { closed = true; q.add(-1); if (live == this) live = null; }
        void out(byte[] b) { int half = b.length / 2; for (int i = 0; i < b.length; i++) q.add(b[i] & 0xFF); }
        @Implementation protected InputStream getInputStream() { final BlockingQueue<Integer> q = this.q; return new InputStream() {
            @Override public int read() throws IOException { try { int v = q.take(); if (v < 0) { q.add(-1); throw new IOException("socket closed"); } return v; } catch (InterruptedException e) { throw new IOException(e); } }
            @Override public int read(byte[] b, int off, int n) throws IOException { b[off] = (byte) read(); int c = 1; while (c < Math.min(n, 7) && q.peek() != null && q.peek() >= 0) b[off + c++] = (byte) read(); return c; } }; }
        @Implementation protected OutputStream getOutputStream() { return new OutputStream() {
            @Override public void write(int b) { throw new AssertionError(); }
            @Override public void write(byte[] f) throws IOException { if (closed) throw new IOException("Broken pipe"); got(f.clone()); } }; }
        void got(byte[] f) {
            long now = System.nanoTime() / 1_000_000; boolean early = now - opened / 1_000_000 < 100, tight = now - last < 40; last = now;
            if (silent || early || tight || ignoreFirst > 0) { if (ignoreFirst > 0) ignoreFirst--; dropped++; return; }
            int seq = f[1] & 0xFF, k = f[3] & 0xFF; byte[] v = Arrays.copyOfRange(f, 4, f.length - 2);
            if (k == 0xFA) { queries++; if (v.length > 20) fullQueries++; int[] ks = new int[v.length]; for (int i = 0; i < ks.length; i++) ks[i] = v[i]; T.schedule(() -> out(frame(seq, ks)), 30, TimeUnit.MILLISECONDS); return; }
            if (k == 0x2F) { finds.add((int) v[0]); out(frame(seq, new int[]{noFind ? -4 : 0xFE})); return; }
            out(frame(seq, new int[]{0xFE}));
            if (k == 0x2B || k == 0x32) { s.put(k, v); T.schedule(this::end, 50, TimeUnit.MILLISECONDS); return; }
            T.schedule(() -> { s.put(k, v); if (k == 0x2C) put(9, 1); }, 400, TimeUnit.MILLISECONDS);
        }
    }
}
