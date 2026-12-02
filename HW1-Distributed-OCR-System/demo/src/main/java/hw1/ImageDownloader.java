package hw1;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;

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
        return downloadResponse(imageUrl).bytes();
    }

    record DownloadResponse(byte[] bytes, String responseDetails) {}

    DownloadResponse downloadResponse(String imageUrl) throws IOException {
        long deadline = System.currentTimeMillis() + totalTimeoutMillis;
        URI uri;
        try {
            uri = URI.create(imageUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("Not a valid URL");
        }
        for (int redirects = 0; ; redirects++) {
            checkScheme(uri);
            if (System.currentTimeMillis() > deadline) {
                throw new IOException("Download took too long");
            }
            HttpURLConnection http = (HttpURLConnection) uri.toURL().openConnection();
            try {
                http.setConnectTimeout(connectTimeoutMillis);
                http.setReadTimeout(readTimeoutMillis);
                http.setInstanceFollowRedirects(false);
                http.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
                http.setRequestProperty("Accept", "image/*,*/*;q=0.8");
                int status = http.getResponseCode();
                String details = "HTTP " + status + ", Content-Type: "
                        + http.getHeaderField("Content-Type") + ", URL: " + http.getURL();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = http.getHeaderField("Location");
                    if (location == null || redirects >= 20) {
                        throw new IOException("Could not follow redirect (" + details + ")");
                    }
                    try {
                        uri = uri.resolve(location);
                    } catch (IllegalArgumentException e) {
                        throw new IOException("Invalid redirect location (" + details + ")", e);
                    }
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException(details);
                }
                return new DownloadResponse(readBody(http, deadline), details);
            } finally {
                http.disconnect();
            }
        }
    }

    private static void checkScheme(URI uri) throws IOException {
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            // Security: never read local files (file://) or other protocols on the worker.
            throw new IOException("Only http/https image URLs are allowed");
        }

    }

    private byte[] readBody(HttpURLConnection connection, long deadline) throws IOException {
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
