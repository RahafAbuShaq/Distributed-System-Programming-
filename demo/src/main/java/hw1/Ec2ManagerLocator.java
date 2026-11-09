package hw1;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.IamInstanceProfileSpecification;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.ResourceType;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.ShutdownBehavior;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TagSpecification;

// ManagerLocator on real EC2 (local application side).
// Managers are tagged Role=ocr-manager, ManagerId=<id>, ActiveClients=<count>.
public class Ec2ManagerLocator implements ManagerLocator {

    private final Ec2Client ec2;
    private final String amiId;
    private final InstanceType instanceType;
    private final String instanceProfile;
    private final Function<String, String> userDataFor; // managerId -> boot script

    public Ec2ManagerLocator(Ec2Client ec2, String amiId, InstanceType instanceType,
            String instanceProfile, Function<String, String> userDataFor) {
        this.ec2 = ec2;
        this.amiId = amiId;
        this.instanceType = instanceType;
        this.instanceProfile = instanceProfile;
        this.userDataFor = userDataFor;
    }

    @Override
    public List<ManagerInfo> runningManagers() {
        List<ManagerInfo> managers = new ArrayList<>();
        for (Instance instance : findInstances(CloudNames.MANAGER_ROLE)) {
            String managerId = tagValue(instance, CloudNames.MANAGER_ID_TAG);
            if (managerId == null) {
                continue; // not started by our system: we do not know its queues
            }
            int clients = parseClients(tagValue(instance, CloudNames.ACTIVE_CLIENTS_TAG));
            managers.add(new ManagerInfo(instance.instanceId(), managerId, clients));
        }
        return managers;
    }

    @Override
    public String launchManager(String managerId) {
        CloudNames.checkManagerId(managerId);
        // AWS limit counts ALL instances in the account.
        if (findInstances(null).size() >= CloudNames.MAX_INSTANCES) {
            throw new IllegalStateException("Instance limit (" + CloudNames.MAX_INSTANCES
                    + ") reached, cannot start a manager");
        }

        RunInstancesResponse response = ec2.runInstances(RunInstancesRequest.builder()
                .imageId(amiId)
                .instanceType(instanceType)
                .minCount(1)
                .maxCount(1)
                .iamInstanceProfile(IamInstanceProfileSpecification.builder()
                        .name(instanceProfile).build())
                .userData(Base64.getEncoder().encodeToString(
                        userDataFor.apply(managerId).getBytes(StandardCharsets.UTF_8)))
                // when the manager shuts itself down, the machine is deleted (no cost)
                .instanceInitiatedShutdownBehavior(ShutdownBehavior.TERMINATE)
                .tagSpecifications(TagSpecification.builder()
                        .resourceType(ResourceType.INSTANCE)
                        .tags(Tag.builder().key(CloudNames.ROLE_TAG).value(CloudNames.MANAGER_ROLE).build(),
                              Tag.builder().key(CloudNames.MANAGER_ID_TAG).value(managerId).build(),
                              Tag.builder().key(CloudNames.ACTIVE_CLIENTS_TAG).value("0").build())
                        .build())
                .build());
        return response.instances().get(0).instanceId();
    }

    // Unknown or broken load -> treat the manager as full (safer to start a new one).
    static int parseClients(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static String tagValue(Instance instance, String key) {
        return instance.tags().stream()
                .filter(t -> key.equals(t.key()))
                .map(Tag::value)
                .findFirst()
                .orElse(null);
    }

    // Instances that are starting or running. role == null means all instances.
    private List<Instance> findInstances(String role) {
        List<Filter> filters = new ArrayList<>();
        filters.add(Filter.builder().name("instance-state-name").values("pending", "running").build());
        if (role != null) {
            filters.add(Filter.builder().name("tag:" + CloudNames.ROLE_TAG).values(role).build());
        }

        List<Instance> found = new ArrayList<>();
        String token = null;
        do {
            DescribeInstancesResponse page = ec2.describeInstances(DescribeInstancesRequest.builder()
                    .filters(filters)
                    .nextToken(token)
                    .build());
            for (Reservation reservation : page.reservations()) {
                found.addAll(reservation.instances());
            }
            token = page.nextToken();
        } while (token != null);
        return found;
    }
}