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
            String state = "running";

            Vm(String id, String role) {
                this.id = id;
                this.role = role;
            }
        }

        final List<Vm> vms = new ArrayList<>();
        RunInstancesRequest lastRun;
        int runCalls = 0;
        private int nextId = 1;

        Vm add(String role) {
            Vm vm = new Vm("i-" + nextId++, role);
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
            for (Filter f : r.filters()) {
                if (f.name().equals("instance-state-name")) {
                    states = f.values();
                }
                if (f.name().equals("tag:" + CloudNames.ROLE_TAG)) {
                    role = f.values().get(0);
                }
            }
            final List<String> wantedStates = states;
            final String wantedRole = role;
            List<Instance> found = vms.stream()
                    .filter(vm -> wantedStates.contains(vm.state))
                    .filter(vm -> wantedRole == null || wantedRole.equals(vm.role))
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
            String role = r.tagSpecifications().get(0).tags().get(0).value();
            for (int i = 0; i < r.maxCount(); i++) {
                add(role);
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
    }

    private static final String SCRIPT = "#!/bin/bash\necho start worker\n";

    private final FakeEc2Client fake = new FakeEc2Client();
    private final Ec2WorkerLauncher launcher = new Ec2WorkerLauncher(
            fake, "ami-123", InstanceType.T2_MICRO, "LabInstanceProfile", SCRIPT);

    @Test
    public void startRequestHasTagRoleScriptAndTerminateOnShutdown() {
        launcher.startWorkers(2);

        RunInstancesRequest r = fake.lastRun;
        assertEquals(2, (int) r.minCount());
        assertEquals(2, (int) r.maxCount());
        assertEquals("ami-123", r.imageId());
        assertEquals(InstanceType.T2_MICRO, r.instanceType());
        assertEquals("LabInstanceProfile", r.iamInstanceProfile().name());
        assertEquals(ShutdownBehavior.TERMINATE, r.instanceInitiatedShutdownBehavior());
        assertEquals(SCRIPT, new String(Base64.getDecoder().decode(r.userData()), StandardCharsets.UTF_8));

        Tag tag = r.tagSpecifications().get(0).tags().get(0);
        assertEquals(CloudNames.ROLE_TAG, tag.key());
        assertEquals(CloudNames.WORKER_ROLE, tag.value());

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
            fake.add(null); // other machines in the account count too
        }

        launcher.startWorkers(5);

        assertEquals(2, (int) fake.lastRun.maxCount()); // 19 - 17 = 2
    }

    @Test
    public void atTheLimitNothingIsStarted() {
        for (int i = 0; i < 19; i++) {
            fake.add(null);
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
}