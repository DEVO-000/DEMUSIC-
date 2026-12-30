package app.demusic;

import java.io.File;
import java.io.FileOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** JVM-side tests for DmNet (no Android classes touched): direct, redirect, chunked, SOCKS5. */
public class DmNetTest {
    static int failures = 0;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failures++;
    }

    public static void main(String[] args) throws Exception {
        String httpBase = args[0];       // local plain HTTP test server
        int socksPort = Integer.parseInt(args[1]); // local SOCKS5 server (Bypass.getPort() must equal it)

        // 1. direct plain HTTP, fixed length
        DmNet.Resp r = DmNet.get(httpBase + "/fixed", false, null, 5000, 8000);
        check(r.code == 200 && r.total == 11, "direct fixed-length: code=" + r.code + " total=" + r.total);
        byte[] body = DmNet.readBody(r, 1 << 20);
        check(new String(body, "UTF-8").equals("hello world"), "direct body");

        // 2. chunked transfer
        r = DmNet.get(httpBase + "/chunked", false, null, 5000, 8000);
        body = DmNet.readBody(r, 1 << 20);
        check(new String(body, "UTF-8").equals("chunk-one|chunk-two|three"), "chunked body: " + new String(body, "UTF-8"));

        // 3. redirect followed
        r = DmNet.get(httpBase + "/redirect", false, null, 5000, 8000);
        body = DmNet.readBody(r, 1 << 20);
        check(r.code == 200 && r.url.endsWith("/fixed") && new String(body, "UTF-8").equals("hello world"), "redirect: final url=" + r.url);

        // 4. error code surfaced as IOException in readBody
        boolean threw = false;
        try {
            DmNet.readBody(DmNet.get(httpBase + "/notfound", false, null, 5000, 8000), 1 << 20);
        } catch (java.io.IOException e) {
            threw = e.getMessage().contains("404");
        }
        check(threw, "HTTP 404 reported");

        // 5. custom headers + POST
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Test", "1");
        r = DmNet.post(httpBase + "/echo", "{\"a\":1}".getBytes("UTF-8"), "application/json", false, h, 5000, 8000);
        body = DmNet.readBody(r, 1 << 20);
        String echo = new String(body, "UTF-8");
        check(echo.contains("POST /echo") && echo.toLowerCase().contains("x-test: 1") && echo.contains("{\"a\":1}"), "POST with headers echoed");

        // 6. through SOCKS5 (remote DNS): the proxy reports which form the client used
        check(Bypass.getPort() == socksPort, "Bypass.getPort() == test socks port (" + Bypass.getPort() + ")");
        r = DmNet.get(httpBase.replace("127.0.0.1", "localhost") + "/fixed", true, null, 5000, 8000);
        body = DmNet.readBody(r, 1 << 20);
        check(new String(body, "UTF-8").equals("hello world"), "SOCKS5 plain HTTP via proxy");

        // 7. resume: Range request honoured
        File part = new File(System.getProperty("java.io.tmpdir"), "dmnet-part.bin");
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        try (FileOutputStream fos = new FileOutputStream(part)) {
            fos.write("hello ".getBytes("UTF-8"));
        }
        final long[] got = new long[2];
        boolean complete = DmNet.downloadOnce(httpBase + "/fixed", part, null, false, () -> false, (done, total) -> {
            got[0] = done;
            got[1] = total;
        });
        byte[] all = java.nio.file.Files.readAllBytes(part.toPath());
        check(complete && new String(all, "UTF-8").equals("hello world"), "resume with Range: " + new String(all, "UTF-8"));

        // 8. real HTTPS direct (network permitting)
        try {
            byte[] img = DmNet.getBytes("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", null, 4 << 20);
            check(img.length > 1000 && img[0] == (byte) 0xFF && img[1] == (byte) 0xD8, "HTTPS direct image: " + img.length + " bytes");
        } catch (Throwable t) {
            System.out.println("SKIP HTTPS direct (no network?): " + t);
        }

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
