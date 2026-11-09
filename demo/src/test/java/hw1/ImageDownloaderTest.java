package hw1;

import static org.junit.Assert.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

// A tiny web server on this computer only (127.0.0.1) - no internet is used.
public class ImageDownloaderTest {

    private HttpServer server;
    private String base;

    // Small limits so the tests are fast: connect 1s, read 300ms, max 1000 bytes, total 5s.
    private final ImageDownloader downloader = new ImageDownloader(1000, 300, 1000, 5000);

    @Before
    public void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", ex -> reply(ex, 200, new byte[] {1, 2, 3}));
        server.createContext("/missing", ex -> reply(ex, 404, new byte[0]));
        server.createContext("/big", ex -> reply(ex, 200, new byte[2000]));
        server.createContext("/slow", ex -> {
            try {
                Thread.sleep(2000); // the server "stalls"
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            reply(ex, 200, new byte[] {1});
        });
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    private static void reply(HttpExchange ex, int status, byte[] body) throws IOException {
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Test
    public void downloadsTheImageBytes() throws Exception {
        assertArrayEquals(new byte[] {1, 2, 3}, downloader.download(base + "/ok"));
    }

    @Test
    public void httpErrorIsReported() {
        try {
            downloader.download(base + "/missing");
            fail("expected IOException");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("404"));
        }
    }

    @Test(expected = IOException.class, timeout = 5000)
    public void stalledServerTimesOutInsteadOfHangingTheWorker() throws Exception {
        downloader.download(base + "/slow");
    }

    @Test(expected = IOException.class)
    public void tooLargeImageIsRefused() throws Exception {
        downloader.download(base + "/big");
    }

    @Test(expected = IOException.class)
    public void localFileUrlIsRefused() throws Exception {
        downloader.download("file:///C:/Windows/win.ini");
    }

    @Test(expected = IOException.class)
    public void notAUrlIsRefused() throws Exception {
        downloader.download("not a url");
    }
}