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
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.ShutdownBehavior;
import software.amazon.awssdk.services.ec2.model.Tag;

public class Ec2ManagerLocatorTest {

    // Pretend EC2: a list of instances with states and tags. Nothing real is started.
    static class FakeEc2 implements Ec2Client {
        final List<Instance> instances = new ArrayList<>();
        RunInstancesRequest lastRun;
        int runCalls = 0;
        private int nextId = 1;

        Instance add(String state, Tag... tags) {
            Instance i = Instance.builder()
                    .instanceId("i-" + nextId++)
                    .state(InstanceState.builder().name(state).build())
                    .tags(tags)
                    .build();
            instances.add(i);
            return i;
        }

        @Override
        public DescribeInstancesResponse describeInstances(DescribeInstancesRequest r) {
            List<Instance> found = instances.stream().filter(i -> matches(i, r.filters())).toList();
            return DescribeInstancesResponse.builder()
                    .reservations(Reservation.builder().instances(found).build())
                    .build();
        }

        private static boolean matches(Instance i, List<Filter> filters) {
            for (Filter f : filters) {
                if (f.name().equals("instance-state-name")) {
                    if (!f.values().contains(i.state().nameAsString())) {
                        return false;
                    }
                } else if (f.name().startsWith("tag:")) {
                    String key = f.name().substring(4);
                    String value = i.tags().stream().filter(t -> t.key().equals(key))
                            .map(Tag::value).findFirst().orElse(null);
                    if (!f.values().contains(value)) {
                        return false;
                    }
                }
            }
            return true;
        }

        @Override
        public RunInstancesResponse runInstances(RunInstancesRequest r) {
            lastRun = r;
            runCalls++;
            Instance started = add("pending", r.tagSpecifications().get(0).tags().toArray(new Tag[0]));
            return RunInstancesResponse.builder().instances(started).build();
        }

        @Override
        public String serviceName() {
            return "ec2";
        }

        @Override
        public void close() {
        }
    }

    private static Tag tag(String key, String value) {
        return Tag.builder().key(key).value(value).build();
    }

    private static Tag[] managerTags(String id, String clients) {
        return new Tag[] {
                tag(CloudNames.ROLE_TAG, CloudNames.MANAGER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, id),
                tag(CloudNames.ACTIVE_CLIENTS_TAG, clients) };
    }

    private final FakeEc2 fake = new FakeEc2();
    private final Ec2ManagerLocator locator = new Ec2ManagerLocator(
            fake, "ami-123", InstanceType.T2_MICRO, "LabInstanceProfile",
            id -> "#!/bin/bash\necho manager " + id + "\n");

    @Test
    public void noManagersFound() {
        assertTrue(locator.runningManagers().isEmpty());
    }

    @Test
    public void readsIdAndLoadAndSkipsWorkersAndStoppedManagers() {
        fake.add("running", managerTags("m1", "2"));
        fake.add("terminated", managerTags("old", "0"));
        fake.add("running", tag(CloudNames.ROLE_TAG, CloudNames.WORKER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, "m1"));

        List<ManagerLocator.ManagerInfo> found = locator.runningManagers();

        assertEquals(1, found.size());
        assertEquals("m1", found.get(0).managerId());
        assertEquals(2, found.get(0).activeClients());
    }

    @Test
    public void managerWithoutManagerIdIsIgnored() {
        fake.add("running", tag(CloudNames.ROLE_TAG, CloudNames.MANAGER_ROLE));
        assertTrue(locator.runningManagers().isEmpty());
    }

    @Test
    public void unreadableLoadMeansNotAvailable() {
        fake.add("running", managerTags("m1", "not-a-number"));

        List<ManagerLocator.ManagerInfo> found = locator.runningManagers();

        assertTrue(ManagerLocator.chooseAvailable(found, 5).isEmpty());
    }

    @Test
    public void launchStartsOneTaggedManagerThatShutsDownToTerminate() {
        String instanceId = locator.launchManager("m7");

        RunInstancesRequest r = fake.lastRun;
        assertEquals(1, (int) r.minCount());
        assertEquals(1, (int) r.maxCount());
        assertEquals("ami-123", r.imageId());
        assertEquals("LabInstanceProfile", r.iamInstanceProfile().name());
        assertEquals(ShutdownBehavior.TERMINATE, r.instanceInitiatedShutdownBehavior());
        String script = new String(Base64.getDecoder().decode(r.userData()), StandardCharsets.UTF_8);
        assertTrue(script.contains("m7")); // the manager learns its own id

        // The new manager is found right away, available with 0 clients.
        List<ManagerLocator.ManagerInfo> found = locator.runningManagers();
        assertEquals(1, found.size());
        assertEquals(instanceId, found.get(0).instanceId());
        assertEquals("m7", found.get(0).managerId());
        assertEquals(0, found.get(0).activeClients());
    }

    @Test(expected = IllegalStateException.class)
    public void launchAtTheInstanceLimitIsRefused() {
        for (int i = 0; i < 19; i++) {
            fake.add("running");
        }
        locator.launchManager("m7");
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidManagerIdIsRejected() {
        locator.launchManager("bad id");
    }
}