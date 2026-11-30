package com.vadila.remote;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * A small WebSocket client (RFC 6455) for smart TVs on the home network (Samsung on 8001/8002,
 * LG webOS on 3000/3001). It only connects to private network addresses, and only there it accepts
 * the self-signed certificates these TVs use.
 */
public final class Ws {
    public interface Listener {
        void onOpen();

        void onMessage(String text);

        void onClose(String reason);
    }

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_MESSAGE = 8 << 20;

    private final String url;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final Object writeLock = new Object();
    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile boolean closing;
    private volatile boolean open;

    public Ws(String url, Listener listener) {
        this.url = url;
        this.listener = listener;
    }

    /** true for addresses on the home network (and this phone itself) */
    public static boolean allowed(String host) {
        return Ssdp.isLocal(host) || (host != null && host.startsWith("127."));
    }

    /** connects, then reads messages until the connection ends; call it on a background thread */
    public void run(int connectTimeoutMs) {
        String why = "closed";
        try {
            InputStream in = connect(connectTimeoutMs);
            open = true;
            listener.onOpen();
            why = read(in);
        } catch (Exception e) {
            if (!closing) why = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        } finally {
            open = false;
            shut();
            listener.onClose(why);
        }
    }

    public boolean isOpen() {
        return open;
    }

    public boolean send(String text) {
        if (!open) return false;
        try {
            frame(1, text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            shut();
            return false;
        }
    }

    public void close() {
        closing = true;
        if (open) {
            try {
                frame(8, new byte[]{3, (byte) 232});
            } catch (IOException ignored) {
            }
        }
        shut();
    }

    private InputStream connect(int timeoutMs) throws Exception {
        URI u = new URI(url);
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        boolean tls = scheme.equals("wss");
        if (!tls && !scheme.equals("ws")) throw new IOException("bad scheme");
        String host = u.getHost();
        if (!allowed(host)) throw new IOException("not a local address");
        int port = u.getPort() > 0 ? u.getPort() : tls ? 443 : 80;
        Socket s = new Socket();
        socket = s;
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.connect(new InetSocketAddress(host, port), timeoutMs);
        s.setSoTimeout(timeoutMs + 2000);
        if (tls) {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new TrustLocal()}, random);
            SSLSocket t = (SSLSocket) ctx.getSocketFactory().createSocket(s, host, port, true);
            socket = t;
            /* older TVs only speak TLS 1.0/1.1 */
            java.util.List<String> ps = new java.util.ArrayList<>();
            for (String p : t.getSupportedProtocols()) if (p.startsWith("TLSv1")) ps.add(p);
            if (!ps.isEmpty()) t.setEnabledProtocols(ps.toArray(new String[0]));
            t.startHandshake();
            s = t;
        }
        if (closing) throw new IOException("closed");
        String path = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath()) + (u.getRawQuery() != null ? "?" + u.getRawQuery() : "");
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = base64(nonce);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + ":" + port + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: VadilaRemote\r\n\r\n";
        OutputStream o = s.getOutputStream();
        o.write(req.getBytes(StandardCharsets.ISO_8859_1));
        o.flush();
        InputStream in = s.getInputStream();
        String head = readHead(in);
        String first = head.split("\r\n", 2)[0];
        if (!first.matches("HTTP/1\\.[01] 101.*")) throw new IOException(first.isEmpty() ? "no answer" : first);
        String accept = header(head, "Sec-WebSocket-Accept");
        if (accept != null && !accept.equals(acceptFor(key))) throw new IOException("bad handshake");
        s.setSoTimeout(0);
        out = o;
        return in;
    }

    /** reads frames until the server closes; answers pings */
    private String read(InputStream in) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        int messageOp = 0;
        while (true) {
            int b0 = in.read();
            if (b0 < 0) return "ended";
            int b1 = byteOf(in);
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            long len = b1 & 0x7F;
            if (len == 126) len = (byteOf(in) << 8) | byteOf(in);
            else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | byteOf(in);
            }
            if (len < 0 || len > MAX_MESSAGE) throw new IOException("frame too large");
            byte[] mask = (b1 & 0x80) != 0 ? exactly(in, 4) : null;
            byte[] data = exactly(in, (int) len);
            if (mask != null) for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
            if (op == 8) {
                int code = data.length >= 2 ? ((data[0] & 255) << 8) | (data[1] & 255) : 1005;
                String text = data.length > 2 ? new String(data, 2, data.length - 2, StandardCharsets.UTF_8) : "";
                try {
                    frame(8, data.length >= 2 ? new byte[]{data[0], data[1]} : new byte[0]);
                } catch (IOException ignored) {
                }
                return "close " + code + (text.isEmpty() ? "" : " " + text);
            } else if (op == 9) {
                frame(10, data);
            } else if (op == 0 || op == 1 || op == 2) {
                if (op != 0) {
                    message.reset();
                    messageOp = op;
                }
                message.write(data, 0, data.length);
                if (message.size() > MAX_MESSAGE) throw new IOException("message too large");
                if (fin) {
                    if (messageOp == 1) listener.onMessage(new String(message.toByteArray(), StandardCharsets.UTF_8));
                    message.reset();
                }
            }
        }
    }

    /** sends one masked frame (clients must mask everything they send) */
    private void frame(int op, byte[] payload) throws IOException {
        OutputStream o = out;
        if (o == null) throw new IOException("not connected");
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        int n = payload.length;
        ByteArrayOutputStream f = new ByteArrayOutputStream(n + 14);
        f.write(0x80 | op);
        if (n < 126) f.write(0x80 | n);
        else if (n < 65536) {
            f.write(0x80 | 126);
            f.write(n >> 8);
            f.write(n & 255);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write(i >= 4 ? 0 : (n >>> (8 * i)) & 255);
        }
        f.write(mask, 0, 4);
        for (int i = 0; i < n; i++) f.write(payload[i] ^ mask[i & 3]);
        synchronized (writeLock) {
            o.write(f.toByteArray());
            o.flush();
        }
    }

    private void shut() {
        open = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int c = in.read();
            if (c < 0) break;
            b.write(c);
            if (b.size() > 16384) throw new IOException("answer too long");
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : c == '\r' ? 1 : 0;
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    static String header(String head, String name) {
        for (String line : head.split("\r\n")) {
            int i = line.indexOf(':');
            if (i > 0 && line.substring(0, i).trim().equalsIgnoreCase(name)) return line.substring(i + 1).trim();
        }
        return null;
    }

    static String acceptFor(String key) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-1");
        return base64(sha.digest((key + GUID).getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static int byteOf(InputStream in) throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException("ended");
        return c;
    }

    private static byte[] exactly(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int k = in.read(b, got, n - got);
            if (k < 0) throw new EOFException("ended");
            got += k;
        }
        return b;
    }

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    static String base64(byte[] d) {
        StringBuilder s = new StringBuilder((d.length + 2) / 3 * 4);
        for (int i = 0; i < d.length; i += 3) {
            int n = (d[i] & 255) << 16 | (i + 1 < d.length ? (d[i + 1] & 255) << 8 : 0) | (i + 2 < d.length ? d[i + 2] & 255 : 0);
            s.append(B64[n >> 18 & 63]).append(B64[n >> 12 & 63]);
            s.append(i + 1 < d.length ? B64[n >> 6 & 63] : '=');
            s.append(i + 2 < d.length ? B64[n & 63] : '=');
        }
        return s.toString();
    }

    /** smart TVs sign their own certificates; this is only used for addresses on the home network */
    private static final class TrustLocal implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
