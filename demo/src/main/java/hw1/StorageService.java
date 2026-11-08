package hw1;

import java.io.IOException;
import java.nio.file.Path;

// What the system needs from file storage. Implemented later by
// InMemoryStorageService (tests, no AWS) and S3StorageService (real AWS).
// Keys look like "jobs/<jobId>/input.txt" (see CloudNames).
public interface StorageService {

    // Upload a local file. Overwrites an existing key.
    void upload(Path localFile, String key) throws IOException;

    // Upload text directly (used by the manager for summary.json).
    void uploadText(String key, String text) throws IOException;

    // Download to a local file. Throws IOException if the key does not exist.
    void download(String key, Path localFile) throws IOException;

    // Read a small text object directly (used by the manager for input.txt).
    String downloadText(String key) throws IOException;

    // Delete everything whose key starts with prefix, e.g. "jobs/<jobId>/".
    void deletePrefix(String prefix) throws IOException;
}