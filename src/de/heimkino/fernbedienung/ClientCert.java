package de.heimkino.fernbedienung;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Eigenes Client-Zertifikat pro Installation (für die Google-TV-Kopplung).
 * Erzeugt beim ersten Aufruf ein RSA-Schlüsselpaar mit selbstsigniertem X.509-Zertifikat
 * und legt es als PKCS12 im privaten App-Speicher ab. Ohne Zusatzbibliotheken (DER von Hand).
 */
final class ClientCert {
    static final char[] PW = "fernbedienung".toCharArray();

    private ClientCert() {}

    static synchronized InputStream open(File dir) throws Exception {
        File f = new File(dir, "client.p12");
        if (!f.exists()) {
            KeyStore ks = create("Fernbedienung");
            File tmp = new File(dir, "client.p12.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { ks.store(out, PW); }
            if (!tmp.renameTo(f)) throw new IllegalStateException("Zertifikat konnte nicht gespeichert werden");
        }
        return new FileInputStream(f);
    }

    static KeyStore create(String commonName) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        KeyPair kp = g.generateKeyPair();

        byte[] sigAlg = seq(oid(1, 2, 840, 113549, 1, 1, 11), new byte[]{0x05, 0x00});   // sha256WithRSAEncryption, NULL
        byte[] name = seq(set(seq(oid(2, 5, 4, 3), tlv(0x0C, commonName.getBytes(StandardCharsets.UTF_8)))));
        long now = System.currentTimeMillis();
        byte[] validity = seq(utcTime(new Date(now - 86400000L)), utcTime(new Date(now + 25L * 365 * 86400000L)));
        byte[] serial = tlv(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray());
        byte[] version = tlv(0xA0, tlv(0x02, new byte[]{2}));   // v3
        byte[] tbs = seq(version, serial, sigAlg, name, validity, name, kp.getPublic().getEncoded());

        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        byte[] sig = s.sign();
        byte[] bitString = new byte[sig.length + 1];
        System.arraycopy(sig, 0, bitString, 1, sig.length);   // 0 ungenutzte Bits
        byte[] der = seq(tbs, sigAlg, tlv(0x03, bitString));

        Certificate cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("client", kp.getPrivate(), PW, new Certificate[]{cert});
        return ks;
    }

    // ------------------------------------------------------------------ DER-Bausteine

    private static byte[] tlv(int tag, byte[] value) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(tag);
        int n = value.length;
        if (n < 128) b.write(n);
        else if (n < 256) { b.write(0x81); b.write(n); }
        else if (n < 65536) { b.write(0x82); b.write(n >> 8); b.write(n); }
        else { b.write(0x83); b.write(n >> 16); b.write(n >> 8); b.write(n); }
        b.write(value, 0, n);
        return b.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts) b.write(p, 0, p.length);
        return b.toByteArray();
    }

    private static byte[] seq(byte[]... parts) { return tlv(0x30, concat(parts)); }

    private static byte[] set(byte[]... parts) { return tlv(0x31, concat(parts)); }

    private static byte[] oid(int... arcs) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(arcs[0] * 40 + arcs[1]);
        for (int k = 2; k < arcs.length; k++) {
            int v = arcs[k];
            byte[] tmp = new byte[5];
            int n = 0;
            do { tmp[n++] = (byte) (v & 0x7F); v >>>= 7; } while (v != 0);
            for (int j = n - 1; j >= 0; j--) b.write(tmp[j] | (j > 0 ? 0x80 : 0));
        }
        return tlv(0x06, b.toByteArray());
    }

    private static byte[] utcTime(Date d) {
        SimpleDateFormat f = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(0x17, f.format(d).getBytes(StandardCharsets.US_ASCII));
    }
}
