package hw1;

import java.util.List;
import java.util.function.Function;

// The worker life cycle from the assignment, on top of any QueueService:
// receive task -> OCR -> send result -> delete task. Repeat.
public class WorkerNode {

    static final int WAIT_SECONDS = 20;           // SQS long polling maximum
    static final int MAX_FAILURES_IN_A_ROW = 10;  // e.g. the queue was deleted -> stop
    static final int MAX_ATTEMPTS = 3;            // tries per image before reporting an error

    private final QueueService queues;
    private final String tasksQueue;
    private final String resultsQueue;
    private final Function<WorkerTask, WorkerResult> processor;

    long pauseMillis = 1000; // wait after a failure (grows each time); tests set 0

    // processor is the real OCR (worker::processImage), or a fake one in tests
    public WorkerNode(QueueService queues, String tasksQueue, String resultsQueue,
            Function<WorkerTask, WorkerResult> processor) {
        this.queues = queues;
        this.tasksQueue = tasksQueue;
        this.resultsQueue = resultsQueue;
        this.processor = processor;
    }

    // Runs until the manager terminates this machine. Survives short network/SQS problems;
    // gives up after many failures in a row (e.g. the queue was deleted).
    public void run() {
        int failuresInARow = 0;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                handleOne(WAIT_SECONDS);
                failuresInARow = 0;
            } catch (RuntimeException e) {
                failuresInARow++;
                System.err.println("Worker loop error " + failuresInARow + ": " + e.getMessage());
                if (failuresInARow >= MAX_FAILURES_IN_A_ROW) {
                    System.err.println("Too many errors in a row, worker stops");
                    return;
                }
                try {
                    Thread.sleep(pauseMillis * failuresInARow);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                }
            }
        }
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
        if (msg.receiveCount() > MAX_ATTEMPTS) {
            // Poison message: this image already stalled or killed workers MAX_ATTEMPTS times.
            // Report it as an error so the job can finish, instead of retrying forever.
            result = WorkerResult.failure(task.jobId(), task.taskId(), task.imageUrl(),
                    "Gave up after " + MAX_ATTEMPTS + " attempts (the image stalls or crashes workers)");
        } else {
            try {
                result = processor.apply(task);
            } catch (Exception | Error e) {
                // Recover: report the error to the manager and continue (PDF requirement).
                result = WorkerResult.failure(task.jobId(), task.taskId(), task.imageUrl(),
                        Worker.shortDescription(e));
            }
        }

        queues.send(resultsQueue, Message.toJson(new Message.OcrResult(result)));
        // Delete ONLY after the result was sent. If we crash before this line,
        // the task comes back after the visibility timeout and another worker does it.
        queues.delete(tasksQueue, msg.receiptHandle());
        return true;
    }
}