package hw1;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InMemoryStorageServiceTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final InMemoryStorageService s3 = new InMemoryStorageService();

    @Test
    public void uploadedFileComesBackTheSame() throws Exception {
        Path input = tmp.newFile("input.txt").toPath();
        Files.writeString(input, "http://a.example/1.png\nhttp://b.example/2.png\n");

        s3.upload(input, CloudNames.inputKey("job-1"));
        Path downloaded = tmp.getRoot().toPath().resolve("out").resolve("copy.txt");
        s3.download(CloudNames.inputKey("job-1"), downloaded);

        assertEquals(Files.readString(input), Files.readString(downloaded));
    }

    @Test
    public void textRoundTripKeepsUtf8() throws Exception {
        s3.uploadText("jobs/job-1/summary.json", "שלום OCR");
        assertEquals("שלום OCR", s3.downloadText("jobs/job-1/summary.json"));
    }

    @Test(expected = NoSuchFileException.class)
    public void missingKeyThrows() throws Exception {
        s3.downloadText("jobs/no-such-job/summary.json");
    }

    @Test
    public void deletePrefixRemovesOnlyThatJob() throws Exception {
        s3.uploadText(CloudNames.inputKey("job-1"), "a");
        s3.uploadText(CloudNames.summaryKey("job-1"), "b");
        s3.uploadText(CloudNames.inputKey("job-2"), "c");

        s3.deletePrefix("jobs/job-1/");

        assertFalse(s3.exists(CloudNames.inputKey("job-1")));
        assertFalse(s3.exists(CloudNames.summaryKey("job-1")));
        assertTrue(s3.exists(CloudNames.inputKey("job-2")));
    }
}