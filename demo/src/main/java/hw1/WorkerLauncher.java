package hw1;

// Starts and stops worker machines. Implemented later by a fake (tests)
// and by Ec2WorkerLauncher (real EC2, tagged Role=ocr-worker).
public interface WorkerLauncher {

    // How many workers are running or starting now.
    int runningWorkers();

    void startWorkers(int count);

    void terminateAllWorkers();

    // One manager + workers must stay within the AWS limit.
    int MAX_WORKERS = CloudNames.MAX_INSTANCES - 1;

    // The assignment rule: a job of jobUrls images needs m = ceil(jobUrls / n)
    // workers; if k are already running, start m - k more, never above the limit.
    static int workersToStart(int jobUrls, int workerFilesN, int running) {
        if (jobUrls < 0 || workerFilesN < 1 || running < 0) {
            throw new IllegalArgumentException("Invalid worker numbers");
        }
        int needed = Math.min(Math.ceilDiv(jobUrls, workerFilesN), MAX_WORKERS);
        return Math.max(0, needed - running);
    }
}