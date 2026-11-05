package hw1;

//so it makes the comunication more efficient -> wrap it into jason
public record WorkerResult(
        String jobId,
        String taskId,
        String imageUrl,
        String status,
        String text,
        String error) {

    public static WorkerResult success(
            String jobId, String taskId, String imageUrl, String text) {
        return new WorkerResult(jobId, taskId, imageUrl, "SUCCESS", text, null);
    }

    public static WorkerResult failure(
            String jobId, String taskId, String imageUrl, String error) {
        return new WorkerResult(jobId, taskId, imageUrl, "ERROR", null, error);
    }

}
