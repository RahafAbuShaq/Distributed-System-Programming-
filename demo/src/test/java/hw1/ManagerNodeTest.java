package hw1;

import static org.junit.Assert.*;

import com.fasterxml.jackson.core.type.TypeReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.Before;
import org.junit.Test;

public class ManagerNodeTest {

       static class FakeLauncher implements WorkerLauncher {
        int running = 0;
        boolean terminated = false;
        boolean failStart = false; // pretend EC2 has no capacity right now

        public int runningWorkers() { return running; }

        public void startWorkers(int count) {
            if (failStart) {
                throw new RuntimeException("InsufficientInstanceCapacity");
            }
            running += count;
        }

        public void terminateAllWorkers() { running = 0; terminated = true; }
    }
    // Records every load the manager publishes, instead of writing an EC2 tag.
    static class RecordingLoad implements LoadReporter {
        final List<Integer> reports = new ArrayList<>();
        boolean fail = false;

        public void reportActiveClients(int count) {
            if (fail) {
                throw new RuntimeException("EC2 is not answering");
            }
            reports.add(count);
        }

        int last() { return reports.get(reports.size() - 1); }
    }

    private final Function<WorkerTask, WorkerResult> fakeOcr = task ->
            WorkerResult.success(task.jobId(), task.taskId(), task.imageUrl(), "TEXT OF " + task.imageUrl());

    private InMemoryQueueService sqs;
    private InMemoryStorageService storage;
    private FakeLauncher launcher;
    private RecordingLoad load;
    private String requests, tasks, results;
    private ManagerNode manager;

    @Before
    public void setUp() {
        sqs = new InMemoryQueueService();
        storage = new InMemoryStorageService();
        launcher = new FakeLauncher();
        load = new RecordingLoad();
        requests = sqs.createQueue(CloudNames.managerRequestsQueue("m1"), 60);
        tasks = sqs.createQueue(CloudNames.managerTasksQueue("m1"), 300);
        results = sqs.createQueue(CloudNames.managerResultsQueue("m1"), 60);
        manager = new ManagerNode(sqs, storage, launcher, load,
                requests, tasks, results, Runnable::run);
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

        String lateReply = submit("job-late", "http://x/9.png\n", 1);
        assertFalse(manager.handleOneRequest(0));          // not accepted

        runWorkersUntilQueueEmpty();
        manager.handleResults(0);
        assertNotNull(takeDone(reply).summaryKey());       // running job still answered

        assertTrue(manager.readyToShutDown());
        manager.shutdown();
        assertTrue(launcher.terminated);

        // Decision A: no "next manager" reads this queue, so the late client is told to go elsewhere.
        List<QueueService.Received> got = sqs.receive(lateReply, 1, 0);
        assertEquals(1, got.size());
        assertEquals(new Message.JobRejected("job-late"), Message.fromJson(got.get(0).body()));

        // The manager removes its own 3 queues.
        assertNull(sqs.findQueue(requests));
        assertNull(sqs.findQueue(tasks));
        assertNull(sqs.findQueue(results));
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

    // ---------- load published for manager-clients-n ----------

    @Test
    public void loadGoesUpWithClientsAndBackToZeroWhenTheyFinish() throws Exception {
        submit("job-a", "http://a/1.png\n", 1);
        submit("job-b", "http://b/1.png\n", 1);

        manager.handleOneRequest(0);
        assertEquals(1, load.last());
        manager.handleOneRequest(0);
        assertEquals(2, load.last());

        runWorkersUntilQueueEmpty();
        manager.handleResults(0);

        assertEquals(0, load.last());
        assertEquals(List.of(1, 2, 1, 0), load.reports);
    }

    @Test
    public void jobThatFailsBeforeStartingIsNotCountedAsClient() {
        String reply = sqs.createQueue(CloudNames.clientQueueName("job-x"), 30);
        sqs.send(requests, Message.toJson(
                new Message.NewJob("job-x", CloudNames.inputKey("job-x"), reply, 2)));

        manager.handleOneRequest(0); // input file is missing

        assertTrue(load.reports.isEmpty()); // never published as a served client
    }

    @Test
    public void brokenLoadPublishingDoesNotBreakTheJob() throws Exception {
        load.fail = true;
        String reply = submit("job-a", "http://x/1.png\n", 1);

        manager.handleOneRequest(0);
        runWorkersUntilQueueEmpty();
        manager.handleResults(0);

        assertNotNull(takeDone(reply).summaryKey()); // client still gets its result
    }
    
    // ---------- keeping the right number of workers ----------

    @Test
    public void crashedWorkerIsReplacedWhileThereIsWork() throws Exception {
        submit("job-a", "http://x/1\nhttp://x/2\nhttp://x/3\nhttp://x/4\n", 2);
        manager.handleOneRequest(0);
        assertEquals(2, launcher.running);    // ceil(4 / 2)

        launcher.running = 1;                 // one worker machine died
        manager.maintainWorkers(0);

        assertEquals(2, launcher.running);    // replaced
    }

    @Test
    public void failedWorkerStartDoesNotFailTheJob() throws Exception {
        String reply = submit("job-a", "http://x/1.png\n", 1);
        launcher.failStart = true;

        manager.handleOneRequest(0);

        assertEquals(1, manager.activeJobs());          // job still running
        assertEquals(0, sqs.messageCount(reply));        // client NOT told "failed"
        assertEquals(1, sqs.messageCount(tasks));        // its task is waiting

        launcher.failStart = false;                     // capacity is back
        manager.maintainWorkers(0);
        assertEquals(1, launcher.running);              // started on the next check
    }

    @Test
    public void idleManagerStopsItsWorkersAfterAWhile() throws Exception {
        String reply = submit("job-a", "http://x/1.png\n", 1);
        manager.handleOneRequest(0);
        runWorkersUntilQueueEmpty();
        manager.handleResults(0);
        takeDone(reply);                                 // no client any more
        assertEquals(1, launcher.running);

        manager.maintainWorkers(0);                                       // idle starts
        manager.maintainWorkers(ManagerNode.IDLE_WORKERS_MILLIS - 60_000);
        assertFalse("not yet", launcher.terminated);

        manager.maintainWorkers(ManagerNode.IDLE_WORKERS_MILLIS + 1);
        assertTrue(launcher.terminated);
        assertEquals(0, launcher.running);
    }

    @Test
    public void workersAreNotStoppedWhileThereIsWork() throws Exception {
        submit("job-a", "http://x/1.png\n", 1);
        manager.handleOneRequest(0);

        manager.maintainWorkers(0);
        manager.maintainWorkers(ManagerNode.IDLE_WORKERS_MILLIS * 3);

        assertFalse(launcher.terminated);
        assertEquals(1, launcher.running);
    }
}