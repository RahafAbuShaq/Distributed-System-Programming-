package hw1;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

//local worker ruuner- test helper class
public class LocalWorkerRunner implements AutoCloseable {

    private final Manager manager;
    private final ExecutorService workerPool;

    public LocalWorkerRunner(Manager manager, int workerCount) {
        if (workerCount < 1) {
            throw new IllegalArgumentException("workerCount must be at least 1");
        }

        this.manager = manager;
        this.workerPool = Executors.newFixedThreadPool(workerCount);

        for (int i = 0; i < workerCount; i++) {
            workerPool.submit(this::runWorker);
        }
    }

    private void runWorker() {
        final Worker worker;
        try {
            worker = new Worker();
        } catch (Exception e) {
            throw new IllegalStateException("Could not initialize Worker", e);
        }

        while (!Thread.currentThread().isInterrupted()) {
            try {
                WorkerTask task = manager.takeNextTask();

                WorkerResult result;
                try {
                    result = worker.processImage(task);
                } catch (Exception e) {
                    String error = e.getClass().getSimpleName()
                            + ": " + e.getMessage();
                    result = WorkerResult.failure(
                            task.jobId(), task.taskId(), task.imageUrl(), error);
                }

                manager.recordResult(result);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void close() {
        workerPool.shutdownNow();
    }
}
