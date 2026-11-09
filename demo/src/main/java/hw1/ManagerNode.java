package hw1;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

// The manager from the assignment, on top of QueueService / StorageService / WorkerLauncher.
// Client requests and worker results are handled in parallel (two loops + a job pool).
public class ManagerNode {

    static final int WAIT_SECONDS = 20; // SQS long polling maximum

    private final QueueService queues;
    private final StorageService storage;
    private final WorkerLauncher launcher;
    private final String requestsQueue;
    private final String tasksQueue;
    private final String resultsQueue;
    private final Executor jobStarter;

    private final Manager tracker = new Manager();                         // tested job tracking
    private final Map<String, String> replyQueues = new ConcurrentHashMap<>(); // jobId -> client queue
    private final AtomicInteger startsInProgress = new AtomicInteger();
    private volatile boolean terminating = false;

    public ManagerNode(QueueService queues, StorageService storage, WorkerLauncher launcher,
            String requestsQueue, String tasksQueue, String resultsQueue) {
        this(queues, storage, launcher, requestsQueue, tasksQueue, resultsQueue,
                Executors.newFixedThreadPool(4));
    }

    // Tests pass Runnable::run, so a new job starts at once in the same thread.
    ManagerNode(QueueService queues, StorageService storage, WorkerLauncher launcher,
            String requestsQueue, String tasksQueue, String resultsQueue, Executor jobStarter) {
        this.queues = queues;
        this.storage = storage;
        this.launcher = launcher;
        this.requestsQueue = requestsQueue;
        this.tasksQueue = tasksQueue;
        this.resultsQueue = resultsQueue;
        this.jobStarter = jobStarter;
    }

    // Runs until terminate was received and every job was answered.
    public void run() throws InterruptedException {
        Thread requests = new Thread(() -> {
            while (!terminating) {
                try {
                    handleOneRequest(WAIT_SECONDS);
                } catch (RuntimeException e) {
                    System.err.println("Request loop error: " + e.getMessage());
                }
            }
        }, "manager-requests");
        requests.start();

        while (!readyToShutDown()) {
            try {
                handleResults(WAIT_SECONDS);
            } catch (RuntimeException e) {
                System.err.println("Result loop error: " + e.getMessage());
            }
        }
        requests.join();
        shutdown();
    }

    // ---------- client requests ----------

    public boolean handleOneRequest(int waitSeconds) {
        if (terminating) {
            return false; // after terminate: new requests stay in the queue, not accepted
        }
        List<QueueService.Received> got = queues.receive(requestsQueue, 1, waitSeconds);
        if (got.isEmpty()) {
            return false;
        }
        QueueService.Received msg = got.get(0);

        Message parsed;
        try {
            parsed = Message.fromJson(msg.body());
        } catch (IllegalArgumentException e) {
            System.err.println("Dropping bad request: " + e.getMessage());
            queues.delete(requestsQueue, msg.receiptHandle());
            return true;
        }

        if (parsed instanceof Message.Terminate) {
            terminating = true;
            queues.delete(requestsQueue, msg.receiptHandle());
        } else if (parsed instanceof Message.NewJob job) {
            startsInProgress.incrementAndGet();
            jobStarter.execute(() -> {
                try {
                    startJob(job, msg.receiptHandle());
                } finally {
                    startsInProgress.decrementAndGet();
                }
            });
        } else {
            System.err.println("Dropping unexpected request: " + parsed);
            queues.delete(requestsQueue, msg.receiptHandle());
        }
        return true;
    }

    private void startJob(Message.NewJob job, String receiptHandle) {
        String jobId = job.jobId();
        boolean registered = false;
        try {
            List<String> urls = storage.downloadText(job.inputKey()).lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .toList();

            List<WorkerTask> tasks;
            try {
                tasks = tracker.registerJob(jobId, urls);
                registered = true;
            } catch (IllegalArgumentException alreadyStarted) {
                // Same request delivered twice: the job is already running.
                queues.delete(requestsQueue, receiptHandle);
                return;
            }
            replyQueues.put(jobId, job.replyQueueUrl());

            for (WorkerTask task : tasks) {
                queues.send(tasksQueue, Message.toJson(new Message.OcrTask(task)));
            }
            startWorkersFor(urls.size(), job.workerFilesN());

            if (tasks.isEmpty()) {
                finishJob(jobId);
            }
            // Delete the request only after the job was fully started.
            queues.delete(requestsQueue, receiptHandle);

        } catch (Exception e) {
            System.err.println("Job " + jobId + " could not start: " + e.getMessage());
            if (registered) {
                tracker.removeJob(jobId);
                replyQueues.remove(jobId);
            }
            // summaryKey == null tells the client that its job failed.
            sendDone(job.replyQueueUrl(), new Message.JobDone(jobId, null));
            queues.delete(requestsQueue, receiptHandle);
        }
    }

    private void startWorkersFor(int jobUrls, int workerFilesN) {
        synchronized (launcher) { // two new jobs must not both count the same k
            int toStart = WorkerLauncher.workersToStart(
                    jobUrls, workerFilesN, launcher.runningWorkers());
            if (toStart > 0) {
                launcher.startWorkers(toStart);
            }
        }
    }

    // ---------- worker results ----------

    public boolean handleResults(int waitSeconds) {
        List<QueueService.Received> got = queues.receive(resultsQueue, 10, waitSeconds);
        for (QueueService.Received msg : got) {
            handleResult(msg.body());
            queues.delete(resultsQueue, msg.receiptHandle());
        }
        return !got.isEmpty();
    }

    private void handleResult(String body) {
        Message parsed;
        try {
            parsed = Message.fromJson(body);
        } catch (IllegalArgumentException e) {
            System.err.println("Dropping bad result: " + e.getMessage());
            return;
        }
        if (!(parsed instanceof Message.OcrResult ocr)) {
            System.err.println("Dropping unexpected result: " + parsed);
            return;
        }

        WorkerResult result = ocr.result();
        try {
            tracker.recordResult(result); // a duplicate of the same taskId is counted once
        } catch (IllegalArgumentException finishedOrUnknownJob) {
            return; // late duplicate after the job was already answered
        }
        if (tracker.isJobComplete(result.jobId())) {
            finishJob(result.jobId());
        }
    }

    private void finishJob(String jobId) {
        String summaryKey = CloudNames.summaryKey(jobId);
        String replyQueue = replyQueues.remove(jobId);
        try {
            String json = Message.JSON.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(tracker.getResults(jobId));
            storage.uploadText(summaryKey, json);
            sendDone(replyQueue, new Message.JobDone(jobId, summaryKey));
        } catch (Exception e) {
            System.err.println("Summary of " + jobId + " failed: " + e.getMessage());
            sendDone(replyQueue, new Message.JobDone(jobId, null));
        } finally {
            tracker.removeJob(jobId);
        }
    }

    private void sendDone(String replyQueue, Message.JobDone done) {
        if (replyQueue == null) {
            return;
        }
        try {
            queues.send(replyQueue, Message.toJson(done));
        } catch (RuntimeException e) {
            System.err.println("Client of " + done.jobId() + " is gone: " + e.getMessage());
        }
    }

    // ---------- terminate ----------

    public boolean isTerminating() {
        return terminating;
    }

    // True when terminate was received and every job got its answer.
    public boolean readyToShutDown() {
        return terminating && startsInProgress.get() == 0 && tracker.activeJobCount() == 0;
    }

    public void shutdown() {
        launcher.terminateAllWorkers();
        if (jobStarter instanceof ExecutorService pool) {
            pool.shutdown();
        }
    }

    public int activeJobs() {
        return tracker.activeJobCount();
    }
}