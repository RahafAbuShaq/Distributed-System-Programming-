package hw1;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CloudClientTest {

    // Pretend EC2 for the client: a list of managers; "launching" just adds one.
    static class FakeLocator implements ManagerLocator {
        final List<ManagerInfo> managers = new CopyOnWriteArrayList<>();
        final List<String> launched = new CopyOnWriteArrayList<>();

        public List<ManagerInfo> runningManagers() {
            return List.copyOf(managers);
        }

               boolean failLaunch = false; // pretend the 19-instance limit is reached

        public String launchManager(String managerId) {
            if (failLaunch) {
                throw new IllegalStateException("Instance limit (19) reached, cannot start a manager");
            }
            launched.add(managerId);
            managers.add(new ManagerInfo("i-" + managerId, managerId, 0));
            return "i-" + managerId;
        }
    }

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private InMemoryQueueService sqs;
    private InMemoryStorageService storage;
    private FakeLocator locator;
    private CloudClient client;
    private String m1Requests;
    private Path input;
    private Path html;
    private final List<Message.NewJob> seenJobs = new CopyOnWriteArrayList<>();

    @Before
    public void setUp() throws Exception {
        sqs = new InMemoryQueueService();
        storage = new InMemoryStorageService();
        locator = new FakeLocator();
        // pollSeconds 0 and a 5 second limit: tests never wait long
        client = new CloudClient(sqs, storage, locator, 0, 5000, System::currentTimeMillis);
        m1Requests = sqs.createQueue(CloudNames.managerRequestsQueue("m1"), 60);
        input = folder.newFile("input.txt").toPath();
        Files.writeString(input, "http://x/1.png\n");
        html = folder.getRoot().toPath().resolve("output.html");
    }

    // Plays a manager: answers the first NEW_JOB that arrives on its requests queue.
    private void respond(Supplier<String> requestsQueue, Function<Message.NewJob, Message> answer) {
        Thread t = new Thread(() -> {
            long end = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < end) {
                String q = requestsQueue.get();
                if (q != null) {
                    for (QueueService.Received r : sqs.receive(q, 1, 0)) {
                        sqs.delete(q, r.receiptHandle());
                        if (Message.fromJson(r.body()) instanceof Message.NewJob job) {
                            seenJobs.add(job);
                            sqs.send(job.replyQueueUrl(), Message.toJson(answer.apply(job)));
                            return;
                        }
                    }
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    // A finished job: the summary is in "S3" and the client is told where.
    private Message done(Message.NewJob job) {
        String key = CloudNames.summaryKey(job.jobId());
        try {
            storage.uploadText(key, Message.JSON.writeValueAsString(List.of(
                    WorkerResult.success(job.jobId(), job.jobId() + "-task-1",
                            "http://x/1.png", "HELLO OCR"))));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return new Message.JobDone(job.jobId(), key);
    }

    private Supplier<String> queueOf(String managerId) {
        return () -> sqs.findQueue(CloudNames.managerRequestsQueue(managerId));
    }

    private Supplier<String> queueOfLaunched() {
        return () -> locator.launched.isEmpty() ? null
                : sqs.findQueue(CloudNames.managerRequestsQueue(locator.launched.get(0)));
    }

    private void assertCleanedUp() {
        String jobId = seenJobs.get(seenJobs.size() - 1).jobId();
        assertNull(sqs.findQueue(CloudNames.clientQueueName(jobId)));   // own reply queue deleted
        assertFalse(storage.exists(CloudNames.inputKey(jobId)));         // S3 folder deleted
        assertFalse(storage.exists(CloudNames.summaryKey(jobId)));
    }

    @Test
    public void availableManagerIsUsedAndHtmlIsWritten() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 0));
        respond(queueOf("m1"), this::done);

        client.run(input, html, 2, 1, false);

        assertTrue(Files.readString(html).contains("HELLO OCR"));
        assertTrue(locator.launched.isEmpty());             // no new manager needed
        assertEquals(1, seenJobs.get(0).workerFilesN());
        assertEquals(0, sqs.messageCount(m1Requests));      // no terminate sent
        assertCleanedUp();
    }

    @Test
    public void fullManagerMeansANewManagerIsStarted() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 2));
        respond(queueOfLaunched(), this::done);

        client.run(input, html, 2, 1, false);   // m1 serves 2, limit 2 -> full

        assertEquals(1, locator.launched.size());
        assertTrue(Files.exists(html));
        assertCleanedUp();
    }

    @Test
    public void rejectedJobIsSentToAnotherManager() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 0));
        respond(queueOf("m1"), job -> new Message.JobRejected(job.jobId())); // m1 is terminating
        respond(queueOfLaunched(), this::done);

        client.run(input, html, 5, 1, false);

        assertEquals(1, locator.launched.size());
        assertTrue(Files.readString(html).contains("HELLO OCR"));
    }

    @Test
    public void jobOfAVanishedManagerIsSentAgain() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 0));
        // m1 never answers, and then its machine disappears (crash)
        Thread crash = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                return;
            }
            locator.managers.removeIf(m -> m.managerId().equals("m1"));
        });
        crash.setDaemon(true);
        crash.start();
        respond(queueOfLaunched(), this::done);

        client.run(input, html, 5, 1, false);

        assertEquals(1, locator.launched.size());
        assertTrue(Files.exists(html));
    }

    @Test
    public void terminateIsSentToTheManagerThatDidTheJob() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 0));
        respond(queueOf("m1"), this::done);

        client.run(input, html, 2, 1, true);

        List<QueueService.Received> got = sqs.receive(m1Requests, 1, 0);
        assertEquals(1, got.size());
        String jobId = seenJobs.get(0).jobId();
        assertEquals(new Message.Terminate(jobId), Message.fromJson(got.get(0).body()));
    }

    @Test
    public void failedJobThrowsAndStillCleansUp() throws Exception {
        locator.managers.add(new ManagerLocator.ManagerInfo("i-1", "m1", 0));
        respond(queueOf("m1"), job -> new Message.JobDone(job.jobId(), null));

        try {
            client.run(input, html, 2, 1, false);
            fail("expected IOException");
        } catch (IOException expected) {
            // the user is told that the job failed
        }
        assertFalse(Files.exists(html));
        assertCleanedUp();
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroWorkerFilesIsRejected() throws Exception {
        client.run(input, html, 2, 0, false);
    }
    
    @Test
    public void failedManagerLaunchLeavesNoQueueBehind() throws Exception {
        locator.failLaunch = true; // no manager is running and there is no room for a new one

        try {
            client.run(input, html, 2, 1, false);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            // the user gets a clear error
        }

        // Only the queue from setUp is left: no orphan manager queue and no reply queue.
        assertEquals(java.util.Set.of(m1Requests), sqs.queueNames());
    }
}