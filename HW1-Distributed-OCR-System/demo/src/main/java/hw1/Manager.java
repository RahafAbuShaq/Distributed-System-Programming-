package hw1;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

// Job tracking inside the manager: the tasks of each client job and the results that arrived.
// Results of different jobs never mix; a duplicate result (same taskId) is counted once.
public class Manager {

    private final ConcurrentMap<String, JobProgress> jobs = new ConcurrentHashMap<>();

    // Track a new job. The caller (ManagerNode) sends the returned tasks to SQS.
    public List<WorkerTask> registerJob(String jobId, List<String> imageUrls) {
        List<WorkerTask> tasks = createTasks(jobId, imageUrls);
        if (jobs.putIfAbsent(jobId, new JobProgress(tasks)) != null) {
            throw new IllegalArgumentException("Job ID already exists: " + jobId);
        }
        return tasks;
    }

    // Free memory after the job's summary was sent to the client.
    public void removeJob(String jobId) {
        jobs.remove(jobId);
    }

    // How many clients are being served now (for manager-clients-n and terminate).
    public int activeJobCount() {
        return jobs.size();
    }

    public Set<String> activeJobIds() {
        return Set.copyOf(jobs.keySet());
    }

    // Images of this job that have no result yet (0 for an unknown job).
    public int pendingTasks(String jobId) {
        JobProgress progress = jobs.get(jobId);
        return progress == null ? 0 : progress.pending();
    }

    public void recordResult(WorkerResult result) {
        JobProgress progress = jobs.get(result.jobId());
        if (progress == null) {
            throw new IllegalArgumentException("Unknown job ID: " + result.jobId());
        }
        progress.add(result);
    }

    public boolean isJobComplete(String jobId) {
        JobProgress progress = jobs.get(jobId);
        return progress != null && progress.isComplete();
    }

    public List<WorkerResult> getResults(String jobId) {
        JobProgress progress = jobs.get(jobId);
        if (progress == null) {
            throw new IllegalArgumentException("Unknown job ID: " + jobId);
        }
        return progress.getResults();
    }

    private List<WorkerTask> createTasks(String jobId, List<String> imageUrls) {
        List<WorkerTask> tasks = new ArrayList<>();
        for (int i = 0; i < imageUrls.size(); i++) {
            String taskId = jobId + "-task-" + (i + 1);
            tasks.add(new WorkerTask(jobId, taskId, imageUrls.get(i)));
        }
        return tasks;
    }

    private static class JobProgress {

        private final List<String> taskIds;                 // input order, for the summary
        private final Set<String> expectedTaskIds;
        private final ConcurrentMap<String, WorkerResult> results = new ConcurrentHashMap<>();

        private JobProgress(List<WorkerTask> tasks) {
            this.taskIds = tasks.stream().map(WorkerTask::taskId).toList();
            this.expectedTaskIds = Set.copyOf(taskIds);
        }

        private void add(WorkerResult result) {
            if (!expectedTaskIds.contains(result.taskId())) {
                throw new IllegalArgumentException("Unexpected task ID: " + result.taskId());
            }
            results.putIfAbsent(result.taskId(), result); // first result of a taskId wins
        }

        private int pending() {
            return expectedTaskIds.size() - results.size();
        }

        private boolean isComplete() {
            return pending() == 0;
        }

        private List<WorkerResult> getResults() {
            List<WorkerResult> ordered = new ArrayList<>();
            for (String taskId : taskIds) {
                WorkerResult result = results.get(taskId);
                if (result != null) {
                    ordered.add(result);
                }
            }
            return List.copyOf(ordered);
        }
    }
}