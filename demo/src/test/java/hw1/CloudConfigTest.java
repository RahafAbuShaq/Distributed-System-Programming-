package hw1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.model.InstanceType;

// CloudConfig reads a map here, never the real environment, and never touches AWS.
public class CloudConfigTest {

    // Only the two required settings; everything else uses defaults.
    private static Map<String, String> required() {
        Map<String, String> env = new HashMap<>();
        env.put("OCR_BUCKET", "test-bucket");
        env.put("OCR_AMI", "ami-12345678");
        return env;
    }

    @Test
    public void defaultsAreUsedWhenOptionalSettingsAreMissing() {
        CloudConfig config = CloudConfig.fromMap(required());

        assertEquals("test-bucket", config.bucket());
        assertEquals("ami-12345678", config.amiId());
        assertEquals(Region.US_EAST_1, config.region());
        assertEquals(InstanceType.T2_MICRO, config.instanceType());
        assertEquals("LabInstanceProfile", config.instanceProfile());
    }

    @Test
    public void givenValuesOverrideDefaults() {
        Map<String, String> env = required();
        env.put("OCR_REGION", "us-west-2");
        env.put("OCR_INSTANCE_TYPE", "t3.small");
        env.put("OCR_INSTANCE_PROFILE", "OtherProfile");

        CloudConfig config = CloudConfig.fromMap(env);

        assertEquals(Region.US_WEST_2, config.region());
        assertEquals(InstanceType.T3_SMALL, config.instanceType());
        assertEquals("OtherProfile", config.instanceProfile());
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingBucketIsRejected() {
        Map<String, String> env = required();
        env.remove("OCR_BUCKET");
        CloudConfig.fromMap(env);
    }

    @Test(expected = IllegalArgumentException.class)
    public void blankBucketIsRejected() {
        Map<String, String> env = required();
        env.put("OCR_BUCKET", "   ");
        CloudConfig.fromMap(env);
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingAmiIsRejected() {
        Map<String, String> env = required();
        env.remove("OCR_AMI");
        CloudConfig.fromMap(env);
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownInstanceTypeIsRejected() {
        Map<String, String> env = required();
        env.put("OCR_INSTANCE_TYPE", "t2.nonexistent");
        CloudConfig.fromMap(env);
    }

    @Test
    public void jarIsKeptInItsOwnFolderInTheBucket() {
        assertTrue(CloudConfig.JAR_KEY.startsWith("app/"));
        assertTrue(CloudConfig.JAR_KEY.endsWith(".jar"));
    }
}