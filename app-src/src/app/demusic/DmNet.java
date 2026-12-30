package app.demusic;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Small HTTP client for the app's own networking.
 * <p>
 * Why not {@code HttpURLConnection} with a SOCKS {@link java.net.Proxy}: Java's built-in SOCKS
 * client resolves the host name locally and hands the *IP* to the proxy. When DNS answers with a
 * wrong address (which is exactly the situation the bypass engine exists for), the proxy is
 * pointed at the wrong server. This client speaks SOCKS5 itself and always sends the host name
 * (ATYP=3), the same way the WebView does — so native requests follow the same path as the page.
 */
final class DmNet {
    private DmNet() {
    }

    interface Cancel {
        boolean isCancelled();
    }

    interface Progress {
        void onProgress(long done, long total);
    }

    static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36";

    /** Result of a request. Caller must close {@link #in}. */
    static final class Resp implements java.io.Closeable {
        int code;
        String message = "";
        String url;
        final Map<String, String> headers = new LinkedHashMap<>();
        InputStream in;
        long total = -1;      // body length if known
        boolean chunked;
        Socket socket;

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }

        @Override
        public void close() throws IOException {
            try {
                if (in != null) in.close();
            } finally {
                try {
                    if (socket != null) socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** GET with redirect following. */
    static Resp get(String url, boolean viaProxy, Map<String, String> headers, int connectMs, int readMs) throws IOException {
        return request("GET", url, null, null, viaProxy, headers, connectMs, readMs, true);
    }

    static Resp post(String url, byte[] body, String contentType, boolean viaProxy, Map<String, String> headers, int connectMs, int readMs) throws IOException {
        return request("POST", url, body, contentType, viaProxy, headers, connectMs, readMs, true);
    }

    /** Reads a whole (small) body, trying the bypass proxy first when it is alive, then directly. */
    static byte[] getBytes(String url, Map<String, String> headers, int maxBytes) throws IOException {
        IOException last = null;
        for (boolean viaProxy : routes()) {
            try {
                return readBody(get(url, viaProxy, headers, 7000, 12000), maxBytes);
            } catch (IOException e) {
                last = e;
                DlHelper.noteError(e);
            }
        }
        throw last != null ? last : new IOException("no route");
    }

    /** POST reading a whole (small) body, proxy first then direct. */
    static byte[] postBytes(String url, byte[] body, String contentType, Map<String, String> headers, int maxBytes) throws IOException {
        IOException last = null;
        for (boolean viaProxy : routes()) {
            try {
                return readBody(post(url, body, contentType, viaProxy, headers, 7000, 12000), maxBytes);
            } catch (IOException e) {
                last = e;
                DlHelper.noteError(e);
            }
        }
        throw last != null ? last : new IOException("no route");
    }

    /** Proxy first (if the engine is running), then direct. */
    static boolean[] routes() {
        List<Boolean> r = new ArrayList<>();
        try {
            if (Bypass.isAlive() && Bypass.getPort() > 0) r.add(Boolean.TRUE);
        } catch (Throwable ignored) {
        }
        r.add(Boolean.FALSE);
        boolean[] out = new boolean[r.size()];
        for (int i = 0; i < out.length; i++) out[i] = r.get(i);
        return out;
    }

    static byte[] readBody(Resp resp, int maxBytes) throws IOException {
        try {
            if (resp.code < 200 || resp.code >= 300) throw new IOException("HTTP " + resp.code);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = resp.in.read(buf)) >= 0) {
                bos.write(buf, 0, n);
                if (maxBytes > 0 && bos.size() > maxBytes) throw new IOException("response too large");
            }
            return bos.toByteArray();
        } finally {
            resp.close();
        }
    }

    static Resp request(String method, String url, byte[] body, String contentType, boolean viaProxy,
                        Map<String, String> extra, int connectMs, int readMs, boolean followRedirects) throws IOException {
        IOException last = null;
        String current = url;
        for (int hop = 0; hop <= 6; hop++) {
            URL u = new URL(current);
            boolean tls = "https".equals(u.getProtocol());
            if (!tls && !"http".equals(u.getProtocol())) throw new IOException("unsupported scheme");
            int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
            String host = u.getHost();
            String path = (u.getFile() == null || u.getFile().isEmpty()) ? "/" : u.getFile();

            Socket s = viaProxy ? socksConnect(host, port, connectMs) : new Socket();
            try {
                if (!viaProxy) {
                    s.connect(new InetSocketAddress(host, port), connectMs);
                }
                if (tls) {
                    SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
                    SSLSocket ssl = (SSLSocket) f.createSocket(s, host, port, true);
                    ssl.setUseClientMode(true);
                    ssl.setSoTimeout(readMs);
                    ssl.startHandshake();
                    s = ssl;
                } else {
                    s.setSoTimeout(readMs);
                }
                OutputStream out = s.getOutputStream();
                StringBuilder sb = new StringBuilder(512);
                sb.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
                sb.append("Host: ").append(host).append(port == (tls ? 443 : 80) ? "" : ":" + port).append("\r\n");
                sb.append("User-Agent: ").append(UA).append("\r\n");
                sb.append("Accept: */*\r\n");
                sb.append("Accept-Encoding: identity\r\n");
                sb.append("Connection: close\r\n");
                if (extra != null) {
                    for (Map.Entry<String, String> e : extra.entrySet()) {
                        String k = e.getKey();
                        if (k.equalsIgnoreCase("Host") || k.equalsIgnoreCase("Connection") || k.equalsIgnoreCase("Accept-Encoding")) continue;
                        sb.append(k).append(": ").append(e.getValue()).append("\r\n");
                    }
                }
                if (body != null) {
                    sb.append("Content-Type: ").append(contentType == null ? "application/json" : contentType).append("\r\n");
                    sb.append("Content-Length: ").append(body.length).append("\r\n");
                }
                sb.append("\r\n");
                out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
                if (body != null) out.write(body);
                out.flush();

                Resp r = parseHead(s.getInputStream(), readMs);
                r.url = current;
                r.socket = s;
                if (followRedirects && (r.code == 301 || r.code == 302 || r.code == 303 || r.code == 307 || r.code == 308)) {
                    String loc = r.header("location");
                    r.close();
                    if (loc == null || loc.isEmpty()) throw new IOException("redirect without location");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                return r;
            } catch (IOException e) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
                throw e;
            }
        }
        throw last != null ? last : new IOException("too many redirects");
    }

    /** Reads status line + headers, returns a Resp whose body stream is ready. */
    private static Resp parseHead(InputStream in, int readMs) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int n1 = -1, n2 = -1, n3 = -1;   // previous three bytes, newest first
        while (true) {
            int b = in.read();
            if (b < 0) throw new EOFException("connection closed before headers");
            head.write(b);
            if (head.size() > 65536) throw new IOException("headers too large");
            if (b == '\n' && n1 == '\r' && n2 == '\n' && n3 == '\r') break;
            n3 = n2;
            n2 = n1;
            n1 = b;
        }
        String[] lines = new String(head.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
        if (lines.length == 0) throw new IOException("bad response");
        String[] status = lines[0].split(" ", 3);
        Resp r = new Resp();
        try {
            r.code = Integer.parseInt(status[1]);
        } catch (RuntimeException e) {
            throw new IOException("bad status line: " + lines[0]);
        }
        r.message = status.length > 2 ? status[2] : "";
        for (int i = 1; i < lines.length; i++) {
            int c = lines[i].indexOf(':');
            if (c <= 0) continue;
            r.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
        }
        String te = r.header("transfer-encoding");
        r.chunked = te != null && te.toLowerCase(Locale.US).contains("chunked");
        String cl = r.header("content-length");
        if (!r.chunked && cl != null) {
            try {
                r.total = Long.parseLong(cl.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        r.in = r.chunked ? new ChunkedInput(in) : r.total >= 0 ? new FixedInput(in, r.total) : in;
        return r;
    }

    static final class FixedInput extends InputStream {
        private final InputStream in;
        private long remaining;

        FixedInput(InputStream in, long len) {
            this.in = in;
            this.remaining = len;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = in.read();
            if (b >= 0) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    static final class ChunkedInput extends InputStream {
        private final InputStream in;
        private long left;
        private boolean eof;

        ChunkedInput(InputStream in) {
            this.in = in;
        }

        private boolean needCrLf = false;   // a fully read chunk is followed by CRLF before the next size

        private void nextChunk() throws IOException {
            if (left > 0) {
                skipFully(left);
                expectCrLf();
                needCrLf = false;
            } else if (needCrLf) {
                expectCrLf();
            }
            String line = readLine();
            int semi = line.indexOf(';');
            if (semi >= 0) line = line.substring(0, semi);
            try {
                left = Long.parseLong(line.trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("bad chunk size");
            }
            if (left == 0) {
                while (true) {
                    String t = readLine();
                    if (t == null || t.isEmpty()) break;
                }
                eof = true;
            } else {
                needCrLf = true;
            }
        }

        private void skipFully(long n) throws IOException {
            byte[] buf = new byte[8192];
            while (n > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, n));
                if (r < 0) throw new EOFException();
                n -= r;
            }
        }

        private void expectCrLf() throws IOException {
            int a = in.read(), b = in.read();
            if (a != '\r' || b != '\n') throw new IOException("bad chunk end");
        }

        private String readLine() throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(32);
            int prev = -1;
            while (true) {
                int c = in.read();
                if (c < 0) return bos.size() == 0 ? null : bos.toString("ISO-8859-1");
                if (prev == '\r' && c == '\n') {
                    byte[] bytes = bos.toByteArray();
                    return new String(bytes, 0, bytes.length - 1, StandardCharsets.ISO_8859_1);
                }
                bos.write(c);
                prev = c;
                if (bos.size() > 4096) throw new IOException("chunk line too long");
            }
        }

        @Override
        public int read() throws IOException {
            if (eof) return -1;
            if (left <= 0) {
                nextChunk();
                if (eof) return -1;
            }
            int b = in.read();
            if (b < 0) throw new EOFException();
            left--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (eof) return -1;
            if (left <= 0) {
                nextChunk();
                if (eof) return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n < 0) throw new EOFException();
            left -= n;
            return n;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    /** SOCKS5 handshake without auth; the host name is sent to the proxy (remote DNS). */
    private static Socket socksConnect(String host, int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(Bypass.HOST, Bypass.getPort()), timeoutMs);
            s.setSoTimeout(timeoutMs);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write(new byte[]{5, 1, 0});
            out.flush();
            int v = in.read(), m = in.read();
            if (v != 5 || m != 0) throw new IOException("socks5: no acceptable auth");
            byte[] h = host.getBytes(StandardCharsets.UTF_8);
            if (h.length > 255) throw new IOException("host too long");
            byte[] req = new byte[7 + h.length];
            req[0] = 5;
            req[1] = 1;
            req[2] = 0;
            req[3] = 3;
            req[4] = (byte) h.length;
            System.arraycopy(h, 0, req, 5, h.length);
            req[5 + h.length] = (byte) ((port >>> 8) & 0xff);
            req[6 + h.length] = (byte) (port & 0xff);
            out.write(req);
            out.flush();
            int ver = in.read(), rep = in.read(), rsv = in.read(), atyp = in.read();
            if (ver != 5 || rep != 0) throw new IOException("socks5: connect failed, code " + rep);
            int skip = atyp == 1 ? 4 : atyp == 4 ? 16 : atyp == 3 ? in.read() : 0;
            for (int i = 0; i < skip + 2; i++) {
                if (in.read() < 0) throw new EOFException("socks5: closed");
            }
            return s;
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    /**
     * Downloads {@code url} into {@code part} with resume. Tries proxy first (when alive), then direct,
     * alternating routes on failure, up to {@code attempts} times.
     *
     * @return true when the file is complete, false when cancelled.
     */
    static boolean download(String url, File part, Map<String, String> headers, Cancel cancel, Progress progress, int attempts) throws IOException {
        IOException last = null;
        boolean[] routes = routes();
        boolean preferProxy = routes.length > 1;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (cancel != null && cancel.isCancelled()) return false;
            boolean viaProxy = routes.length > 1 ? preferProxy : routes[0];
            // Alternate after the first failure so a dead route doesn't eat every attempt.
            if (attempt > 0 && routes.length > 1) preferProxy = !preferProxy;
            try {
                return downloadOnce(url, part, headers, viaProxy, cancel, progress);
            } catch (IOException e) {
                last = e;
                DlHelper.noteError(e);
                sleep(600);
            }
        }
        throw last != null ? last : new IOException("download failed");
    }

    /** @return true when complete, false when cancelled. Throws on HTTP/IO errors. */
    static boolean downloadOnce(String url, File part, Map<String, String> extra, boolean viaProxy, Cancel cancel, Progress progress) throws IOException {
        long have = part.exists() ? part.length() : 0;
        Map<String, String> h = new LinkedHashMap<>();
        if (extra != null) h.putAll(extra);
        if (have > 0) h.put("Range", "bytes=" + have + "-");
        Resp r = request("GET", url, null, null, viaProxy, h, 7000, 30000, true);
        boolean append = false;
        try {
            if (r.code == 416 && have > 0) {
                r.close();
                if (progress != null) progress.onProgress(have, have);
                return true;
            }
            if (r.code == 403 || r.code == 404 || r.code == 410) throw new HttpException(r.code, url);
            if (r.code != 200 && r.code != 206) throw new HttpException(r.code, url);
            if (r.code == 206) {
                append = true;
                long total = -1;
                String cr = r.header("content-range");
                if (cr != null) {
                    int sl = cr.indexOf('/');
                    if (sl >= 0) {
                        try {
                            total = Long.parseLong(cr.substring(sl + 1).trim());
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                r.total = total;
            } else {
                have = 0;
            }
            long total = r.total > 0 ? r.total : -1;
            if (progress != null) progress.onProgress(have, total);
            try (FileOutputStream fos = new FileOutputStream(part, append)) {
                byte[] buf = new byte[65536];
                long done = have;
                long lastP = 0;
                int n;
                while ((n = r.in.read(buf)) >= 0) {
                    if (cancel != null && cancel.isCancelled()) return false;
                    fos.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (progress != null && now - lastP >= 400) {
                        lastP = now;
                        progress.onProgress(done, total);
                    }
                }
                if (progress != null) progress.onProgress(done, total > 0 ? total : done);
                if (total > 0 && done < total) throw new EOFException("connection lost at " + done + "/" + total);
            }
            return true;
        } finally {
            r.close();
        }
    }

    static final class HttpException extends IOException {
        final int code;
        final String url;

        HttpException(int code, String url) {
            super("HTTP " + code);
            this.code = code;
            this.url = url;
        }
    }

    static void copy(File from, OutputStream to) throws IOException {
        try (FileInputStream fis = new FileInputStream(from)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) >= 0) to.write(buf, 0, n);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
