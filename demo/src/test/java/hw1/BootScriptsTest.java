package hw1;

import static org.junit.Assert.*;

import org.junit.Test;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.model.InstanceType;

public class BootScriptsTest {

    private final CloudConfig config = new CloudConfig("my-bucket", "ami-123",
            Region.US_EAST_1, InstanceType.T2_MICRO, "LabInstanceProfile");

    @Test
    public void managerScriptDownloadsJarRunsManagerAndShutsDown() {
        String s = BootScripts.managerScript(config, "m1");

        assertTrue(s.startsWith("#!/bin/bash\n"));
        assertTrue(s.contains("aws s3 cp s3://my-bucket/app/ocr-app.jar app.jar --region us-east-1"));
        assertTrue(s.contains("java -cp app.jar hw1.ManagerMain m1"));
        assertTrue(s.trim().endsWith("shutdown -h now"));
    }

    @Test
    public void workerScriptRunsWorkerOfThatManager() {
        String s = BootScripts.workerScript(config, "m1");
        assertTrue(s.contains("java -cp app.jar hw1.WorkerMain m1"));
    }

    @Test
    public void settingsArePassedOnToTheMachine() {
        String s = BootScripts.managerScript(config, "m1");

        assertTrue(s.contains("export OCR_BUCKET=my-bucket"));
        assertTrue(s.contains("export OCR_AMI=ami-123"));
        assertTrue(s.contains("export OCR_INSTANCE_TYPE=t2.micro"));
        assertTrue(s.contains("export OCR_INSTANCE_PROFILE=LabInstanceProfile"));
    }

    @Test
    public void scriptHasNoCredentials() {
        String s = BootScripts.managerScript(config, "m1").toLowerCase();

        assertFalse(s.contains("aws_access_key"));
        assertFalse(s.contains("aws_secret"));
        assertFalse(s.contains("session_token"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void unsafeValueCannotGetIntoTheScript() {
        CloudConfig evil = new CloudConfig("b; rm -rf /", "ami-123",
                Region.US_EAST_1, InstanceType.T2_MICRO, "LabInstanceProfile");
        BootScripts.managerScript(evil, "m1");
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidManagerIdIsRejected() {
        BootScripts.workerScript(config, "bad id");
    }
}