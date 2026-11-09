package hw1;

// Starts and stops the worker machines of ONE manager (decision A).
// Real version: Ec2WorkerLauncher (tags Role=ocr-worker + ManagerId). Tests: small fakes.
public interface WorkerLauncher {

    // How many of this manager's workers are running or starting now.
    int runningWorkers();

    void startWorkers(int count);

    // Stops only this manager's workers.
    void terminateAllWorkers();

    // One manager + its workers within the AWS limit. Ec2WorkerLauncher also checks
    // the whole account, so several managers together never pass 19 instances.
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