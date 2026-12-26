// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** RoseLink "RS Common V2" framing. Facts from OPerepadia/rosebuds (tested on Ceramics Ultra). */
final class Proto {
    static final int ANC = 0x09, BATTERY = 0x0C, GAME = 0x0E, EQ = 0x2A, CODEC = 0x2B, LEVEL = 0x2C, CLEAR_LEVEL = 0x2D, PROMPT = 0x2E, FIND = 0x2F, DUAL = 0x32, CUSTOM_EQ = 0x3E,
            GAIN = 0x45, FIRMWARE = 0x0D, FULL = 0x01, ACK = 0xFE;
    static final int QUERY = 0xFA;
    static final byte[] QUERY_KEYS = {0x01, 0x07, 0x08, 0x09, 0x0C, 0x0D, 0x0E, 0x12, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F, 0x31,
            0x32, 0x33, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x3F, 0x45, 0x46, 0x49};
    /** The few settings that change by themselves: asking for less keeps the radio quiet. Battery is last, so it ends the wait. */
    static final byte[] QUICK_KEYS = {ANC, GAME, EQ, LEVEL, CLEAR_LEVEL, BATTERY};

    /** ff seq len key value... checksum aa */
    static byte[] frame(int seq, int key, byte... value) {
        byte[] f = new byte[value.length + 6];
        f[0] = (byte) 0xFF;
        f[1] = (byte) seq;
        f[2] = (byte) (value.length + 1);
        f[3] = (byte) key;
        System.arraycopy(value, 0, f, 4, value.length);
        f[f.length - 2] = (byte) sum(f, 0, f.length - 2);
        f[f.length - 1] = (byte) 0xAA;
        return f;
    }

    /** Custom EQ gains are sign-magnitude bytes: bit 7 = minus, low bits = 0..6 dB. */
    static byte[] eqBytes(int[] db) {
        byte[] b = new byte[10];
        for (int i = 0; i < 10; i++) {
            int v = Math.max(-6, Math.min(6, db[i]));
            b[i] = (byte) (v < 0 ? 0x80 | -v : v);
        }
        return b;
    }

    /** Returns null if the reply isn't a usable ten-band curve. */
    static int[] eqGains(byte[] b) {
        if (b == null || b.length != 10) return null;
        int[] db = new int[10];
        for (int i = 0; i < 10; i++) {
            db[i] = (b[i] & 0x80) != 0 ? -(b[i] & 0x7F) : b[i];
            if (Math.abs(db[i]) > 6) return null;
        }
        return db;
    }

    private static int sum(byte[] b, int from, int to) {
        int s = 0;
        for (int i = from; i < to; i++) s += b[i];
        return s & 0xFF;
    }

    /** Some firmware leaves the header byte out of the sum. */
    private static boolean summed(byte[] b, int from, int at) {
        int want = b[at] & 0xFF;
        return sum(b, from, at) == want || sum(b, from + 1, at) == want;
    }

    /** Reassembles dd seq (len key value)... checksum aa from arbitrary chunks. */
    static final class Decoder {
        private byte[] buf = new byte[0];

        /** Returns the settings of every complete frame; keeps any partial tail for the next call. */
        Map<Integer, byte[]> feed(byte[] data, int n) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(buf, 0, buf.length);
            o.write(data, 0, n);
            byte[] b = o.toByteArray();
            Map<Integer, byte[]> out = new LinkedHashMap<>();
            int i = 0, keep = b.length;
            while (i < b.length) {
                if ((b[i] & 0xFF) != 0xDD) { i++; continue; }
                Map<Integer, byte[]> one = new LinkedHashMap<>();
                int p = i + 2, end = -1;
                boolean bad = false;
                while (p < b.length) {
                    int len = b[p] & 0xFF;
                    if (len == 0) { bad = true; break; }
                    if (p + 1 + len > b.length) break;
                    one.put(b[p + 1] & 0xFF, Arrays.copyOfRange(b, p + 2, p + 1 + len));
                    p += 1 + len;
                    if (p + 1 < b.length && (b[p + 1] & 0xFF) == 0xAA && summed(b, i, p)) { end = p + 2; break; }
                }
                if (end > 0) { out.putAll(one); i = end; }
                else if (bad || b.length - i > 1024) i++;           // not a real frame start
                else { if (keep == b.length) keep = i; i++; }       // maybe partial: remember, look for later frames
                if (end > 0) keep = b.length;                       // anything before a good frame is junk
            }
            buf = Arrays.copyOfRange(b, keep, b.length);
            return out;
        }
    }
}
