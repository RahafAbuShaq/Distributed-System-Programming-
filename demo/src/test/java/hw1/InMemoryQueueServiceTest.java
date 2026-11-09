package hw1;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Before;
import org.junit.Test;

public class InMemoryQueueServiceTest {

    private AtomicLong now;
    private InMemoryQueueService sqs;
    private String q;

    @Before
    public void setUp() {
        now = new AtomicLong(1_000_000);
        sqs = new InMemoryQueueService(now::get);
        q = sqs.createQueue("tasks", 300); // 5 minutes, like a worker task queue
    }

    @Test
    public void handledMessageIsDeleted() {
        sqs.send(q, "image-1");

        List<QueueService.Received> got = sqs.receive(q, 1, 0);
        assertEquals("image-1", got.get(0).body());

        sqs.delete(q, got.get(0).receiptHandle());
        assertEquals(0, sqs.messageCount(q));
    }

    @Test
    public void receivedMessageIsHiddenFromOtherWorkers() {
        sqs.send(q, "image-1");
        sqs.receive(q, 1, 0);

        assertTrue(sqs.receive(q, 1, 0).isEmpty());
    }

    @Test
    public void messageComesBackIfWorkerCrashed() {
        sqs.send(q, "image-1");
        sqs.receive(q, 1, 0); // worker 1 takes it and "crashes" (never deletes)

        now.addAndGet(299_000);
        assertTrue("still hidden before timeout", sqs.receive(q, 1, 0).isEmpty());

        now.addAndGet(2_000);
        List<QueueService.Received> again = sqs.receive(q, 1, 0); // worker 2
        assertEquals("image-1", again.get(0).body());
    }

    @Test
    public void lateWorkerCannotDeleteMessageTakenByAnother() {
        sqs.send(q, "image-1");
        String oldHandle = sqs.receive(q, 1, 0).get(0).receiptHandle();

        now.addAndGet(301_000);
        String newHandle = sqs.receive(q, 1, 0).get(0).receiptHandle();

        sqs.delete(q, oldHandle); // the slow first worker finally finishes
        assertEquals(1, sqs.messageCount(q));

        sqs.delete(q, newHandle);
        assertEquals(0, sqs.messageCount(q));
    }

    @Test
    public void twoReceiversGetDifferentMessages() {
        sqs.send(q, "image-1");
        sqs.send(q, "image-2");

        String a = sqs.receive(q, 1, 0).get(0).body();
        String b = sqs.receive(q, 1, 0).get(0).body();
        assertNotEquals(a, b);
    }

    @Test
    public void createIsIdempotentAndFindWorks() {
        assertEquals(q, sqs.createQueue("tasks", 300));
        assertEquals(q, sqs.findQueue("tasks"));
        assertNull(sqs.findQueue("no-such-queue"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void moreThanTenMessagesPerReceiveIsRejected() {
        sqs.receive(q, 11, 0);
    }
    
    @Test
    public void receiveCountGrowsEachTimeTheMessageComesBack() {
        sqs.send(q, "image-1");
        assertEquals(1, sqs.receive(q, 1, 0).get(0).receiveCount());

        now.addAndGet(301_000);
        assertEquals(2, sqs.receive(q, 1, 0).get(0).receiveCount());
    }
}