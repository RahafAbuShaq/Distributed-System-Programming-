package hw1;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;
import software.amazon.awssdk.services.sqs.model.CreateQueueResponse;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageResponse;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;
import software.amazon.awssdk.services.sqs.model.QueueNameExistsException;
import software.amazon.awssdk.services.sqs.model.ReceiptHandleIsInvalidException;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;

public class SqsQueueServiceTest {

    // Records requests instead of calling AWS. Nothing goes to the internet.
    static class FakeSqsClient implements SqsClient {
        CreateQueueRequest lastCreate;
        SendMessageRequest lastSend;
        ReceiveMessageRequest lastReceive;
        boolean queueExists = true;
        boolean nameConflict = false;
        boolean staleHandle = false;

        @Override
        public String serviceName() {
            return "sqs";
        }

        @Override
        public void close() {
        }

        @Override
        public CreateQueueResponse createQueue(CreateQueueRequest r) {
            lastCreate = r;
            if (nameConflict) {
                throw QueueNameExistsException.builder().message("exists").build();
            }
            return CreateQueueResponse.builder().queueUrl("https://sqs.fake/" + r.queueName()).build();
        }

        @Override
        public GetQueueUrlResponse getQueueUrl(GetQueueUrlRequest r) {
            if (!queueExists) {
                throw QueueDoesNotExistException.builder().message("none").build();
            }
            return GetQueueUrlResponse.builder().queueUrl("https://sqs.fake/" + r.queueName()).build();
        }

        @Override
        public SendMessageResponse sendMessage(SendMessageRequest r) {
            lastSend = r;
            return SendMessageResponse.builder().build();
        }

             String receiveCount = null; 
        @Override
        public ReceiveMessageResponse receiveMessage(ReceiveMessageRequest r) {
            lastReceive = r;
            var message = software.amazon.awssdk.services.sqs.model.Message.builder()
                    .body("hello").receiptHandle("h-1");
            if (receiveCount != null) {
                message.attributes(java.util.Map.of(
                        MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, receiveCount));
            }
            return ReceiveMessageResponse.builder().messages(message.build()).build();
        }

        @Override
        public DeleteMessageResponse deleteMessage(DeleteMessageRequest r) {
            if (staleHandle) {
                throw ReceiptHandleIsInvalidException.builder().message("old").build();
            }
            return DeleteMessageResponse.builder().build();
        }
    }

    private final FakeSqsClient fake = new FakeSqsClient();
    private final SqsQueueService queues = new SqsQueueService(fake);

    @Test
    public void createQueueSetsVisibilityTimeout() {
        String url = queues.createQueue("ocr-worker-tasks", 300);

        assertEquals("https://sqs.fake/ocr-worker-tasks", url);
        assertEquals("300", fake.lastCreate.attributes().get(QueueAttributeName.VISIBILITY_TIMEOUT));
    }

    @Test
    public void existingQueueWithOtherSettingsIsReused() {
        fake.nameConflict = true;
        assertEquals("https://sqs.fake/ocr-worker-tasks", queues.createQueue("ocr-worker-tasks", 60));
    }

    @Test
    public void findQueueReturnsNullWhenMissing() {
        fake.queueExists = false;
        assertNull(queues.findQueue("ocr-client-nobody"));
    }

    @Test
    public void sendUsesQueueUrlAndBody() {
        queues.send("https://sqs.fake/q", "{\"type\":\"TERMINATE\"}");

        assertEquals("https://sqs.fake/q", fake.lastSend.queueUrl());
        assertEquals("{\"type\":\"TERMINATE\"}", fake.lastSend.messageBody());
    }

    @Test
    public void receiveUsesLongPollingAndKeepsReceiptHandle() {
        List<QueueService.Received> got = queues.receive("https://sqs.fake/q", 10, 20);

        assertEquals(20, (int) fake.lastReceive.waitTimeSeconds());
        assertEquals(10, (int) fake.lastReceive.maxNumberOfMessages());
        assertEquals("hello", got.get(0).body());
        assertEquals("h-1", got.get(0).receiptHandle());
    }

    @Test
    public void oldReceiptHandleDoesNotCrash() {
        fake.staleHandle = true;
        queues.delete("https://sqs.fake/q", "old-handle"); // no exception
    }

    @Test(expected = IllegalArgumentException.class)
    public void waitAboveSqsLimitIsRejected() {
        queues.receive("https://sqs.fake/q", 1, 21);
    }
    
    @Test
    public void receiveAsksSqsHowManyTimesTheMessageWasReceived() {
        fake.receiveCount = "4";

        List<QueueService.Received> got = queues.receive("https://sqs.fake/q", 1, 0);

        assertTrue(fake.lastReceive.messageSystemAttributeNames()
                .contains(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
        assertEquals(4, got.get(0).receiveCount());
    }

    @Test
    public void missingReceiveCountMeansFirstTime() {
        assertEquals(1, queues.receive("https://sqs.fake/q", 1, 0).get(0).receiveCount());
    }
}