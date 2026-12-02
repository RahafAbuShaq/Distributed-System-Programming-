package hw1;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

// Runs on the manager's EC2 machine, started by its User Data script:
//   java -cp app.jar hw1.ManagerMain <managerId>
// When it returns, the script shuts the machine down (ShutdownBehavior=TERMINATE deletes it).
public class ManagerMain {

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("Usage: java -cp app.jar hw1.ManagerMain <managerId>");
            System.exit(2);
        }
        String managerId = CloudNames.checkManagerId(args[0]);
        CloudConfig config = CloudConfig.fromEnvironment();
        Region region = config.region();

        try (SqsClient sqs = SqsClient.builder().region(region).build();
             S3Client s3 = S3Client.builder().region(region).build();
             Ec2Client ec2 = Ec2Client.builder().region(region).build()) {

            QueueService queues = new SqsQueueService(sqs);
            // The client may have created the requests queue already; creating it again returns it.
            String requests = queues.createQueue(CloudNames.managerRequestsQueue(managerId),
                    CloudNames.REQUESTS_VISIBILITY_SECONDS);
            String tasks = queues.createQueue(CloudNames.managerTasksQueue(managerId),
                    CloudNames.TASKS_VISIBILITY_SECONDS);
            String results = queues.createQueue(CloudNames.managerResultsQueue(managerId),
                    CloudNames.RESULTS_VISIBILITY_SECONDS);

            String instanceId = findOwnInstanceId(ec2, managerId, 10, 3000);
            WorkerLauncher launcher = new Ec2WorkerLauncher(ec2, managerId, config.amiId(),
                    config.instanceType(), config.instanceProfile(),
                    BootScripts.workerScript(config, managerId));

            ManagerNode node = new ManagerNode(queues, new S3StorageService(s3, config.bucket()),
                    launcher, new Ec2LoadReporter(ec2, instanceId), requests, tasks, results);
            System.out.println("Manager " + managerId + " on " + instanceId + " is running");
            try {
                node.run();
            } catch (Throwable e) {
                // Unexpected end: do not leave our workers running (and costing money).
                System.err.println("Manager stopped unexpectedly: " + e);
                try {
                    launcher.terminateAllWorkers();
                } catch (RuntimeException ignored) {
                    // best effort
                }
                throw e;
            }
        }
        System.out.println("Manager " + managerId + " finished");
    }

    // Our own instance, found by our tags (Role=ocr-manager, ManagerId=<id>).
    // Tags can take a few seconds to appear after launch, so try a few times.
    static String findOwnInstanceId(Ec2Client ec2, String managerId, int attempts, long pauseMillis)
            throws InterruptedException {
        for (int i = 1; i <= attempts; i++) {
            DescribeInstancesResponse response = ec2.describeInstances(DescribeInstancesRequest.builder()
                    .filters(
                            Filter.builder().name("instance-state-name").values("pending", "running").build(),
                            Filter.builder().name("tag:" + CloudNames.ROLE_TAG)
                                    .values(CloudNames.MANAGER_ROLE).build(),
                            Filter.builder().name("tag:" + CloudNames.MANAGER_ID_TAG)
                                    .values(managerId).build())
                    .build());
            for (Reservation reservation : response.reservations()) {
                for (Instance instance : reservation.instances()) {
                    return instance.instanceId();
                }
            }
            Thread.sleep(pauseMillis);
        }
        throw new IllegalStateException("Cannot find my own instance (manager " + managerId + ")");
    }
}