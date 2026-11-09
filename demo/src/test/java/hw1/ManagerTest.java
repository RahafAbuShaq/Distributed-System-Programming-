package hw1;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class ManagerTest {

    @Test
    public void resultsOfTwoJobsDoNotMix() {
        Manager m = new Manager();
        m.registerJob("job-a", List.of("u1", "u2"));
        m.registerJob("job-b", List.of("u3"));

        m.recordResult(WorkerResult.success("job-b", "job-b-task-1", "u3", "B"));
        m.recordResult(WorkerResult.failure("job-a", "job-a-task-2", "u2", "boom"));

        assertTrue(m.isJobComplete("job-b"));
        assertFalse(m.isJobComplete("job-a"));

        m.recordResult(WorkerResult.success("job-a", "job-a-task-1", "u1", "A"));

        assertTrue(m.isJobComplete("job-a"));
        assertEquals("u1", m.getResults("job-a").get(0).imageUrl());
        assertEquals("u2", m.getResults("job-a").get(1).imageUrl());
        assertEquals(1, m.getResults("job-b").size());
    }

    @Test
    public void duplicateResultIsCountedOnce() {
        Manager m = new Manager();
        m.registerJob("job", List.of("u1", "u2"));

        m.recordResult(WorkerResult.success("job", "job-task-1", "u1", "x"));
        m.recordResult(WorkerResult.success("job", "job-task-1", "u1", "x"));

        assertFalse(m.isJobComplete("job"));
        assertEquals(1, m.getResults("job").size());
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownJobIsRejected() {
        new Manager().recordResult(
                WorkerResult.success("nope", "nope-task-1", "u", "t"));
    }
}