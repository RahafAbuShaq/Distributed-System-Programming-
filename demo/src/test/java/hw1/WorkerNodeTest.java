package hw1;

import static org.junit.Assert.*;

import java.util.List;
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
        tasks = sqs.createQueue(CloudNames.WORKER_TASKS_QUEUE, 300);
        results = sqs.createQueue(CloudNames.WORKER_RESULTS_QUEUE, 30);
    }

    private void sendTask(String jobId, String taskId, String url) {
        sqs.send(tasks, Message.toJson(new Message.OcrTask(new WorkerTask(jobId, taskId, url))));
    }

    private WorkerResult takeResult() {
        List<QueueService.Received> got = sqs.receive(results, 1, 0);
        assertEquals("expected one result", 1, got.size());
        return ((Message.OcrResult) Message.fromJson(got.get(0).body())).result();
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
    public void brokenMessageIsDroppedWithoutResult() {
        sqs.send(tasks, "this is not json");

        new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0);

        assertEquals(0, sqs.messageCount(tasks));
        assertEquals(0, sqs.messageCount(results));
    }

    @Test
    public void taskOfCrashedWorkerIsDoneByAnotherWorker() {
        sendTask("job-1", "job-1-task-1", "http://x.example/a.png");
        Function<WorkerTask, WorkerResult> crash = task -> {
            throw new Error("instance died");
        };

        try {
            new WorkerNode(sqs, tasks, results, crash).handleOne(0);
            fail("worker should have crashed");
        } catch (Error expected) {
            // worker 1 is gone, the task was never deleted
        }
        assertEquals(1, sqs.messageCount(tasks));
        assertEquals(0, sqs.messageCount(results));

        now.addAndGet(301_000); // visibility timeout passed

        assertTrue(new WorkerNode(sqs, tasks, results, fakeOcr).handleOne(0));
        assertEquals("job-1-task-1", takeResult().taskId());
        assertEquals(0, sqs.messageCount(tasks));
    }
}