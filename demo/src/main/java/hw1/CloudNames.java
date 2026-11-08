package hw1;

import java.util.UUID;
import java.util.regex.Pattern;

// Names shared by the local app, the manager and the workers. No secrets here.
public final class CloudNames {

    private CloudNames() {
    }

    // SQS queues (decision: 3 shared queues + 1 private reply queue per client)
    public static final String MANAGER_REQUESTS_QUEUE = "ocr-manager-requests";
    public static final String WORKER_TASKS_QUEUE = "ocr-worker-tasks";
    public static final String WORKER_RESULTS_QUEUE = "ocr-worker-results";
    public static final String CLIENT_QUEUE_PREFIX = "ocr-client-";

    // EC2 tags, used to find the running manager and to count workers
    public static final String ROLE_TAG = "Role";
    public static final String MANAGER_ROLE = "ocr-manager";
    public static final String WORKER_ROLE = "ocr-worker";

    // AWS Academy blocks accounts that run more than this
    public static final int MAX_INSTANCES = 19;

    // SQS queue names allow only letters, digits, '-' and '_' (max 80 chars)
    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static String newJobId() {
        return UUID.randomUUID().toString();
    }

    public static String clientQueueName(String jobId) {
        return CLIENT_QUEUE_PREFIX + checkJobId(jobId);
    }

    // S3 layout: everything of one job under jobs/<jobId>/ so it is easy to delete
    public static String inputKey(String jobId) {
        return "jobs/" + checkJobId(jobId) + "/input.txt";
    }

    public static String summaryKey(String jobId) {
        return "jobs/" + checkJobId(jobId) + "/summary.json";
    }

    static String checkJobId(String jobId) {
        if (jobId == null || !JOB_ID.matcher(jobId).matches()) {
            throw new IllegalArgumentException("Invalid jobId: " + jobId);
        }
        return jobId;
    }
}