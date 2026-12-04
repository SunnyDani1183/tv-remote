package de.heimkino.fernbedienung;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimaler Protobuf-Kodierer/-Dekodierer (nur Varint und Length-delimited). */
final class Proto {
    private Proto() {}

    static final class W {
        private final ByteArrayOutputStream b = new ByteArrayOutputStream();

        W varint(int field, long v) { tag(field, 0); raw(b, v); return this; }
        W bytes(int field, byte[] d) { tag(field, 2); raw(b, d.length); b.write(d, 0, d.length); return this; }
        W str(int field, String s) { return bytes(field, s.getBytes(StandardCharsets.UTF_8)); }
        W msg(int field, W m) { return bytes(field, m.toBytes()); }
        /** Hängt die Felder einer anderen Nachricht an (gleiche Ebene). */
        W append(W other) { byte[] d = other.toBytes(); b.write(d, 0, d.length); return this; }
        byte[] toBytes() { return b.toByteArray(); }
        private void tag(int field, int type) { raw(b, ((long) field << 3) | type); }
    }

    static void raw(ByteArrayOutputStream b, long v) {
        while ((v & ~0x7FL) != 0) { b.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; }
        b.write((int) v);
    }

    /** Geparste Nachricht: Feldnummer -> Werte (Long oder byte[]). */
    static final class M {
        final Map<Integer, List<Object>> f = new HashMap<>();
        boolean has(int n) { return f.containsKey(n); }
        long num(int n, long def) { List<Object> l = f.get(n); return l != null && l.get(0) instanceof Long ? (Long) l.get(0) : def; }
        byte[] raw(int n) { List<Object> l = f.get(n); return l != null && l.get(0) instanceof byte[] ? (byte[]) l.get(0) : null; }
        M sub(int n) { byte[] d = raw(n); return d == null ? null : parse(d); }
        String str(int n) { byte[] d = raw(n); return d == null ? null : new String(d, StandardCharsets.UTF_8); }
    }

    static M parse(byte[] d) {
        M m = new M();
        int[] p = {0};
        while (p[0] < d.length) {
            long key = readVarint(d, p);
            int field = (int) (key >>> 3), type = (int) (key & 7);
            Object val;
            switch (type) {
                case 0: val = readVarint(d, p); break;
                case 2: {
                    int len = (int) readVarint(d, p);
                    byte[] v = new byte[len];
                    System.arraycopy(d, p[0], v, 0, len);
                    p[0] += len;
                    val = v;
                    break;
                }
                case 1: p[0] += 8; continue;
                case 5: p[0] += 4; continue;
                default: throw new IllegalArgumentException("Protobuf-Typ " + type);
            }
            m.f.computeIfAbsent(field, k -> new ArrayList<>()).add(val);
        }
        return m;
    }

    private static long readVarint(byte[] d, int[] p) {
        long r = 0; int shift = 0;
        while (true) {
            int c = d[p[0]++] & 0xFF;
            r |= (long) (c & 0x7F) << shift;
            if ((c & 0x80) == 0) return r;
            shift += 7;
        }
    }
}
