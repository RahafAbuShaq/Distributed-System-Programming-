package hw1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

// The Local Application in the cloud (the assignment's steps):
// upload input -> find an available manager or start one -> NEW_JOB -> wait for the answer
// -> download summary -> HTML -> terminate if asked -> delete own queue and S3 folder.
public class CloudClient {

    static final int MAX_ATTEMPTS = 3;                         // managers to try before giving up
    static final int POLL_SECONDS = 20;                        // SQS long polling
    static final long MAX_WAIT_MILLIS = 2 * 60 * 60 * 1000L;   // safety net per manager: 2 hours

    private final QueueService queues;
    private final StorageService storage;
    private final ManagerLocator locator;
    private final int pollSeconds;
    private final long maxWaitMillis;
    private final LongSupplier clock;

    public CloudClient(QueueService queues, StorageService storage, ManagerLocator locator) {
        this(queues, storage, locator, POLL_SECONDS, MAX_WAIT_MILLIS, System::currentTimeMillis);
    }

    // Tests: no waiting between polls and a short time limit.
    CloudClient(QueueService queues, StorageService storage, ManagerLocator locator,
            int pollSeconds, long maxWaitMillis, LongSupplier clock) {
        this.queues = queues;
        this.storage = storage;
        this.locator = locator;
        this.pollSeconds = pollSeconds;
        this.maxWaitMillis = maxWaitMillis;
        this.clock = clock;
    }

    private record ManagerChoice(String managerId, String requestsQueue) {}

    public void run(Path inputFile, Path outputHtml, int managerClientsN, int workerFilesN,
            boolean terminate) throws IOException {
        if (managerClientsN < 1 || workerFilesN < 1) {
            throw new IllegalArgumentException("manager-clients-n and worker-files-n must be at least 1");
        }
        String jobId = CloudNames.newJobId();
        String replyQueue = null;
        String lastRequestsQueue = null;
        try {
            storage.upload(inputFile, CloudNames.inputKey(jobId));
            replyQueue = queues.createQueue(CloudNames.clientQueueName(jobId),
                    CloudNames.CLIENT_VISIBILITY_SECONDS);

            Set<String> skip = new HashSet<>(); // managers that rejected us or disappeared
            Message.JobDone done = null;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS && done == null; attempt++) {
                ManagerChoice manager = pickOrStartManager(managerClientsN, skip);
                try {
                    queues.send(manager.requestsQueue(), Message.toJson(new Message.NewJob(
                            jobId, CloudNames.inputKey(jobId), replyQueue, workerFilesN)));
                } catch (RuntimeException queueGone) {
                    System.err.println("Manager " + manager.managerId() + " cannot get requests: "
                            + queueGone.getMessage());
                    skip.add(manager.managerId());
                    continue;
                }
                lastRequestsQueue = manager.requestsQueue();
                System.out.println("Job " + jobId + " sent to manager " + manager.managerId());

                done = waitForAnswer(jobId, replyQueue, manager.managerId());
                if (done == null) {
                    skip.add(manager.managerId());
                }
            }
            if (done == null) {
                throw new IOException("No manager finished job " + jobId
                        + " after " + MAX_ATTEMPTS + " attempts");
            }
            if (done.summaryKey() == null) {
                throw new IOException("The manager could not process job " + jobId);
            }
            writeHtml(done.summaryKey(), outputHtml);
        } finally {
            if (terminate && lastRequestsQueue != null) {
                sendTerminate(jobId, lastRequestsQueue);
            }
            cleanUp(jobId, replyQueue);
        }
    }

    // The assignment: use an available manager (fewer than manager-clients-n clients),
    // otherwise start a new one.
    private ManagerChoice pickOrStartManager(int managerClientsN, Set<String> skip) {
        List<ManagerLocator.ManagerInfo> candidates = locator.runningManagers().stream()
                .filter(m -> !skip.contains(m.managerId()))
                .toList();
        Optional<ManagerLocator.ManagerInfo> found =
                ManagerLocator.chooseAvailable(candidates, managerClientsN);
        if (found.isPresent()) {
            String queue = queues.findQueue(CloudNames.managerRequestsQueue(found.get().managerId()));
            if (queue != null) {
                return new ManagerChoice(found.get().managerId(), queue);
            }
            // its queue is gone (it is shutting down): start a new manager instead
        }
        String managerId = CloudNames.newManagerId();
        // Queue first: the request can wait in it while the new machine boots.
        String queue = queues.createQueue(CloudNames.managerRequestsQueue(managerId),
                CloudNames.REQUESTS_VISIBILITY_SECONDS);
        try {
            locator.launchManager(managerId);
        } catch (RuntimeException e) {
            // The machine could not start (e.g. the 19-instance limit): do not leave its queue behind.
            try {
                queues.deleteQueue(queue);
            } catch (RuntimeException ignored) {
                // best effort
            }
            throw e;
        }
        System.out.println("Started a new manager " + managerId);
        return new ManagerChoice(managerId, queue);
    }

    // JobDone -> returned. JobRejected or manager machine gone -> null (try another manager).
    private Message.JobDone waitForAnswer(String jobId, String replyQueue, String managerId)
            throws IOException {
        long deadline = clock.getAsLong() + maxWaitMillis;
        while (clock.getAsLong() < deadline) {
            List<QueueService.Received> got = queues.receive(replyQueue, 1, pollSeconds);
            if (got.isEmpty()) {
                if (!managerStillRunning(managerId)) {
                    System.err.println("Manager " + managerId + " is gone, sending the job again");
                    return null;
                }
                continue;
            }
            QueueService.Received msg = got.get(0);
            queues.delete(replyQueue, msg.receiptHandle());

            Message answer;
            try {
                answer = Message.fromJson(msg.body());
            } catch (IllegalArgumentException e) {
                continue; // broken message: ignore it
            }
            if (answer instanceof Message.JobDone done && done.jobId().equals(jobId)) {
                return done;
            }
            if (answer instanceof Message.JobRejected rejected && rejected.jobId().equals(jobId)) {
                System.out.println("Manager " + managerId + " is terminating, trying another one");
                return null;
            }
        }
        throw new IOException("Timed out waiting for job " + jobId);
    }

    private boolean managerStillRunning(String managerId) {
        try {
            return locator.runningManagers().stream()
                    .anyMatch(m -> m.managerId().equals(managerId));
        } catch (RuntimeException e) {
            return true; // cannot check right now: keep waiting
        }
    }

    private void writeHtml(String summaryKey, Path outputHtml) throws IOException {
        Path summary = Files.createTempFile("ocr-summary-", ".json");
        try {
            storage.download(summaryKey, summary);
            new HtmlGenerator().createHtml(summary, outputHtml);
        } finally {
            Files.deleteIfExists(summary);
        }
    }

    private void sendTerminate(String jobId, String requestsQueue) {
        try {
            queues.send(requestsQueue, Message.toJson(new Message.Terminate(jobId)));
            System.out.println("Terminate sent to the manager");
        } catch (RuntimeException e) {
            System.err.println("Could not send terminate (manager already gone?): " + e.getMessage());
        }
    }

    // Our own resources only: the reply queue and jobs/<jobId>/ in S3.
    private void cleanUp(String jobId, String replyQueue) {
        if (replyQueue != null) {
            try {
                queues.deleteQueue(replyQueue);
            } catch (RuntimeException e) {
                System.err.println("Could not delete reply queue: " + e.getMessage());
            }
        }
        try {
            storage.deletePrefix(CloudNames.jobPrefix(jobId));
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not delete S3 folder of " + jobId + ": " + e.getMessage());
        }
    }
}