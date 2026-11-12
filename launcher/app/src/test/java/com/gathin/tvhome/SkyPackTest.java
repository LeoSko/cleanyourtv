package com.gathin.tvhome;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** SkyPack.sync against a local HTTP server (a bare socket: android.jar has no HttpServer) that plays the bridge's sky routes. */
public class SkyPackTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private ServerSocket server;
    private String base;
    private String index = "{\"packs\": {\"BrownSloth\": 2}}";
    private boolean routes = true;
    private final AtomicInteger downloads = new AtomicInteger();

    @Before
    public void start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    answer(socket);
                } catch (IOException e) {
                    return;   // the server closed after the test
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
        base = "http://127.0.0.1:" + server.getLocalPort();
    }

    private void answer(Socket socket) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        String path = in.readLine().split(" ")[1];
        for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
            // The headers do not matter here.
        }
        path = path.substring("/api/tv/device/sky/".length(), path.indexOf('?'));
        int code = routes ? 200 : 404;
        String body;
        if (!routes) {
            body = "{\"detail\": \"Not Found\"}";
        } else if (path.equals("index.json")) {
            body = index;
        } else if (path.endsWith("/scene.json")) {
            downloads.incrementAndGet();
            body = "{\"id\": \"BrownSloth\", \"rev\": 2, \"horizon\": 0.62}";
        } else {
            body = path;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 " + code + " X\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    @After
    public void stop() throws IOException {
        server.close();
    }

    @Test
    public void downloadsANewRevisionOnce() throws Exception {
        File root = folder.newFolder("sky");
        assertTrue(SkyPack.sync(root, "BrownSloth", base, "t"));
        SkyPack pack = SkyPack.load(root, "BrownSloth");
        assertNotNull(pack);
        assertEquals(0.62f, pack.horizon, 1e-6);
        assertEquals(2, pack.rev);
        assertTrue(pack.file("night").isFile());
        assertFalse(new File(root, "BrownSloth.part").exists());
        assertFalse(SkyPack.sync(root, "BrownSloth", base, "t"));
        assertEquals(1, downloads.get());
        index = "{\"packs\": {\"BrownSloth\": 3}}";
        assertTrue(SkyPack.sync(root, "BrownSloth", base, "t"));
        assertEquals(3, SkyPack.load(root, "BrownSloth").rev);
    }

    @Test
    public void unlistedPictureHasNoPackAndOldPacksGo() throws Exception {
        File root = folder.newFolder("sky");
        assertTrue(SkyPack.sync(root, "BrownSloth", base, "t"));
        index = "{\"packs\": {\"OtherOne\": 1}}";
        assertFalse(SkyPack.sync(root, "BrownSloth", base, "t"));
        assertNull(SkyPack.load(root, "BrownSloth"));
    }

    @Test
    public void missingRoutesLeaveNoPack() throws Exception {
        routes = false;
        File root = folder.newFolder("sky");
        assertFalse(SkyPack.sync(root, "BrownSloth", base, "t"));
        assertNull(SkyPack.load(root, "BrownSloth"));
    }
}
