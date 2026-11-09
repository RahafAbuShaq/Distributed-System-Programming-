package hw1;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.Test;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.ShutdownBehavior;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TerminateInstancesRequest;
import software.amazon.awssdk.services.ec2.model.TerminateInstancesResponse;

public class Ec2WorkerLauncherTest {

    // A list of pretend machines instead of real EC2. Nothing is started, nothing costs money.
    static class FakeEc2Client implements Ec2Client {

        static class Vm {
            final String id;
            final String role;
            final String owner; // value of the ManagerId tag (null = no such tag)
            String state = "running";

            Vm(String id, String role, String owner) {
                this.id = id;
                this.role = role;
                this.owner = owner;
            }
        }

        final List<Vm> vms = new ArrayList<>();
        RunInstancesRequest lastRun;
        int runCalls = 0;
        private int nextId = 1;

        // Default owner is "m1" = the manager under test.
        Vm add(String role) {
            return add(role, "m1");
        }

        Vm add(String role, String owner) {
            Vm vm = new Vm("i-" + nextId++, role, owner);
            vms.add(vm);
            return vm;
        }

        @Override
        public String serviceName() {
            return "ec2";
        }

        @Override
        public void close() {
        }

        @Override
        public DescribeInstancesResponse describeInstances(DescribeInstancesRequest r) {
            List<String> states = List.of();
            String role = null;
            String owner = null;
            for (Filter f : r.filters()) {
                if (f.name().equals("instance-state-name")) {
                    states = f.values();
                }
                if (f.name().equals("tag:" + CloudNames.ROLE_TAG)) {
                    role = f.values().get(0);
                }
                if (f.name().equals("tag:" + CloudNames.MANAGER_ID_TAG)) {
                    owner = f.values().get(0);
                }
            }
            final List<String> wantedStates = states;
            final String wantedRole = role;
            final String wantedOwner = owner;
            List<Instance> found = vms.stream()
                    .filter(vm -> wantedStates.contains(vm.state))
                    .filter(vm -> wantedRole == null || wantedRole.equals(vm.role))
                    .filter(vm -> wantedOwner == null || wantedOwner.equals(vm.owner))
                    .map(vm -> Instance.builder().instanceId(vm.id).build())
                    .toList();
            return DescribeInstancesResponse.builder()
                    .reservations(Reservation.builder().instances(found).build())
                    .build();
        }

        @Override
        public RunInstancesResponse runInstances(RunInstancesRequest r) {
            lastRun = r;
            runCalls++;
            List<Tag> tags = r.tagSpecifications().get(0).tags();
            String role = tagValue(tags, CloudNames.ROLE_TAG);
            String owner = tagValue(tags, CloudNames.MANAGER_ID_TAG);
            for (int i = 0; i < r.maxCount(); i++) {
                add(role, owner);
            }
            return RunInstancesResponse.builder().build();
        }

        @Override
        public TerminateInstancesResponse terminateInstances(TerminateInstancesRequest r) {
            for (Vm vm : vms) {
                if (r.instanceIds().contains(vm.id)) {
                    vm.state = "terminated";
                }
            }
            return TerminateInstancesResponse.builder().build();
        }

        static String tagValue(List<Tag> tags, String key) {
            return tags.stream().filter(t -> t.key().equals(key))
                    .map(Tag::value).findFirst().orElse(null);
        }
    }

    private static final String SCRIPT = "#!/bin/bash\necho start worker\n";

    private final FakeEc2Client fake = new FakeEc2Client();
    private final Ec2WorkerLauncher launcher = new Ec2WorkerLauncher(
            fake, "m1", "ami-123", InstanceType.T2_MICRO, "LabInstanceProfile", SCRIPT);

    @Test
    public void startRequestHasTagsScriptAndTerminateOnShutdown() {
        launcher.startWorkers(2);

        RunInstancesRequest r = fake.lastRun;
        assertEquals(1, (int) r.minCount()); 
        assertEquals(2, (int) r.maxCount());
        assertEquals("ami-123", r.imageId());
        assertEquals(InstanceType.T2_MICRO, r.instanceType());
        assertEquals("LabInstanceProfile", r.iamInstanceProfile().name());
        assertEquals(ShutdownBehavior.TERMINATE, r.instanceInitiatedShutdownBehavior());
        assertEquals(SCRIPT, new String(Base64.getDecoder().decode(r.userData()), StandardCharsets.UTF_8));

        List<Tag> tags = r.tagSpecifications().get(0).tags();
        assertEquals(CloudNames.WORKER_ROLE, FakeEc2Client.tagValue(tags, CloudNames.ROLE_TAG));
        assertEquals("m1", FakeEc2Client.tagValue(tags, CloudNames.MANAGER_ID_TAG));

        assertEquals(2, launcher.runningWorkers());
    }

    @Test
    public void countsOnlyActiveWorkers() {
        fake.add(CloudNames.MANAGER_ROLE);
        fake.add(CloudNames.WORKER_ROLE);
        fake.add(CloudNames.WORKER_ROLE).state = "terminated";
        fake.add(CloudNames.WORKER_ROLE).state = "pending";   // still booting -> counts

        assertEquals(2, launcher.runningWorkers());
    }

    @Test
    public void neverMoreThan19InstancesInTheAccount() {
        fake.add(CloudNames.MANAGER_ROLE);
        for (int i = 0; i < 16; i++) {
            fake.add(null, null); // other machines in the account count too
        }

        launcher.startWorkers(5);

        assertEquals(2, (int) fake.lastRun.maxCount()); // 19 - 17 = 2
    }

    @Test
    public void atTheLimitNothingIsStarted() {
        for (int i = 0; i < 19; i++) {
            fake.add(null, null);
        }

        launcher.startWorkers(3);

        assertEquals(0, fake.runCalls);
    }

    @Test
    public void terminateStopsWorkersButNotTheManager() {
        FakeEc2Client.Vm manager = fake.add(CloudNames.MANAGER_ROLE);
        launcher.startWorkers(3);

        launcher.terminateAllWorkers();

        assertEquals(0, launcher.runningWorkers());
        assertEquals("running", manager.state);
    }

    @Test
    public void startingZeroWorkersCallsNothing() {
        launcher.startWorkers(0);
        assertEquals(0, fake.runCalls);
    }


    @Test
    public void workersOfAnotherManagerAreNotCounted() {
        fake.add(CloudNames.WORKER_ROLE, "m1");
        fake.add(CloudNames.WORKER_ROLE, "m2");
        fake.add(CloudNames.WORKER_ROLE, "m2");

        assertEquals(1, launcher.runningWorkers());
    }

    @Test
    public void terminateLeavesAnotherManagersWorkersRunning() {
        FakeEc2Client.Vm other = fake.add(CloudNames.WORKER_ROLE, "m2");
        launcher.startWorkers(2);

        launcher.terminateAllWorkers();

        assertEquals(0, launcher.runningWorkers());
        assertEquals("running", other.state);
    }

    @Test
    public void anotherManagersMachinesStillCountForTheLimit() {
        fake.add(CloudNames.MANAGER_ROLE, "m2");
        for (int i = 0; i < 17; i++) {
            fake.add(CloudNames.WORKER_ROLE, "m2");
        }

        launcher.startWorkers(5);

        assertEquals(1, (int) fake.lastRun.maxCount()); // 19 - 18 = 1
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidManagerIdIsRejected() {
        new Ec2WorkerLauncher(fake, "bad id", "ami-123", InstanceType.T2_MICRO,
                "LabInstanceProfile", SCRIPT);
    }
}