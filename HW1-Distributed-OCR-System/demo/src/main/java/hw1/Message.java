package hw1;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

// All SQS messages in the system. Sent as JSON with a "type" field.
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = Message.NewJob.class, name = "NEW_JOB"),
        @JsonSubTypes.Type(value = Message.Terminate.class, name = "TERMINATE"),
        @JsonSubTypes.Type(value = Message.OcrTask.class, name = "OCR_TASK"),
        @JsonSubTypes.Type(value = Message.OcrResult.class, name = "OCR_RESULT"),
        @JsonSubTypes.Type(value = Message.JobDone.class, name = "JOB_DONE"),
        @JsonSubTypes.Type(value = Message.JobRejected.class, name = "JOB_REJECTED")
})
public sealed interface Message {

    ObjectMapper JSON = new ObjectMapper();

    // client -> manager: input file is in S3 at inputKey; reply to replyQueueUrl
    record NewJob(String jobId, String inputKey, String replyQueueUrl, int workerFilesN)
            implements Message {}

    // client -> manager: stop accepting new jobs, finish, shut down
    record Terminate(String requestedByJobId) implements Message {}

    // manager -> workers: one image
    record OcrTask(WorkerTask task) implements Message {}

    // worker -> manager: text or error for one image
    record OcrResult(WorkerResult result) implements Message {}

    // manager -> one client: summary file is in S3 at summaryKey
    record JobDone(String jobId, String summaryKey) implements Message {}
      record JobRejected(String jobId) implements Message {}

    static String toJson(Message message) {
        try {
            return JSON.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot write message: " + e.getMessage(), e);
        }
    }

    static Message fromJson(String json) {
        try {
            return JSON.readValue(json, Message.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid message: " + e.getOriginalMessage(), e);
        }
    }
}