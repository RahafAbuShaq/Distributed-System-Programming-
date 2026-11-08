package hw1;

import java.util.List;
import java.util.function.Function;

// The worker life cycle from the assignment, on top of any QueueService:
// receive task -> OCR -> send result -> delete task. Repeat.
public class WorkerNode {

    static final int WAIT_SECONDS = 20; // SQS long polling maximum

    private final QueueService queues;
    private final String tasksQueue;
    private final String resultsQueue;
    private final Function<WorkerTask, WorkerResult> processor;
    private volatile boolean running = true;

    // processor is the real OCR (worker::processImage), or a fake one in tests
    public WorkerNode(QueueService queues, String tasksQueue, String resultsQueue,
            Function<WorkerTask, WorkerResult> processor) {
        this.queues = queues;
        this.tasksQueue = tasksQueue;
        this.resultsQueue = resultsQueue;
        this.processor = processor;
    }

    public void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            handleOne(WAIT_SECONDS);
        }
    }

    public void stop() {
        running = false;
    }

    // Handles at most one message. Returns false if the queue was empty.
    public boolean handleOne(int waitSeconds) {
        List<QueueService.Received> got = queues.receive(tasksQueue, 1, waitSeconds);
        if (got.isEmpty()) {
            return false;
        }
        QueueService.Received msg = got.get(0);

        Message parsed;
        try {
            parsed = Message.fromJson(msg.body());
        } catch (IllegalArgumentException e) {
            // A broken message would come back forever; drop it and continue.
            System.err.println("Dropping bad message: " + e.getMessage());
            queues.delete(tasksQueue, msg.receiptHandle());
            return true;
        }

        if (!(parsed instanceof Message.OcrTask ocrTask)) {
            System.err.println("Dropping unexpected message type: " + parsed);
            queues.delete(tasksQueue, msg.receiptHandle());
            return true;
        }

        WorkerTask task = ocrTask.task();
        WorkerResult result;
        try {
            result = processor.apply(task);
        } catch (Exception e) {
            // Recover: report the error to the manager and continue (PDF requirement).
            result = WorkerResult.failure(task.jobId(), task.taskId(), task.imageUrl(),
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        queues.send(resultsQueue, Message.toJson(new Message.OcrResult(result)));
        // Delete ONLY after the result was sent. If we crash before this line,
        // the task comes back after the visibility timeout and another worker does it.
        queues.delete(tasksQueue, msg.receiptHandle());
        return true;
    }
}