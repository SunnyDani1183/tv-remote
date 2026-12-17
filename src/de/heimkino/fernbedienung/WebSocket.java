package de.heimkino.fernbedienung;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Base64;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Minimaler WebSocket-Client (RFC 6455) für Textnachrichten, mit ws:// und wss:// (selbstsigniert). */
final class WebSocket implements Closeable {
    private static final SecureRandom RNG = new SecureRandom();
    private final Socket sock;
    private final DataInputStream in;
    private final OutputStream out;

    private WebSocket(Socket sock) throws IOException {
        this.sock = sock;
        this.in = new DataInputStream(sock.getInputStream());
        this.out = sock.getOutputStream();
    }

    static WebSocket connect(String url, int timeoutMs) throws Exception {
        URI u = URI.create(url);
        boolean tls = "wss".equals(u.getScheme());
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        Socket s;
        if (tls) {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) {}
                public void checkServerTrusted(X509Certificate[] c, String a) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, RNG);
            s = ctx.getSocketFactory().createSocket();
        } else {
            s = new Socket();
        }
        try {
            s.connect(new InetSocketAddress(u.getHost(), port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            if (s instanceof SSLSocket) ((SSLSocket) s).startHandshake();
            byte[] keyBytes = new byte[16];
            RNG.nextBytes(keyBytes);
            String path = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath())
                    + (u.getRawQuery() != null ? "?" + u.getRawQuery() : "");
            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + u.getHost() + ":" + port + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + Base64.getEncoder().encodeToString(keyBytes) + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n";
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            // Antwortkopf bis zur Leerzeile lesen
            StringBuilder head = new StringBuilder();
            int c, nl = 0;
            while ((c = s.getInputStream().read()) >= 0) {
                head.append((char) c);
                if (c == '\n') { if (++nl == 2) break; } else if (c != '\r') nl = 0;
            }
            if (!head.toString().startsWith("HTTP/1.1 101")) throw new IOException("WebSocket abgelehnt: " + head.toString().split("\r\n")[0]);
            s.setSoTimeout(0);
            return new WebSocket(s);
        } catch (Exception e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** Lese-Zeitlimit in ms (0 = unbegrenzt); bei Ablauf wirft readText eine SocketTimeoutException. */
    void setReadTimeout(int ms) throws IOException { sock.setSoTimeout(ms); }

    void sendText(String text) throws IOException { send(0x1, text.getBytes(StandardCharsets.UTF_8)); }

    private synchronized void send(int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x80 | opcode);
        int n = payload.length;
        if (n < 126) b.write(0x80 | n);
        else if (n < 65536) { b.write(0x80 | 126); b.write(n >> 8); b.write(n); }
        else { b.write(0x80 | 127); for (int k = 7; k >= 0; k--) b.write((int) ((long) n >> (8 * k))); }
        byte[] mask = new byte[4];
        RNG.nextBytes(mask);
        b.write(mask, 0, 4);
        for (int k = 0; k < n; k++) b.write(payload[k] ^ mask[k & 3]);
        out.write(b.toByteArray());
        out.flush();
    }

    /** Liest die nächste Textnachricht (blockierend). Ping wird beantwortet, Close beendet. */
    String readText() throws IOException {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        while (true) {
            int b0 = in.readUnsignedByte(), b1 = in.readUnsignedByte();
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            long len = b1 & 0x7F;
            if (len == 126) len = in.readUnsignedShort();
            else if (len == 127) len = in.readLong();
            byte[] mask = null;
            if ((b1 & 0x80) != 0) { mask = new byte[4]; in.readFully(mask); }
            byte[] data = new byte[(int) len];
            in.readFully(data);
            if (mask != null) for (int k = 0; k < data.length; k++) data[k] ^= mask[k & 3];
            if (op == 0x8) throw new EOFException("WebSocket vom Gerät geschlossen");
            if (op == 0x9) { send(0xA, data); continue; }
            if (op == 0xA) continue;
            msg.write(data, 0, data.length);
            if (fin) return new String(msg.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) {}
    }
}
