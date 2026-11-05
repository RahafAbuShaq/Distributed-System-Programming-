package hw1;

//be held from the Manager to be processed by a Worker
public record WorkerTask(String jobId, String taskId, String imageUrl) {}
