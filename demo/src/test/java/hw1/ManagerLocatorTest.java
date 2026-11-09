package hw1;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Optional;
import org.junit.Test;

public class ManagerLocatorTest {

    private static ManagerLocator.ManagerInfo manager(String id, int clients) {
        return new ManagerLocator.ManagerInfo("i-" + id, id, clients);
    }

    @Test
    public void noManagersMeansStartANewOne() {
        assertTrue(ManagerLocator.chooseAvailable(List.of(), 3).isEmpty());
    }

    @Test
    public void fullManagerIsNotAvailable() {
        // serving 2 clients, limit 2 -> full
        assertTrue(ManagerLocator.chooseAvailable(List.of(manager("m1", 2)), 2).isEmpty());
    }

    @Test
    public void managerBelowTheLimitIsChosen() {
        Optional<ManagerLocator.ManagerInfo> got =
                ManagerLocator.chooseAvailable(List.of(manager("m1", 1)), 2);
        assertEquals("m1", got.get().managerId());
    }

    @Test
    public void firstAvailableManagerIsChosenAndFullOnesAreSkipped() {
        List<ManagerLocator.ManagerInfo> managers = List.of(
                manager("full", 3), manager("busy", 2), manager("quiet", 0));

        assertEquals("busy", ManagerLocator.chooseAvailable(managers, 3).get().managerId());
    }

    @Test(expected = IllegalArgumentException.class)
    public void managerClientsNBelowOneIsRejected() {
        ManagerLocator.chooseAvailable(List.of(), 0);
    }
}