package hw1;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.Before;
import org.junit.Test;

public class WorkerNodeTest {

    private AtomicLong now;
    private InMemoryQueueService sqs;
    private String tasks;
    private String results;

    private final Function<WorkerTask, WorkerResult> fakeOcr = task ->
            WorkerResult.success(task.jobId(), task.taskId(), task.imageUrl(), "TEXT OF " + task.imageUrl());

    @Before
    public void setUp() {
        now = new AtomicLong(1_000_000);
        sqs = new InMemoryQueueService(now::get);
        tasks = sqs.createQueue(CloudNames.managerTasksQueue("m1"), 300);
        results = sqs.createQueue(CloudNames.managerResultsQueue("m1"), 30);
    }

    private void sendTask(String jobId, String taskId, String url) {
        sqs.send(tasks, Message.toJson(new Message.OcrTask(new WorkerTask(jobId, taskId, url))));
    }

    private WorkerResult takeResult() {
        List<QueueService.Received> got = sqs.receive(results, 1, 0);
        assertEquals("expected one result", 1, got.size());
        return ((Message.OcrResult) Message.fromJson(got.get(0).body())).result();
    }

    // A worker takes the task and its machine dies: it never deletes the task.
    private void workerTakesTaskAndDies() {
        assertEquals(1, sqs.receive(tasks, 1, 0).size());
        now.addAndGet(301_000); // visibility timeout passes, the task comes back
    }

    @Test
    public void processesTaskSendsResultAndDeletesTask() {
        sendTask("job-1", "job-1-task-1", "http://x.example/a.png");

        assertTrue(new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0));

        WorkerResult r = takeResult();
        assertEquals("job-1", r.jobId());
        assertEquals("job-1-task-1", r.taskId());
        assertEquals("TEXT OF http://x.example/a.png", r.text());
        assertEquals(0, sqs.messageCount(tasks));
    }

    @Test
    public void emptyQueueReturnsFalse() {
        assertFalse(new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0));
    }

    @Test
    public void ocrExceptionBecomesErrorResultAndWorkerContinues() {
        sendTask("job-1", "job-1-task-1", "http://x.example/bad.png");
        Function<WorkerTask, WorkerResult> failingOcr = task -> {
            throw new IllegalStateException("boom");
        };

        new WorkerNode(sqs, tasks, results, failingOcr).handleOne(0);

        WorkerResult r = takeResult();
        assertEquals("ERROR", r.status());
        assertTrue(r.error().contains("boom"));
        assertEquals(0, sqs.messageCount(tasks));
    }

    @Test
    public void errorLikeOutOfMemoryBecomesErrorResultToo() {
        sendTask("job-1", "job-1-task-1", "http://x.example/huge.png");
        Function<WorkerTask, WorkerResult> hugeImage = task -> {
            throw new OutOfMemoryError("Java heap space");
        };

        new WorkerNode(sqs, tasks, results, hugeImage).handleOne(0);

        WorkerResult r = takeResult();
        assertEquals("ERROR", r.status());
        assertTrue(r.error().contains("OutOfMemoryError"));
        assertEquals(0, sqs.messageCount(tasks));
    }

    @Test
    public void brokenMessageIsDroppedWithoutResult() {
        sqs.send(tasks, "this is not json");

        new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0);

        assertEquals(0, sqs.messageCount(tasks));
        assertEquals(0, sqs.messageCount(results));
    }

    @Test
    public void taskOfCrashedWorkerIsDoneByAnotherWorker() {
        sendTask("job-1", "job-1-task-1", "http://x.example/a.png");
        workerTakesTaskAndDies();
        assertEquals(0, sqs.messageCount(results));

        assertTrue(new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0)); // worker 2

        WorkerResult r = takeResult();
        assertEquals("job-1-task-1", r.taskId());
        assertEquals("SUCCESS", r.status());
        assertEquals(0, sqs.messageCount(tasks));
    }

    @Test
    public void poisonImageIsReportedAsErrorAfterThreeAttempts() {
        sendTask("job-1", "job-1-task-1", "http://x.example/kills-workers.png");
        for (int i = 0; i < WorkerNode.MAX_ATTEMPTS; i++) {
            workerTakesTaskAndDies();
        }
        AtomicBoolean ocrCalled = new AtomicBoolean(false);
        Function<WorkerTask, WorkerResult> ocr = task -> {
            ocrCalled.set(true);
            return fakeOcr.apply(task);
        };

        new WorkerNode(sqs, tasks, results, ocr).handleOne(0); // 4th delivery

        assertFalse("must not try a 4th time", ocrCalled.get());
        WorkerResult r = takeResult();
        assertEquals("ERROR", r.status());
        assertTrue(r.error().contains("Gave up"));
        assertEquals(0, sqs.messageCount(tasks)); // the job can finish
    }

    @Test(timeout = 5000)
    public void runStopsInsteadOfLoopingForeverWhenItsQueueIsGone() {
        WorkerNode node = new WorkerNode(sqs, "queue-that-was-deleted", results, fakeOcr);
        node.pauseMillis = 0;

        node.run(); // must return (after MAX_FAILURES_IN_A_ROW errors), not hang
    }
}