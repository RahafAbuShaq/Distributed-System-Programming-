package hw1;

import java.util.regex.Pattern;

// User Data scripts for the EC2 machines (bash; the launchers send them base64-encoded).
// They hold only names (bucket, AMI, region...), never credentials: the machine gets
// temporary credentials from its IAM role (LabInstanceProfile).
public final class BootScripts {

    private BootScripts() {
    }

    static final String APP_DIR = "/opt/ocr";

    // Values go into a shell script: allow only plain characters (no ; $ ` spaces quotes).
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9+=,.@_/-]+");

    public static String managerScript(CloudConfig config, String managerId) {
        return script(config, "hw1.ManagerMain", managerId, "manager");
    }

    public static String workerScript(CloudConfig config, String managerId) {
        return script(config, "hw1.WorkerMain", managerId, "worker");
    }

    // Download the jar, run the node, and switch the machine off when the node ends
    // (also after a crash). ShutdownBehavior=TERMINATE then deletes the machine.
    private static String script(CloudConfig c, String mainClass, String managerId, String log) {
        CloudNames.checkManagerId(managerId);
        String bucket = safe(c.bucket());
        String region = safe(c.region().id());
        return "#!/bin/bash\n"
                + "export OCR_BUCKET=" + bucket + "\n"
                + "export OCR_AMI=" + safe(c.amiId()) + "\n"
                + "export OCR_REGION=" + region + "\n"
                + "export OCR_INSTANCE_TYPE=" + safe(c.instanceType().toString()) + "\n"
                + "export OCR_INSTANCE_PROFILE=" + safe(c.instanceProfile()) + "\n"
                + "export DEBIAN_FRONTEND=noninteractive\n"
                + "apt-get update\n"
                + "apt-get install -y openjdk-21-jdk-headless curl unzip\n"
                + "curl -fSL https://awscli.amazonaws.com/awscli-exe-linux-x86_64.zip -o /tmp/awscliv2.zip\n"
                + "unzip -q /tmp/awscliv2.zip -d /tmp\n"
                + "/tmp/aws/install\n"
                + "mkdir -p " + APP_DIR + " && cd " + APP_DIR + "\n"
                + "aws s3 cp s3://" + bucket + "/" + CloudConfig.JAR_KEY + " app.jar --region " + region + "\n"
                + "java -cp app.jar " + mainClass + " " + managerId + " 2>&1 | tee " + log + ".log /dev/console\n"
                + "aws s3 cp " + log + ".log s3://" + bucket + "/jobs/debug/" + log + "-" + managerId
                + "-$(hostname).log --region " + region + " || true\n"
                + "shutdown -h now\n";
    }

    static String safe(String value) {
        if (value == null || !SAFE.matcher(value).matches()) {
            throw new IllegalArgumentException("Unsafe value for a boot script: " + value);
        }
        return value;
    }
}
