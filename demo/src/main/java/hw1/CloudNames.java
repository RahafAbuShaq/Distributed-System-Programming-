package hw1;

import java.util.UUID;
import java.util.regex.Pattern;

// Names shared by the local app, the manager and the workers. No secrets here.
public final class CloudNames {

    private CloudNames() {
    }

    // One private reply queue per client job
    public static final String CLIENT_QUEUE_PREFIX = "ocr-client-";

    // Decision A: every manager is independent - its own 3 queues and its own workers.
    public static final String MANAGER_QUEUE_PREFIX = "ocr-mgr-";

    // EC2 tags, used to find managers, their load, and each manager's workers
    public static final String ROLE_TAG = "Role";
    public static final String MANAGER_ROLE = "ocr-manager";
    public static final String WORKER_ROLE = "ocr-worker";
    public static final String MANAGER_ID_TAG = "ManagerId";        // on a manager AND on its workers
    public static final String ACTIVE_CLIENTS_TAG = "ActiveClients"; // on a manager: clients served now

    // AWS Academy blocks accounts that run more than this
    public static final int MAX_INSTANCES = 19;

    // SQS visibility timeouts (seconds), the same for whoever creates the queue first.
    // Tasks: one OCR must finish in this time, otherwise the task comes back for another worker.
    public static final int REQUESTS_VISIBILITY_SECONDS = 60;
    public static final int TASKS_VISIBILITY_SECONDS = 300;
    public static final int RESULTS_VISIBILITY_SECONDS = 60;
    public static final int CLIENT_VISIBILITY_SECONDS = 30;

    // SQS queue names allow only letters, digits, '-' and '_' (max 80 chars)
    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    // 60 so that "ocr-mgr-" + id + "-requests" stays within 80 chars
    private static final Pattern MANAGER_ID = Pattern.compile("[A-Za-z0-9_-]{1,60}");

    public static String newJobId() {
        return UUID.randomUUID().toString();
    }

    public static String newManagerId() {
        return UUID.randomUUID().toString();
    }

    public static String clientQueueName(String jobId) {
        return CLIENT_QUEUE_PREFIX + checkJobId(jobId);
    }

    public static String managerRequestsQueue(String managerId) {
        return MANAGER_QUEUE_PREFIX + checkManagerId(managerId) + "-requests";
    }

    public static String managerTasksQueue(String managerId) {
        return MANAGER_QUEUE_PREFIX + checkManagerId(managerId) + "-tasks";
    }

    public static String managerResultsQueue(String managerId) {
        return MANAGER_QUEUE_PREFIX + checkManagerId(managerId) + "-results";
    }

    // S3 layout: everything of one job under jobs/<jobId>/ so it is easy to delete
    public static String inputKey(String jobId) {
        return "jobs/" + checkJobId(jobId) + "/input.txt";
    }

    public static String summaryKey(String jobId) {
        return "jobs/" + checkJobId(jobId) + "/summary.json";
    }

    // The whole S3 folder of one job, for cleaning up.
    public static String jobPrefix(String jobId) {
        return "jobs/" + checkJobId(jobId) + "/";
    }

    static String checkJobId(String jobId) {
        if (jobId == null || !JOB_ID.matcher(jobId).matches()) {
            throw new IllegalArgumentException("Invalid jobId: " + jobId);
        }
        return jobId;
    }

    static String checkManagerId(String managerId) {
        if (managerId == null || !MANAGER_ID.matcher(managerId).matches()) {
            throw new IllegalArgumentException("Invalid managerId: " + managerId);
        }
        return managerId;
    }
}