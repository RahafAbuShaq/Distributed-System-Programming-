package hw1;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.LinkedBlockingQueue;

import com.fasterxml.jackson.databind.ObjectMapper;

public class Manager {

    //Manager’s local flow: queue tasks for Workers, 
    //collect each result under its jobId, 
    //and allow a second job to be submitted before the first one finishes.
    private final BlockingQueue<WorkerTask> workerTasks
            = new LinkedBlockingQueue<>();

    private final ConcurrentMap<String, JobProgress> jobs
            = new ConcurrentHashMap<>();

       // Local mode: track the job AND put its tasks in the in-memory queue.
    public void submitJob(String jobId, List<String> imageUrls) {
        workerTasks.addAll(registerJob(jobId, imageUrls));
    }

    // Cloud mode: only track the job. The caller sends the tasks to SQS.
    public List<WorkerTask> registerJob(String jobId, List<String> imageUrls) {
        List<WorkerTask> tasks = createTasks(jobId, imageUrls);

        JobProgress progress = new JobProgress(tasks);
        if (jobs.putIfAbsent(jobId, progress) != null) {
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

    public WorkerTask takeNextTask() throws InterruptedException {
        return workerTasks.take();
    }

    public void recordResult(WorkerResult result) {
        JobProgress progress = jobs.get(result.jobId());
        if (progress == null) {
            throw new IllegalArgumentException(
                    "Unknown job ID: " + result.jobId());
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

    private List<WorkerTask> createTasks(
            String jobId, List<String> imageUrls) {
        List<WorkerTask> tasks = new ArrayList<>();

        for (int i = 0; i < imageUrls.size(); i++) {
            String taskId = jobId + "-task-" + (i + 1);
            tasks.add(new WorkerTask(jobId, taskId, imageUrls.get(i)));
        }

        return tasks;
    }

    public void awaitJob(String jobId) throws InterruptedException {
        JobProgress progress = jobs.get(jobId);
        if (progress == null) {
            throw new IllegalArgumentException("Unknown job ID: " + jobId);
        }

        progress.await();
    }

    public void writeSummary(String jobId, Path summaryPath) throws IOException {
        if (!isJobComplete(jobId)) {
            throw new IllegalStateException(
                    "Job is not complete yet: " + jobId);
        }

        ObjectMapper mapper = new ObjectMapper();
        mapper.writerWithDefaultPrettyPrinter()
                .writeValue(summaryPath.toFile(), getResults(jobId));
    }

    private static class JobProgress {

        private final List<String> taskIds;
        private final java.util.Set<String> expectedTaskIds;
        private final java.util.concurrent.CountDownLatch completed;
        private final ConcurrentMap<String, WorkerResult> results
                = new ConcurrentHashMap<>();

        private JobProgress(List<WorkerTask> tasks) {
            this.taskIds = tasks.stream()
                    .map(WorkerTask::taskId)
                    .toList();
            this.expectedTaskIds = java.util.Set.copyOf(taskIds);
            this.completed = new java.util.concurrent.CountDownLatch(tasks.size());
        }

        private void add(WorkerResult result) {
            if (!expectedTaskIds.contains(result.taskId())) {
                throw new IllegalArgumentException(
                        "Unexpected task ID: " + result.taskId());
            }

            if (results.putIfAbsent(result.taskId(), result) == null) {
                completed.countDown();
            }
        }

        private boolean isComplete() {
            return completed.getCount() == 0;
        }

        private void await() throws InterruptedException {
            completed.await();
        }

        private List<WorkerResult> getResults() {
            List<WorkerResult> orderedResults = new ArrayList<>();

            for (String taskId : taskIds) {
                WorkerResult result = results.get(taskId);
                if (result != null) {
                    orderedResults.add(result);
                }
            }

            return List.copyOf(orderedResults);
        }
    }
}
