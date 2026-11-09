package hw1;

import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.DeleteQueueRequest;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;
import software.amazon.awssdk.services.sqs.model.QueueNameExistsException;
import software.amazon.awssdk.services.sqs.model.ReceiptHandleIsInvalidException;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

// QueueService on real Amazon SQS. The SqsClient is created outside
// (it finds credentials by itself: your AWS profile locally, the IAM role on EC2).
public class SqsQueueService implements QueueService {

    private final SqsClient sqs;

    public SqsQueueService(SqsClient sqs) {
        this.sqs = sqs;
    }

    @Override
    public String createQueue(String name, int visibilityTimeoutSeconds) {
        try {
            return sqs.createQueue(CreateQueueRequest.builder()
                    .queueName(name)
                    .attributes(Map.of(QueueAttributeName.VISIBILITY_TIMEOUT,
                            String.valueOf(visibilityTimeoutSeconds)))
                    .build()).queueUrl();
        } catch (QueueNameExistsException e) {
            // Exists with other settings: use the existing queue.
            return findQueue(name);
        }
    }

    @Override
    public String findQueue(String name) {
        try {
            return sqs.getQueueUrl(GetQueueUrlRequest.builder().queueName(name).build()).queueUrl();
        } catch (QueueDoesNotExistException e) {
            return null;
        }
    }

    @Override
    public void send(String queueId, String body) {
        sqs.sendMessage(SendMessageRequest.builder()
                .queueUrl(queueId)
                .messageBody(body)
                .build());
    }

        @Override
    public List<Received> receive(String queueId, int maxMessages, int waitSeconds) {
        if (maxMessages < 1 || maxMessages > 10) {
            throw new IllegalArgumentException("maxMessages must be 1..10 (SQS limit)");
        }
        if (waitSeconds < 0 || waitSeconds > 20) {
            throw new IllegalArgumentException("waitSeconds must be 0..20 (SQS limit)");
        }
        return sqs.receiveMessage(ReceiveMessageRequest.builder()
                        .queueUrl(queueId)
                        .maxNumberOfMessages(maxMessages)
                        .waitTimeSeconds(waitSeconds) // long polling: fewer, cheaper requests
                        .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
                        .build())
                .messages().stream()
                .map(m -> new Received(m.body(), m.receiptHandle(), receiveCount(m)))
                .toList();
    }

    // How many times SQS delivered this message (1 if SQS did not say).
    private static int receiveCount(software.amazon.awssdk.services.sqs.model.Message m) {
        try {
            return Integer.parseInt(m.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    @Override
    public void delete(String queueId, String receiptHandle) {
        try {
            sqs.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(queueId)
                    .receiptHandle(receiptHandle)
                    .build());
        } catch (ReceiptHandleIsInvalidException e) {
            // The message went back to the queue and someone else has it now.
            System.err.println("Old receipt handle, message not deleted: " + e.getMessage());
        }
    }

    @Override
    public void deleteQueue(String queueId) {
        sqs.deleteQueue(DeleteQueueRequest.builder().queueUrl(queueId).build());
    }
}