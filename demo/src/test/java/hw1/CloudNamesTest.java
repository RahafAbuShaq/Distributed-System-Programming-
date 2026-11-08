package hw1;

import static org.junit.Assert.*;

import org.junit.Test;

public class CloudNamesTest {

    @Test
    public void newJobIdsAreUniqueAndValid() {
        String a = CloudNames.newJobId();
        String b = CloudNames.newJobId();

        assertNotEquals(a, b);
        assertEquals(a, CloudNames.checkJobId(a));
    }

    @Test
    public void clientQueueNameUsesPrefixAndFitsSqsLimit() {
        String id = CloudNames.newJobId();
        String name = CloudNames.clientQueueName(id);

        assertEquals("ocr-client-" + id, name);
        assertTrue(name.length() <= 80);
    }

    @Test
    public void s3KeysKeepEachJobInItsOwnFolder() {
        assertEquals("jobs/job-1/input.txt", CloudNames.inputKey("job-1"));
        assertEquals("jobs/job-1/summary.json", CloudNames.summaryKey("job-1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void jobIdWithSlashIsRejected() {
        CloudNames.inputKey("../other-job");
    }

    @Test(expected = IllegalArgumentException.class)
    public void emptyJobIdIsRejected() {
        CloudNames.clientQueueName("");
    }

    @Test(expected = IllegalArgumentException.class)
    public void nullJobIdIsRejected() {
        CloudNames.summaryKey(null);
    }
}