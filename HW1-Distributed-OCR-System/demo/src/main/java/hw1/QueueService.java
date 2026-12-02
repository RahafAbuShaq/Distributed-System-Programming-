package hw1;

import java.util.List;

// What the system needs from a message queue. Implemented later by
// InMemoryQueueService (tests, no AWS) and SqsQueueService (real AWS).
public interface QueueService {

    // A received message. receiptHandle is needed to delete it after handling.
    record Received(String body, String receiptHandle, int receiveCount) {
        public Received(String body, String receiptHandle) {
            this(body, receiptHandle, 1);
        }
    }

    // Returns the queue id (URL). Creating an existing queue just returns it.
    // visibilityTimeoutSeconds: how long a received message stays hidden;
    // if it is not deleted in that time, it comes back for another receiver.
    String createQueue(String name, int visibilityTimeoutSeconds);

    // Returns the queue id, or null if no such queue exists.
    String findQueue(String name);

    void send(String queueId, String body);

    // Waits up to waitSeconds for messages; returns at most maxMessages.
    List<Received> receive(String queueId, int maxMessages, int waitSeconds);

    // Call ONLY after the message was fully handled.
    void delete(String queueId, String receiptHandle);

    void deleteQueue(String queueId);
}