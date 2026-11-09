package hw1;

import java.util.List;
import java.util.Optional;

// Local application side: finds running managers and starts new ones.
// Real version: Ec2ManagerLocator (EC2 tags). Tests: a fake list.
public interface ManagerLocator {

    // A running (or starting) manager and how many clients it serves now.
    record ManagerInfo(String instanceId, String managerId, int activeClients) {}

    List<ManagerInfo> runningManagers();

    // Starts a new manager machine with this id. Returns its instance id.
    String launchManager(String managerId);

    // The assignment: an available manager serves fewer than managerClientsN clients.
    // The first available manager found is used; none available -> start a new one.
    static Optional<ManagerInfo> chooseAvailable(List<ManagerInfo> managers, int managerClientsN) {
        if (managerClientsN < 1) {
            throw new IllegalArgumentException("manager-clients-n must be at least 1");
        }
        return managers.stream()
                .filter(m -> m.activeClients() < managerClientsN)
                .findFirst();
    }
}