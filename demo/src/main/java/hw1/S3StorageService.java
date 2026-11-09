package hw1;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

// StorageService on real Amazon S3. One private bucket; its name comes from
// configuration, never from the code. Nothing is made public.
public class S3StorageService implements StorageService {

    private final S3Client s3;
    private final String bucket;

    public S3StorageService(S3Client s3, String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("Bucket name is missing");
        }
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void upload(Path localFile, String key) throws IOException {
        try {
            s3.putObject(put(key), RequestBody.fromFile(localFile));
        } catch (SdkException e) {
            throw new IOException("S3 upload failed for " + key + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void uploadText(String key, String text) throws IOException {
        try {
            s3.putObject(put(key), RequestBody.fromString(text, StandardCharsets.UTF_8));
        } catch (SdkException e) {
            throw new IOException("S3 upload failed for " + key + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void download(String key, Path localFile) throws IOException {
        byte[] data = getBytes(key);
        Path parent = localFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(localFile, data);
    }

    @Override
    public String downloadText(String key) throws IOException {
        return new String(getBytes(key), StandardCharsets.UTF_8);
    }

    @Override
    public void deletePrefix(String prefix) throws IOException {
        // Safety: never delete the whole bucket by mistake.
        if (prefix == null || prefix.isBlank() || !prefix.endsWith("/")) {
            throw new IllegalArgumentException("Prefix must be a folder like jobs/<id>/");
        }
        try {
            String token = null;
            do {
                ListObjectsV2Response page = s3.listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(bucket)
                        .prefix(prefix)
                        .continuationToken(token)
                        .build());
                for (S3Object object : page.contents()) {
                    s3.deleteObject(DeleteObjectRequest.builder()
                            .bucket(bucket).key(object.key()).build());
                }
                token = Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
            } while (token != null);
        } catch (SdkException e) {
            throw new IOException("S3 delete failed for " + prefix + ": " + e.getMessage(), e);
        }
    }

    private PutObjectRequest put(String key) {
        return PutObjectRequest.builder().bucket(bucket).key(key).build();
    }

    private byte[] getBytes(String key) throws IOException {
        try {
            return s3.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucket).key(key).build()).asByteArray();
        } catch (NoSuchKeyException e) {
            throw new NoSuchFileException("No such key: " + key);
        } catch (SdkException e) {
            throw new IOException("S3 download failed for " + key + ": " + e.getMessage(), e);
        }
    }
}