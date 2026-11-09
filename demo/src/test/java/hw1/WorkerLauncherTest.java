package hw1;

import static org.junit.Assert.*;

import org.junit.Test;

public class WorkerLauncherTest {

    @Test
    public void noWorkersRunning_oneWorkerPerNFiles() {
        assertEquals(1, WorkerLauncher.workersToStart(5, 5, 0));
        assertEquals(2, WorkerLauncher.workersToStart(6, 5, 0));   // rounds up
        assertEquals(3, WorkerLauncher.workersToStart(30, 10, 0));
    }

    @Test
    public void kRunning_startOnlyMMinusK() {
        assertEquals(1, WorkerLauncher.workersToStart(30, 10, 2)); // m=3, k=2
    }

    @Test
    public void enoughRunning_startNone() {
        assertEquals(0, WorkerLauncher.workersToStart(30, 10, 3)); // m=3, k=3
        assertEquals(0, WorkerLauncher.workersToStart(10, 10, 5)); // m=1, k=5
    }

    @Test
    public void neverAboveTheAwsLimit() {
        assertEquals(18, WorkerLauncher.MAX_WORKERS);
        assertEquals(18, WorkerLauncher.workersToStart(1000, 1, 0));
        assertEquals(3, WorkerLauncher.workersToStart(1000, 1, 15));
    }

    @Test
    public void emptyJobNeedsNoWorkers() {
        assertEquals(0, WorkerLauncher.workersToStart(0, 5, 0));
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroFilesPerWorkerIsRejected() {
        WorkerLauncher.workersToStart(10, 0, 0);
    }
}