package hw1;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

// A queue in memory, for tests without AWS. Behaves like SQS where it matters:
// a received message is hidden, and comes back if it is not deleted in time;
// each message counts how many times it was received.
public class InMemoryQueueService implements QueueService {

    private final LongSupplier clockMillis;
    private final Map<String, MemoryQueue> queues = new ConcurrentHashMap<>();

    public InMemoryQueueService() {
        this(System::currentTimeMillis);
    }

    // Tests pass a fake clock, so they can "move time forward" without sleeping.
    InMemoryQueueService(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    @Override
    public String createQueue(String name, int visibilityTimeoutSeconds) {
        if (visibilityTimeoutSeconds < 0) {
            throw new IllegalArgumentException("visibilityTimeoutSeconds must be >= 0");
        }
        queues.computeIfAbsent(name, n -> new MemoryQueue(visibilityTimeoutSeconds * 1000L));
        return name;
    }

    @Override
    public String findQueue(String name) {
        return queues.containsKey(name) ? name : null;
    }

    @Override
    public void send(String queueId, String body) {
        queue(queueId).send(body);
    }

    @Override
    public List<Received> receive(String queueId, int maxMessages, int waitSeconds) {
        if (maxMessages < 1 || maxMessages > 10) {
            throw new IllegalArgumentException("maxMessages must be 1..10 (SQS limit)");
        }
        MemoryQueue q = queue(queueId);
        long deadline = System.currentTimeMillis() + waitSeconds * 1000L;

        while (true) {
            List<Received> got = q.receiveNow(maxMessages);
            if (!got.isEmpty() || System.currentTimeMillis() >= deadline) {
                return got;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return List.of();
            }
        }
    }

    @Override
    public void delete(String queueId, String receiptHandle) {
        queue(queueId).delete(receiptHandle);
    }

    @Override
    public void deleteQueue(String queueId) {
        queues.remove(queueId);
    }

    // For tests: how many messages are still in the queue (visible or hidden).
    int messageCount(String queueId) {
        return queue(queueId).size();
    }
    
    // For tests: names of all queues that exist now.
    java.util.Set<String> queueNames() {
        return java.util.Set.copyOf(queues.keySet());
    }

    private MemoryQueue queue(String queueId) {
        MemoryQueue q = queues.get(queueId);
        if (q == null) {
            throw new IllegalArgumentException("No such queue: " + queueId);
        }
        return q;
    }

    private static final class Entry {
        private final String body;
        private long invisibleUntil = 0;
        private String receiptHandle = null;
        private int receives = 0;

        private Entry(String body) {
            this.body = body;
        }
    }

    private final class MemoryQueue {
        private final long visibilityMillis;
        private final Map<String, Entry> messages = new LinkedHashMap<>();

        private MemoryQueue(long visibilityMillis) {
            this.visibilityMillis = visibilityMillis;
        }

        synchronized void send(String body) {
            messages.put(UUID.randomUUID().toString(), new Entry(body));
        }

        synchronized List<Received> receiveNow(int max) {
            long now = clockMillis.getAsLong();
            List<Received> out = new ArrayList<>();
            for (Entry e : messages.values()) {
                if (out.size() >= max) {
                    break;
                }
                if (e.invisibleUntil <= now) {
                    e.invisibleUntil = now + visibilityMillis;
                    e.receiptHandle = UUID.randomUUID().toString(); // new handle each receive
                    e.receives++;
                    out.add(new Received(e.body, e.receiptHandle, e.receives));
                }
            }
            return out;
        }

        // Like SQS: only the latest receipt handle deletes the message.
        synchronized void delete(String receiptHandle) {
            messages.values().removeIf(e -> receiptHandle.equals(e.receiptHandle));
        }

        synchronized int size() {
            return messages.size();
        }
    }
}