package hw1;

import java.util.Map;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.model.InstanceType;

// Cloud settings, read from environment variables (never written in the code).
// No secrets here: credentials come from the AWS profile (local) or the IAM role (EC2).
public record CloudConfig(String bucket, String amiId, Region region,
        InstanceType instanceType, String instanceProfile) {

    // Where the application jar is stored in the bucket (EC2 machines download it).
    public static final String JAR_KEY = "app/ocr-app.jar";

    public CloudConfig {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("OCR_BUCKET is missing");
        }
        if (amiId == null || amiId.isBlank()) {
            throw new IllegalArgumentException("OCR_AMI is missing");
        }
        if (instanceType == null || instanceType == InstanceType.UNKNOWN_TO_SDK_VERSION) {
            throw new IllegalArgumentException("OCR_INSTANCE_TYPE is not a valid EC2 type");
        }
        if (instanceProfile == null || instanceProfile.isBlank()) {
            throw new IllegalArgumentException("OCR_INSTANCE_PROFILE is missing");
        }
    }

    public static CloudConfig fromEnvironment() {
        return fromMap(System.getenv());
    }

    // Tests pass their own map instead of the real environment.
    static CloudConfig fromMap(Map<String, String> env) {
        return new CloudConfig(
                env.get("OCR_BUCKET"),
                env.get("OCR_AMI"),
                Region.of(env.getOrDefault("OCR_REGION", "us-east-1")),
                InstanceType.fromValue(env.getOrDefault("OCR_INSTANCE_TYPE", "t2.micro")),
                env.getOrDefault("OCR_INSTANCE_PROFILE", "LabInstanceProfile"));
    }
}