package hw1;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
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
import software.amazon.awssdk.services.ec2.model.ShutdownBehavior;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TagSpecification;
import software.amazon.awssdk.services.ec2.model.TerminateInstancesRequest;

// WorkerLauncher on real EC2. Workers are found by the tag Role=ocr-worker.
public class Ec2WorkerLauncher implements WorkerLauncher {

    private final Ec2Client ec2;
    private final String amiId;
    private final InstanceType instanceType;
    private final String instanceProfile;
    private final String userDataScript;

    // instanceProfile: an existing IAM instance profile (AWS Academy: "LabInstanceProfile").
    // The machines get temporary credentials from it; no keys are sent to them.
    public Ec2WorkerLauncher(Ec2Client ec2, String amiId, InstanceType instanceType,
            String instanceProfile, String userDataScript) {
        this.ec2 = ec2;
        this.amiId = amiId;
        this.instanceType = instanceType;
        this.instanceProfile = instanceProfile;
        this.userDataScript = userDataScript;
    }

    @Override
    public int runningWorkers() {
        return findInstances(CloudNames.WORKER_ROLE).size();
    }

    @Override
    public void startWorkers(int count) {
        if (count < 1) {
            return;
        }
        // AWS limit counts ALL instances in the account, not only ours.
        int free = CloudNames.MAX_INSTANCES - findInstances(null).size();
        int toStart = Math.min(count, free);
        if (toStart < 1) {
            System.err.println("Instance limit reached, no new workers started");
            return;
        }

        ec2.runInstances(RunInstancesRequest.builder()
                .imageId(amiId)
                .instanceType(instanceType)
                .minCount(toStart)
                .maxCount(toStart)
                .iamInstanceProfile(IamInstanceProfileSpecification.builder()
                        .name(instanceProfile).build())
                .userData(Base64.getEncoder().encodeToString(
                        userDataScript.getBytes(StandardCharsets.UTF_8)))
                // if the worker shuts itself down, the machine is deleted (no cost)
                .instanceInitiatedShutdownBehavior(ShutdownBehavior.TERMINATE)
                .tagSpecifications(TagSpecification.builder()
                        .resourceType(ResourceType.INSTANCE)
                        .tags(Tag.builder()
                                .key(CloudNames.ROLE_TAG)
                                .value(CloudNames.WORKER_ROLE)
                                .build())
                        .build())
                .build());
    }

    @Override
    public void terminateAllWorkers() {
        List<String> ids = findInstances(CloudNames.WORKER_ROLE);
        if (!ids.isEmpty()) {
            ec2.terminateInstances(TerminateInstancesRequest.builder().instanceIds(ids).build());
        }
    }

    // Ids of instances that are starting or running. role == null means all instances.
    List<String> findInstances(String role) {
        List<Filter> filters = new ArrayList<>();
        filters.add(Filter.builder().name("instance-state-name").values("pending", "running").build());
        if (role != null) {
            filters.add(Filter.builder().name("tag:" + CloudNames.ROLE_TAG).values(role).build());
        }

        List<String> ids = new ArrayList<>();
        String token = null;
        do {
            DescribeInstancesResponse page = ec2.describeInstances(DescribeInstancesRequest.builder()
                    .filters(filters)
                    .nextToken(token)
                    .build());
            for (Reservation reservation : page.reservations()) {
                for (Instance instance : reservation.instances()) {
                    ids.add(instance.instanceId());
                }
            }
            token = page.nextToken();
        } while (token != null);
        return ids;
    }
}