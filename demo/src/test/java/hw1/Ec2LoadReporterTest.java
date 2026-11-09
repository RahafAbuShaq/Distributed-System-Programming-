package hw1;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.CreateTagsRequest;
import software.amazon.awssdk.services.ec2.model.CreateTagsResponse;
import software.amazon.awssdk.services.ec2.model.Tag;

public class Ec2LoadReporterTest {

    // Records tag requests instead of calling AWS.
    static class FakeEc2 implements Ec2Client {
        final List<CreateTagsRequest> calls = new ArrayList<>();

        @Override
        public CreateTagsResponse createTags(CreateTagsRequest r) {
            calls.add(r);
            return CreateTagsResponse.builder().build();
        }

        @Override
        public String serviceName() {
            return "ec2";
        }

        @Override
        public void close() {
        }
    }

    private final FakeEc2 fake = new FakeEc2();

    @Test
    public void writesActiveClientsTagOnTheManagerItself() {
        new Ec2LoadReporter(fake, "i-manager").reportActiveClients(3);

        CreateTagsRequest r = fake.calls.get(0);
        assertEquals(List.of("i-manager"), r.resources());
        Tag tag = r.tags().get(0);
        assertEquals(CloudNames.ACTIVE_CLIENTS_TAG, tag.key());
        assertEquals("3", tag.value());
    }

    @Test
    public void everyChangeIsPublished() {
        Ec2LoadReporter reporter = new Ec2LoadReporter(fake, "i-manager");
        reporter.reportActiveClients(1);
        reporter.reportActiveClients(0);

        assertEquals(2, fake.calls.size());
        assertEquals("0", fake.calls.get(1).tags().get(0).value());
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingInstanceIdIsRejected() {
        new Ec2LoadReporter(fake, " ");
    }
}