package hw1;

import static org.junit.Assert.*;

import org.junit.Test;
import software.amazon.awssdk.services.ec2.model.Tag;

public class ManagerMainTest {

    private final Ec2ManagerLocatorTest.FakeEc2 fake = new Ec2ManagerLocatorTest.FakeEc2();

    private static Tag tag(String key, String value) {
        return Tag.builder().key(key).value(value).build();
    }

    @Test
    public void managerFindsItsOwnInstanceByTags() throws Exception {
        fake.add("running", tag(CloudNames.ROLE_TAG, CloudNames.MANAGER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, "other"));
        String mine = fake.add("pending", tag(CloudNames.ROLE_TAG, CloudNames.MANAGER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, "m1")).instanceId();

        assertEquals(mine, ManagerMain.findOwnInstanceId(fake, "m1", 1, 0));
    }

    @Test
    public void aWorkerOfTheSameManagerIsNotMistakenForIt() throws Exception {
        fake.add("running", tag(CloudNames.ROLE_TAG, CloudNames.WORKER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, "m1"));
        String mine = fake.add("running", tag(CloudNames.ROLE_TAG, CloudNames.MANAGER_ROLE),
                tag(CloudNames.MANAGER_ID_TAG, "m1")).instanceId();

        assertEquals(mine, ManagerMain.findOwnInstanceId(fake, "m1", 1, 0));
    }

    @Test(expected = IllegalStateException.class)
    public void notFoundAfterAllAttemptsIsAClearError() throws Exception {
        ManagerMain.findOwnInstanceId(fake, "m1", 3, 0);
    }
}