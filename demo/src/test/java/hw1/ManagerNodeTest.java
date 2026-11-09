package hw1;

import static org.junit.Assert.*;

import com.fasterxml.jackson.core.type.TypeReference;
import java.util.List;
import java.util.function.Function;
import org.junit.Before;
import org.junit.Test;

public class ManagerNodeTest {

    // Counts workers instead of starting EC2 machines.
    static class FakeLauncher implements WorkerLauncher {
        int running = 0;
        boolean terminated = false;

        public int runningWorkers() { return running; }
        public void startWorkers(int count) { running += count; }
        public void terminateAllWorkers() { running = 0; terminated = true; }
    }

    private final Function<WorkerTask, WorkerResult> fakeOcr = task ->
            WorkerResult.success(task.jobId(), task.taskId(), task.imageUrl(), "TEXT OF " + task.imageUrl());

    private InMemoryQueueService sqs;
    private InMemoryStorageService storage;
    private FakeLauncher launcher;
    private String requests, tasks, results;
    private ManagerNode manager;

    @Before
    public void setUp() {
        sqs = new InMemoryQueueService();
        storage = new InMemoryStorageService();
        launcher = new FakeLauncher();
        requests = sqs.createQueue(CloudNames.MANAGER_REQUESTS_QUEUE, 60);
        tasks = sqs.createQueue(CloudNames.WORKER_TASKS_QUEUE, 300);
        results = sqs.createQueue(CloudNames.WORKER_RESULTS_QUEUE, 60);
        manager = new ManagerNode(sqs, storage, launcher, requests, tasks, results, Runnable::run);
    }

    // What the local application will do: upload input, create reply queue, send NEW_JOB.
    private String submit(String jobId, String inputText, int workerFilesN) throws Exception {
        storage.uploadText(CloudNames.inputKey(jobId), inputText);
        String reply = sqs.createQueue(CloudNames.clientQueueName(jobId), 30);
        sqs.send(requests, Message.toJson(
                new Message.NewJob(jobId, CloudNames.inputKey(jobId), reply, workerFilesN)));
        return reply;
    }

    private void runWorkersUntilQueueEmpty() {
        WorkerNode worker = new WorkerNode(sqs, tasks, results, fakeOcr);
        while (worker.handleOne(0)) {
            // keep working
        }
    }

       private Message.JobDone takeDone(String replyQueue) {
        List<QueueService.Received> got = sqs.receive(replyQueue, 1, 0);
        assertEquals("expected one done message", 1, got.size());
        sqs.delete(replyQueue, got.get(0).receiptHandle()); // like the real client
        return (Message.JobDone) Message.fromJson(got.get(0).body());
    }

    private List<WorkerResult> readSummary(String key) throws Exception {
        return Message.JSON.readValue(storage.downloadText(key),
                new TypeReference<List<WorkerResult>>() {});
    }

    @Test
    public void oneClientGetsSummaryWithAllImages() throws Exception {
        String reply = submit("job-a", "http://x/1.png\n\nhttp://x/2.png\nhttp://x/3.png\n", 2);

        assertTrue(manager.handleOneRequest(0));
        assertEquals(3, sqs.messageCount(tasks));          // one task per URL
        assertEquals(2, launcher.running);                 // ceil(3 / 2) = 2 workers
        assertEquals(0, sqs.messageCount(requests));       // request deleted after start

        runWorkersUntilQueueEmpty();
        manager.handleResults(0);

        Message.JobDone done = takeDone(reply);
        assertEquals("job-a", done.jobId());
        List<WorkerResult> summary = readSummary(done.summaryKey());
        assertEquals(3, summary.size());
        assertEquals("http://x/1.png", summary.get(0).imageUrl()); // input order kept
        assertEquals(0, manager.activeJobs());
    }

    @Test
    public void twoClientsAtOnceEachGetOnlyTheirOwnResults() throws Exception {
        String replyA = submit("job-a", "http://a/1.png\nhttp://a/2.png\n", 1);
        String replyB = submit("job-b", "http://b/1.png\n", 1);

        manager.handleOneRequest(0);
        manager.handleOneRequest(0);
        assertEquals(2, manager.activeJobs());
        assertEquals(2, launcher.running);    // job-b needs 1, 2 already run -> start 0

        runWorkersUntilQueueEmpty();
        manager.handleResults(0);

        for (WorkerResult r : readSummary(takeDone(replyA).summaryKey())) {
            assertEquals("job-a", r.jobId());
        }
        List<WorkerResult> b = readSummary(takeDone(replyB).summaryKey());
        assertEquals(1, b.size());
        assertEquals("job-b", b.get(0).jobId());
    }

    @Test
    public void missingInputFileAnswersClientWithFailure() {
        String reply = sqs.createQueue(CloudNames.clientQueueName("job-x"), 30);
        sqs.send(requests, Message.toJson(
                new Message.NewJob("job-x", CloudNames.inputKey("job-x"), reply, 2)));

        manager.handleOneRequest(0);

        assertNull(takeDone(reply).summaryKey());  // client is told, does not wait forever
        assertEquals(0, manager.activeJobs());
        assertEquals(0, sqs.messageCount(requests));
    }

    @Test
    public void sameRequestDeliveredTwiceStartsJobOnce() throws Exception {
        submit("job-a", "http://x/1.png\nhttp://x/2.png\n", 5);
        sqs.send(requests, Message.toJson(
                new Message.NewJob("job-a", CloudNames.inputKey("job-a"),
                        CloudNames.clientQueueName("job-a"), 5)));

        manager.handleOneRequest(0);
        manager.handleOneRequest(0);

        assertEquals(2, sqs.messageCount(tasks)); // not 4
    }

    @Test
    public void terminateFinishesRunningJobThenStopsWorkers() throws Exception {
        String reply = submit("job-a", "http://x/1.png\n", 1);
        manager.handleOneRequest(0);

        sqs.send(requests, Message.toJson(new Message.Terminate("job-a")));
        manager.handleOneRequest(0);
        assertTrue(manager.isTerminating());
        assertFalse("job still running", manager.readyToShutDown());

        submit("job-late", "http://x/9.png\n", 1);
        assertFalse(manager.handleOneRequest(0));          // not accepted
        assertEquals(1, sqs.messageCount(requests));       // stays for the next manager

        runWorkersUntilQueueEmpty();
        manager.handleResults(0);
        assertNotNull(takeDone(reply).summaryKey());       // running job still answered

        assertTrue(manager.readyToShutDown());
        manager.shutdown();
        assertTrue(launcher.terminated);
    }

    @Test
    public void lateDuplicateResultAfterJobFinishedIsIgnored() throws Exception {
        String reply = submit("job-a", "http://x/1.png\n", 1);
        manager.handleOneRequest(0);
        runWorkersUntilQueueEmpty();
        manager.handleResults(0);
        takeDone(reply);

        sqs.send(results, Message.toJson(new Message.OcrResult(
                WorkerResult.success("job-a", "job-a-task-1", "http://x/1.png", "again"))));
        manager.handleResults(0);

        assertEquals(0, sqs.messageCount(reply));     // no second done message
        assertEquals(0, sqs.messageCount(results));   // and the duplicate was removed
    }
}