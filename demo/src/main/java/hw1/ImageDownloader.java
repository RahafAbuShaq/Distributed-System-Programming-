package hw1;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;

// Downloads one image with limits, so a bad URL can never stall or crash a worker:
// only http/https, connect/read timeouts, a total time limit and a maximum size.
public class ImageDownloader {

    static final int CONNECT_TIMEOUT_MILLIS = 10_000;
    static final int READ_TIMEOUT_MILLIS = 30_000;
    static final int MAX_BYTES = 20 * 1024 * 1024;   // 20 MB
    static final long TOTAL_TIMEOUT_MILLIS = 120_000; // 2 minutes, well below the 5 minute visibility

    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private final int maxBytes;
    private final long totalTimeoutMillis;

    public ImageDownloader() {
        this(CONNECT_TIMEOUT_MILLIS, READ_TIMEOUT_MILLIS, MAX_BYTES, TOTAL_TIMEOUT_MILLIS);
    }

    // Tests use small limits.
    ImageDownloader(int connectTimeoutMillis, int readTimeoutMillis, int maxBytes, long totalTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
        this.maxBytes = maxBytes;
        this.totalTimeoutMillis = totalTimeoutMillis;
    }

    public byte[] download(String imageUrl) throws IOException {
        long deadline = System.currentTimeMillis() + totalTimeoutMillis;
        URI uri;
        try {
            uri = URI.create(imageUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("Not a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            // Security: never read local files (file://) or other protocols on the worker.
            throw new IOException("Only http/https image URLs are allowed");
        }

        URLConnection connection = uri.toURL().openConnection();
        connection.setConnectTimeout(connectTimeoutMillis);
        connection.setReadTimeout(readTimeoutMillis);
        if (connection instanceof HttpURLConnection http) {
            int status = http.getResponseCode();
            if (status >= 400) {
                throw new IOException("HTTP " + status);
            }
        }
        long declared = connection.getContentLengthLong();
        if (declared > maxBytes) {
            throw new IOException("Image too large: " + declared + " bytes");
        }

        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Image too large (over " + maxBytes + " bytes)");
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new IOException("Download took too long");
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }
}