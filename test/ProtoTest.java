// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import java.util.Arrays;
import java.util.Map;

public class ProtoTest {
    static byte[] hex(String s) {
        String[] p = s.trim().split("\\s+");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    static byte[] reply(String body) {
        byte[] b = hex(body + " 00 AA");
        int s = 0;
        for (int i = 0; i < b.length - 2; i++) s += b[i];
        b[b.length - 2] = (byte) s;
        return b;
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok " + what);
    }

    public static void main(String[] a) {
        byte[] q = Proto.frame(5, Proto.QUERY, Proto.QUERY_KEYS);
        int sum = 0;
        for (int i = 0; i < q.length - 2; i++) sum += q[i];
        check((q[0] & 0xFF) == 0xFF && q[1] == 5 && q[2] == Proto.QUERY_KEYS.length + 1 && (q[3] & 0xFF) == Proto.QUERY, "query header");
        check(q[q.length - 2] == (byte) sum && (q[q.length - 1] & 0xFF) == 0xAA, "query checksum and end");
        check(Arrays.equals(Proto.frame(1, Proto.GAME, (byte) 1), hex("FF 01 02 0E 01 11 AA")), "worked example: game mode on");

        byte[] r = reply("DD 05 04 0C E4 50 FF 02 09 01 02 2A 04");
        Map<Integer, byte[]> m = new Proto.Decoder().feed(r, r.length);
        check(m.size() == 3 && Arrays.equals(m.get(0x0C), hex("E4 50 FF")) && m.get(9)[0] == 1, "whole frame");

        Proto.Decoder d = new Proto.Decoder();
        Map<Integer, byte[]> last = null;
        for (byte x : r) last = d.feed(new byte[]{x}, 1);
        check(last.size() == 3, "byte-by-byte frame");

        byte[] junk = hex("12 DD 00 AA 7F");
        byte[] two = new byte[junk.length + 2 * r.length];
        System.arraycopy(junk, 0, two, 0, junk.length);
        System.arraycopy(r, 0, two, junk.length, r.length);
        byte[] r2 = reply("DD 06 03 FE 05 00 02 0E 01");
        two = Arrays.copyOf(two, junk.length + r.length + r2.length);
        System.arraycopy(r2, 0, two, junk.length + r.length, r2.length);
        m = new Proto.Decoder().feed(two, two.length);
        check(m.containsKey(0x0C) && m.containsKey(0xFE) && m.get(0x0E)[0] == 1, "junk then two frames");

        int[] db = {1, -2, 3, -6, 0, 0, 0, 0, 0, 6};
        check(Arrays.equals(Proto.eqBytes(db), hex("01 82 03 86 00 00 00 00 00 06")), "custom EQ encode");
        check(Arrays.equals(Proto.eqGains(Proto.eqBytes(db)), db), "custom EQ round trip");
        check(Proto.eqGains(new byte[3]) == null, "short custom EQ rejected");

        byte[] noHeader = r.clone();
        noHeader[r.length - 2] -= (byte) 0xDD;
        check(new Proto.Decoder().feed(noHeader, noHeader.length).size() == 3, "checksum without the header byte");
        check(Proto.frame(0, Proto.QUERY, Proto.QUICK_KEYS)[2] == Proto.QUICK_KEYS.length + 1, "quick query length");

        byte[] bad = r.clone();
        bad[4] ^= 1;
        check(new Proto.Decoder().feed(bad, bad.length).isEmpty(), "bad checksum rejected");
    }
}
