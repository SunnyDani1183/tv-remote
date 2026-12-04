package de.heimkino.fernbedienung;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Google TV / Android TV Remote Protocol v2.
 * Kopplung über Port 6467, Steuerung über Port 6466, beide TLS mit Client-Zertifikat.
 */
public final class AtvClient {

    public interface Listener {
        void onConnected();
        void onDisconnected(String reason);
        void onPowerState(boolean on);
        void onVolume(int level, int max, boolean muted);
    }

    // Android-KeyEvent-Codes
    public static final int KEY_HOME = 3, KEY_BACK = 4, KEY_UP = 19, KEY_DOWN = 20, KEY_LEFT = 21,
            KEY_RIGHT = 22, KEY_OK = 23, KEY_VOL_UP = 24, KEY_VOL_DOWN = 25, KEY_POWER = 26,
            KEY_MENU = 82, KEY_PLAY_PAUSE = 85, KEY_MUTE = 164, KEY_INPUT = 178, KEY_SETTINGS = 176;

    private static final int DIR_SHORT = 3;

    private final String host;
    private final SSLContext ctx;
    private final RSAPublicKey clientKey;

    private SSLSocket remote;
    private OutputStream remoteOut;
    private volatile boolean running;

    public AtvClient(String host, InputStream p12, char[] pw) throws Exception {
        this.host = host;
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(p12, pw);
        String alias = ks.aliases().nextElement();
        clientKey = (RSAPublicKey) ks.getCertificate(alias).getPublicKey();
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);
        TrustManager[] trustAll = {new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) {}
            public void checkServerTrusted(X509Certificate[] c, String a) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};
        ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), trustAll, new SecureRandom());
    }

    private SSLSocket open(int port, int readTimeoutMs) throws IOException {
        return open(host, port, 4000, readTimeoutMs);
    }

    private SSLSocket open(String h, int port, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket();
        try {
            s.connect(new InetSocketAddress(h, port), connectTimeoutMs);
            s.setSoTimeout(readTimeoutMs);
            s.startHandshake();
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
        return s;
    }

    public String host() { return host; }

    /** true, wenn unter h ein Fernseher läuft, der mit diesem Zertifikat gekoppelt ist. */
    public boolean probe(String h) {
        try (SSLSocket s = open(h, 6466, 1500, 3000)) {
            return read(new DataInputStream(s.getInputStream())).has(1); // remote_configure
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Sucht im selben /24-Netz wie {@code oldHost} nach dem gekoppelten Fernseher.
     * Erst alle Adressen mit offenem Port 6466 finden, dann jede mit dem Zertifikat prüfen.
     */
    public String findTv(String oldHost) {
        int dot = oldHost.lastIndexOf('.');
        if (dot < 0) return null;
        String prefix = oldHost.substring(0, dot + 1);
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(48);
        java.util.List<java.util.concurrent.Future<String>> fs = new java.util.ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            final String ip = prefix + i;
            if (ip.equals(oldHost)) continue;
            fs.add(ex.submit(() -> {
                try (java.net.Socket sock = new java.net.Socket()) {
                    sock.connect(new InetSocketAddress(ip, 6466), 700);
                    return ip;
                } catch (IOException e) {
                    return null;
                }
            }));
        }
        java.util.List<String> open = new java.util.ArrayList<>();
        for (java.util.concurrent.Future<String> f : fs) {
            try { String ip = f.get(); if (ip != null) open.add(ip); } catch (Exception ignored) {}
        }
        ex.shutdownNow();
        for (String ip : open) if (probe(ip)) return ip;
        return null;
    }

    // ---------- Rahmen: Varint-Länge + Protobuf ----------

    private static void write(OutputStream out, Proto.W msg) throws IOException {
        byte[] d = msg.toBytes();
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        Proto.raw(b, d.length);
        b.write(d, 0, d.length);
        synchronized (out) {
            out.write(b.toByteArray());
            out.flush();
        }
    }

    private static Proto.M read(DataInputStream in) throws IOException {
        long len = 0; int shift = 0;
        while (true) {
            int c = in.read();
            if (c < 0) throw new EOFException("Verbindung vom Fernseher geschlossen");
            len |= (long) (c & 0x7F) << shift;
            if ((c & 0x80) == 0) break;
            shift += 7;
        }
        byte[] d = new byte[(int) len];
        in.readFully(d);
        return Proto.parse(d);
    }

    // ---------- Kopplung ----------

    public final class Pairing implements Closeable {
        private final SSLSocket s;
        private final DataInputStream in;
        private final OutputStream out;

        Pairing(String clientName) throws IOException {
            s = open(6467, 60000);
            in = new DataInputStream(s.getInputStream());
            out = new BufferedOutputStream(s.getOutputStream());
            send(new Proto.W().msg(10, new Proto.W().str(1, "atvremote").str(2, clientName)));
            expect(11);
            Proto.W enc = new Proto.W().varint(1, 3).varint(2, 6); // HEXADECIMAL, 6 Zeichen
            send(new Proto.W().msg(20, new Proto.W().msg(1, enc).varint(3, 1)));
            expect(20);
            send(new Proto.W().msg(30, new Proto.W().msg(1, enc).varint(2, 1)));
            expect(31); // jetzt zeigt der Fernseher den Code
        }

        /** Code vom Fernseher (6 Zeichen, hexadezimal) übermitteln. */
        public void finish(String code) throws Exception {
            code = code.trim().toUpperCase();
            if (!code.matches("[0-9A-F]{6}")) throw new IOException(T.t("Der Code hat 6 Zeichen (0-9, A-F)."));
            RSAPublicKey server = (RSAPublicKey) s.getSession().getPeerCertificates()[0].getPublicKey();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(unsigned(clientKey.getModulus()));
            md.update(unsigned(clientKey.getPublicExponent()));
            md.update(unsigned(server.getModulus()));
            md.update(unsigned(server.getPublicExponent()));
            md.update(hex(code.substring(2)));
            byte[] h = md.digest();
            if ((h[0] & 0xFF) != Integer.parseInt(code.substring(0, 2), 16))
                throw new IOException(T.t("Der Code stimmt nicht. Bitte noch einmal eingeben."));
            send(new Proto.W().msg(40, new Proto.W().bytes(1, h)));
            expect(41);
        }

        private void send(Proto.W inner) throws IOException {
            // OuterMessage: protocol_version = 2, status = 200 (OK) + Inhalt
            Proto.W outer = new Proto.W().varint(1, 2).varint(2, 200).append(inner);
            write(out, outer);
        }

        private void expect(int field) throws IOException {
            Proto.M m = read(in);
            long status = m.num(2, 200);
            if (status != 200) throw new IOException("Fernseher meldet Fehler " + status);
            if (!m.has(field)) throw new IOException("Unerwartete Antwort vom Fernseher");
        }

        @Override public void close() {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    /** Startet die Kopplung; danach zeigt der Fernseher einen Code an. */
    public Pairing startPairing(String clientName) throws IOException {
        return new Pairing(clientName);
    }

    private static byte[] unsigned(BigInteger v) {
        byte[] b = v.toByteArray();
        int i = 0;
        while (i < b.length - 1 && b[i] == 0) i++;
        return Arrays.copyOfRange(b, i, b.length);
    }

    private static byte[] hex(String s) {
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return r;
    }

    // ---------- Fernbedienung ----------

    /** Thrown, wenn der Fernseher das Zertifikat nicht kennt (Kopplung nötig). */
    public static final class NotPairedException extends IOException {
        NotPairedException(Throwable c) { super("Nicht gekoppelt", c); }
    }

    /** Verbindet und blockiert, bis die Verbindung endet. In eigenem Thread aufrufen. */
    public void runRemote(Listener l) throws IOException {
        SSLSocket s;
        try {
            s = open(6466, 0);
        } catch (javax.net.ssl.SSLException e) {
            throw new NotPairedException(e);
        }
        DataInputStream in = new DataInputStream(s.getInputStream());
        OutputStream out = new BufferedOutputStream(s.getOutputStream());
        Proto.M first;
        try {
            first = read(in);
        } catch (javax.net.ssl.SSLException | java.net.SocketException | EOFException e) {
            // Ein nicht gekoppeltes Zertifikat wird oft erst nach dem Handshake abgewiesen.
            try { s.close(); } catch (IOException ignored) {}
            throw new NotPairedException(e);
        }
        synchronized (this) { remote = s; remoteOut = out; running = true; }
        boolean connectedSignalled = false;
        try {
            Proto.M m = first;
            while (true) {
                if (m.has(1)) { // remote_configure
                    write(out, new Proto.W().msg(1, new Proto.W().varint(1, 622).msg(2, new Proto.W()
                            .str(1, "Pixel").str(2, "Google").varint(3, 1).str(4, "1")
                            .str(5, "atvremote").str(6, "1.0.0"))));
                } else if (m.has(2)) { // remote_set_active
                    write(out, new Proto.W().msg(2, new Proto.W().varint(1, 622)));
                    if (!connectedSignalled) { connectedSignalled = true; l.onConnected(); }
                } else if (m.has(8)) { // ping
                    Proto.M p = m.sub(8);
                    write(out, new Proto.W().msg(9, new Proto.W().varint(1, p == null ? 0 : p.num(1, 0))));
                } else if (m.has(40)) { // remote_start
                    Proto.M p = m.sub(40);
                    l.onPowerState(p != null && p.num(1, 0) != 0);
                } else if (m.has(50)) { // Lautstärke
                    Proto.M p = m.sub(50);
                    if (p != null) l.onVolume((int) p.num(7, 0), (int) p.num(6, 100), p.num(8, 0) != 0);
                }
                m = read(in);
            }
        } finally {
            synchronized (this) { running = false; remote = null; remoteOut = null; }
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    public synchronized boolean isConnected() { return running; }

    public void sendKey(int keyCode) throws IOException {
        OutputStream o;
        synchronized (this) { o = remoteOut; }
        if (o == null) throw new IOException("Nicht verbunden");
        write(o, new Proto.W().msg(10, new Proto.W().varint(1, keyCode).varint(2, DIR_SHORT)));
    }

    public void launchApp(String link) throws IOException {
        OutputStream o;
        synchronized (this) { o = remoteOut; }
        if (o == null) throw new IOException("Nicht verbunden");
        write(o, new Proto.W().msg(90, new Proto.W().str(1, link)));
    }

    public synchronized void disconnect() {
        if (remote != null) try { remote.close(); } catch (IOException ignored) {}
    }
}
