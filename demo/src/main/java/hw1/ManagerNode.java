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
// Decision A: each manager has its own 3 queues and its own workers, and publishes its load.
public class ManagerNode {

    static final int WAIT_SECONDS = 20;                  // SQS long polling maximum
    static final long CHECK_EVERY_MILLIS = 30_000;       // how often the workers are checked
    static final long IDLE_WORKERS_MILLIS = 5 * 60_000;  // no client this long -> stop own workers

    private final QueueService queues;
    private final StorageService storage;
    private final WorkerLauncher launcher;
    private final LoadReporter load;
    private final String requestsQueue;
    private final String tasksQueue;
    private final String resultsQueue;
    private final Executor jobStarter;

    private final Manager tracker = new Manager();                             // tested job tracking
    private final Map<String, String> replyQueues = new ConcurrentHashMap<>();    // jobId -> client queue
    private final Map<String, Integer> filesPerWorker = new ConcurrentHashMap<>(); // jobId -> worker-files-n
    private final AtomicInteger startsInProgress = new AtomicInteger();
    private volatile boolean terminating = false;

    // Used only by maintainWorkers (one thread).
    private long lastCheck = -1;
    private long idleSince = -1;

    public ManagerNode(QueueService queues, StorageService storage, WorkerLauncher launcher,
            LoadReporter load, String requestsQueue, String tasksQueue, String resultsQueue) {
        this(queues, storage, launcher, load, requestsQueue, tasksQueue, resultsQueue,
                Executors.newFixedThreadPool(4));
    }

    // Tests pass Runnable::run, so a new job starts at once in the same thread.
    ManagerNode(QueueService queues, StorageService storage, WorkerLauncher launcher,
            LoadReporter load, String requestsQueue, String tasksQueue, String resultsQueue,
            Executor jobStarter) {
        this.queues = queues;
        this.storage = storage;
        this.launcher = launcher;
        this.load = load;
        this.requestsQueue = requestsQueue;
        this.tasksQueue = tasksQueue;
        this.resultsQueue = resultsQueue;
        this.jobStarter = jobStarter;
    }

    // Runs until terminate was received and every job was answered.
    public void run() throws InterruptedException {
        reportLoad(); // 0 clients: a new manager is available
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
                maintainWorkers(System.currentTimeMillis());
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
            return false; // after terminate: not accepted; answered with JobRejected in shutdown()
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
            filesPerWorker.put(jobId, job.workerFilesN());
            reportLoad(); // one more client

            for (WorkerTask task : tasks) {
                queues.send(tasksQueue, Message.toJson(new Message.OcrTask(task)));
            }
            try {
                startWorkersFor(urls.size(), job.workerFilesN());
            } catch (RuntimeException e) {
                // "if possible": the job still runs, maintainWorkers() tries again later.
                System.err.println("Could not start workers now: " + e.getMessage());
            }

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
                filesPerWorker.remove(jobId);
                reportLoad(); // that client is no longer served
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

    // ---------- keeping the right number of workers ----------

    // Called regularly from the results loop, at most every CHECK_EVERY_MILLIS.
    // Both jobs belong to the manager (the PDF: turning workers off is the manager's job):
    // 1) open tasks and too few workers (one crashed, or there was no room) -> start more, if possible;
    // 2) no client for IDLE_WORKERS_MILLIS -> stop own workers: no idle cost, room under the 19 limit.
    void maintainWorkers(long nowMillis) {
        if (lastCheck >= 0 && nowMillis - lastCheck < CHECK_EVERY_MILLIS) {
            return;
        }
        lastCheck = nowMillis;
        try {
            if (tracker.activeJobCount() > 0 || startsInProgress.get() > 0) {
                idleSince = -1;
                synchronized (launcher) {
                    int toStart = workersNeededNow() - launcher.runningWorkers();
                    if (toStart > 0) {
                        launcher.startWorkers(toStart);
                    }
                }
            } else if (idleSince < 0) {
                idleSince = nowMillis;
            } else if (nowMillis - idleSince >= IDLE_WORKERS_MILLIS && launcher.runningWorkers() > 0) {
                System.out.println("No clients for a while: stopping my workers");
                launcher.terminateAllWorkers();
            }
        } catch (RuntimeException e) {
            System.err.println("Worker check failed, will try again: " + e.getMessage());
        }
    }

    // The m-k rule on what is left: each job needs ceil(open tasks / its n); take the largest.
    int workersNeededNow() {
        int needed = 0;
        for (String jobId : tracker.activeJobIds()) {
            int filesN = filesPerWorker.getOrDefault(jobId, Integer.MAX_VALUE);
            needed = Math.max(needed, Math.ceilDiv(tracker.pendingTasks(jobId), filesN));
        }
        return Math.min(needed, WorkerLauncher.MAX_WORKERS);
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
            filesPerWorker.remove(jobId);
            reportLoad(); // one client less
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

    // ---------- load (for manager-clients-n) ----------

    // synchronized + reading the count inside: the last report is always the current number.
    private synchronized void reportLoad() {
        try {
            load.reportActiveClients(tracker.activeJobCount());
        } catch (RuntimeException e) {
            // Publishing the load must never break a job.
            System.err.println("Could not publish load: " + e.getMessage());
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
        rejectWaitingRequests();      // decision A: no other manager reads our requests queue
        launcher.terminateAllWorkers();
        deleteOwnQueues();            // clean up: this manager's 3 queues
        if (jobStarter instanceof ExecutorService pool) {
            pool.shutdown();
        }
    }

    // Requests that arrived after terminate: tell each client to go to another manager.
    private void rejectWaitingRequests() {
        while (true) {
            List<QueueService.Received> got = queues.receive(requestsQueue, 10, 0);
            if (got.isEmpty()) {
                return;
            }
            for (QueueService.Received msg : got) {
                try {
                    if (Message.fromJson(msg.body()) instanceof Message.NewJob job) {
                        queues.send(job.replyQueueUrl(),
                                Message.toJson(new Message.JobRejected(job.jobId())));
                    }
                } catch (RuntimeException e) {
                    System.err.println("Could not reject a waiting request: " + e.getMessage());
                }
                queues.delete(requestsQueue, msg.receiptHandle());
            }
        }
    }

    private void deleteOwnQueues() {
        for (String queue : List.of(requestsQueue, tasksQueue, resultsQueue)) {
            try {
                queues.deleteQueue(queue);
            } catch (RuntimeException e) {
                System.err.println("Could not delete queue " + queue + ": " + e.getMessage());
            }
        }
    }

    public int activeJobs() {
        return tracker.activeJobCount();
    }
}