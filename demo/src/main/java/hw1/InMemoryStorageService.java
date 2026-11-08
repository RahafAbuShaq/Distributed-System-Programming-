package hw1;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// File storage in memory, for tests without AWS. key -> file content.
public class InMemoryStorageService implements StorageService {

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

    @Override
    public void upload(Path localFile, String key) throws IOException {
        objects.put(key, Files.readAllBytes(localFile));
    }

    @Override
    public void uploadText(String key, String text) {
        objects.put(key, text.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void download(String key, Path localFile) throws IOException {
        byte[] data = get(key);
        Path parent = localFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(localFile, data);
    }

    @Override
    public String downloadText(String key) throws IOException {
        return new String(get(key), StandardCharsets.UTF_8);
    }

    @Override
    public void deletePrefix(String prefix) {
        objects.keySet().removeIf(k -> k.startsWith(prefix));
    }

    // For tests.
    boolean exists(String key) {
        return objects.containsKey(key);
    }

    private byte[] get(String key) throws IOException {
        byte[] data = objects.get(key);
        if (data == null) {
            throw new NoSuchFileException("No such key: " + key);
        }
        return data;
    }
}