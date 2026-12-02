package hw1;

import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.CreateTagsRequest;
import software.amazon.awssdk.services.ec2.model.Tag;

// LoadReporter on real EC2: writes ActiveClients=<count> on the manager's own instance.
// A local application reads this tag to decide if the manager is "available"
// (serving fewer than manager-clients-n clients). Writing the same tag again replaces it.
public class Ec2LoadReporter implements LoadReporter {

    private final Ec2Client ec2;
    private final String instanceId;

    public Ec2LoadReporter(Ec2Client ec2, String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("Manager instance id is missing");
        }
        this.ec2 = ec2;
        this.instanceId = instanceId;
    }

    @Override
    public void reportActiveClients(int count) {
        ec2.createTags(CreateTagsRequest.builder()
                .resources(instanceId)
                .tags(Tag.builder()
                        .key(CloudNames.ACTIVE_CLIENTS_TAG)
                        .value(String.valueOf(count))
                        .build())
                .build());
    }
}