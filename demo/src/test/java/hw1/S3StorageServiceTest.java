package hw1;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

public class S3StorageServiceTest {

    // Keeps objects in memory instead of calling AWS. Pages hold only 2 objects.
    static class FakeS3Client implements S3Client {
        final TreeMap<String, byte[]> objects = new TreeMap<>();
        String lastBucket;
        boolean failPut = false;

        @Override
        public String serviceName() {
            return "s3";
        }

        @Override
        public void close() {
        }

        @Override
        public PutObjectResponse putObject(PutObjectRequest r, RequestBody body) {
            lastBucket = r.bucket();
            if (failPut) {
                throw S3Exception.builder().message("Access Denied").build();
            }
            try {
                objects.put(r.key(), body.contentStreamProvider().newStream().readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return PutObjectResponse.builder().build();
        }

        @Override
        public ResponseBytes<GetObjectResponse> getObjectAsBytes(GetObjectRequest r) {
            byte[] data = objects.get(r.key());
            if (data == null) {
                throw NoSuchKeyException.builder().message("no such key").build();
            }
            return ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), data);
        }

        @Override
        public ListObjectsV2Response listObjectsV2(ListObjectsV2Request r) {
            // continuation token = last key of the previous page
            String after = r.continuationToken();
            List<String> keys = objects.keySet().stream()
                    .filter(k -> k.startsWith(r.prefix()))
                    .filter(k -> after == null || k.compareTo(after) > 0)
                    .toList();
            List<String> page = keys.subList(0, Math.min(2, keys.size()));
            boolean more = keys.size() > page.size();
            return ListObjectsV2Response.builder()
                    .contents(page.stream().map(k -> S3Object.builder().key(k).build()).toList())
                    .isTruncated(more)
                    .nextContinuationToken(more ? page.get(page.size() - 1) : null)
                    .build();
        }

        @Override
        public DeleteObjectResponse deleteObject(DeleteObjectRequest r) {
            objects.remove(r.key());
            return DeleteObjectResponse.builder().build();
        }
    }

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final FakeS3Client fake = new FakeS3Client();
    private final S3StorageService storage = new S3StorageService(fake, "my-test-bucket");

    @Test
    public void textRoundTripUsesConfiguredBucket() throws Exception {
        storage.uploadText("jobs/a/summary.json", "[\"שלום\"]");

        assertEquals("my-test-bucket", fake.lastBucket);
        assertEquals("[\"שלום\"]", storage.downloadText("jobs/a/summary.json"));
    }

    @Test
    public void fileRoundTrip() throws Exception {
        Path input = tmp.newFile("input.txt").toPath();
        Files.writeString(input, "http://x/1.png\n");

        storage.upload(input, "jobs/a/input.txt");
        Path out = tmp.getRoot().toPath().resolve("down").resolve("input.txt");
        storage.download("jobs/a/input.txt", out);

        assertEquals("http://x/1.png\n", Files.readString(out));
    }

    @Test(expected = NoSuchFileException.class)
    public void missingKeyBecomesNoSuchFile() throws Exception {
        storage.downloadText("jobs/nobody/summary.json");
    }

    @Test
    public void deletePrefixGoesThroughAllPagesAndKeepsOtherJobs() throws Exception {
        for (int i = 1; i <= 5; i++) {
            storage.uploadText("jobs/a/file" + i, "x");
        }
        storage.uploadText("jobs/b/input.txt", "keep me");

        storage.deletePrefix("jobs/a/");

        assertEquals(List.of("jobs/b/input.txt"), List.copyOf(fake.objects.keySet()));
    }

    @Test(expected = IllegalArgumentException.class)
    public void emptyPrefixIsRejected() throws Exception {
        storage.deletePrefix("");
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingBucketNameIsRejected() {
        new S3StorageService(fake, " ");
    }

    @Test(expected = IOException.class)
    public void awsErrorBecomesIOException() throws Exception {
        fake.failPut = true;
        storage.uploadText("jobs/a/input.txt", "x");
    }
}