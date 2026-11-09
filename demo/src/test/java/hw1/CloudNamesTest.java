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
    
    // ---------- decision A: every manager has its own queues ----------

    @Test
    public void newManagerIdsAreUniqueAndValid() {
        String a = CloudNames.newManagerId();
        String b = CloudNames.newManagerId();

        assertNotEquals(a, b);
        assertEquals(a, CloudNames.checkManagerId(a));
    }

    @Test
    public void eachManagerHasThreeOwnQueues() {
        assertEquals("ocr-mgr-m1-requests", CloudNames.managerRequestsQueue("m1"));
        assertEquals("ocr-mgr-m1-tasks", CloudNames.managerTasksQueue("m1"));
        assertEquals("ocr-mgr-m1-results", CloudNames.managerResultsQueue("m1"));
    }

    @Test
    public void twoManagersNeverShareAQueue() {
        assertNotEquals(CloudNames.managerRequestsQueue("m1"), CloudNames.managerRequestsQueue("m2"));
        assertNotEquals(CloudNames.managerTasksQueue("m1"), CloudNames.managerTasksQueue("m2"));
        assertNotEquals(CloudNames.managerResultsQueue("m1"), CloudNames.managerResultsQueue("m2"));
    }

    @Test
    public void longestManagerIdStillFitsSqsLimit() {
        String longest = "x".repeat(60);
        assertTrue(CloudNames.managerRequestsQueue(longest).length() <= 80);
        assertTrue(CloudNames.managerResultsQueue(longest).length() <= 80);
    }

    @Test(expected = IllegalArgumentException.class)
    public void tooLongManagerIdIsRejected() {
        CloudNames.managerTasksQueue("x".repeat(61));
    }

    @Test(expected = IllegalArgumentException.class)
    public void managerIdWithSpaceIsRejected() {
        CloudNames.managerRequestsQueue("bad id");
    }
}