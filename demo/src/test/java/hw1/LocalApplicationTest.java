package hw1;

import static org.junit.Assert.*;

import java.nio.file.Path;
import org.junit.Test;

public class LocalApplicationTest {

    @Test
    public void fourArgumentsWithoutTerminate() {
        LocalApplication.Args a = LocalApplication.parse(
                new String[] {"in.txt", "out.html", "3", "10"});

        assertEquals(Path.of("in.txt"), a.input());
        assertEquals(Path.of("out.html"), a.output());
        assertEquals(3, a.managerClientsN());
        assertEquals(10, a.workerFilesN());
        assertFalse(a.terminate());
    }

    @Test
    public void fifthArgumentTerminate() {
        assertTrue(LocalApplication.parse(
                new String[] {"in.txt", "out.html", "3", "10", "terminate"}).terminate());
    }

    @Test(expected = IllegalArgumentException.class)
    public void misspelledTerminateIsRejected() {
        LocalApplication.parse(new String[] {"in.txt", "out.html", "3", "10", "terminte"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroWorkerFilesIsRejected() {
        LocalApplication.parse(new String[] {"in.txt", "out.html", "3", "0"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void notANumberIsRejected() {
        LocalApplication.parse(new String[] {"in.txt", "out.html", "three", "10"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void tooFewArgumentsAreRejected() {
        LocalApplication.parse(new String[] {"in.txt", "out.html", "3"});
    }
}