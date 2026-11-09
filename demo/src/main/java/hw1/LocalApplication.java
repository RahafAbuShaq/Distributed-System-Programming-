package hw1;

import java.nio.file.Files;
import java.nio.file.Path;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

// java -jar ocr-app.jar inputFileName outputFileName manager-clients-n worker-files-n [terminate]
// Credentials: the AWS SDK finds them by itself (your local AWS profile). Never in the code.
public class LocalApplication {

    static final String USAGE = "Usage: java -jar ocr-app.jar inputFileName outputFileName "
            + "manager-clients-n worker-files-n [terminate]";

    record Args(Path input, Path output, int managerClientsN, int workerFilesN, boolean terminate) {}

    static Args parse(String[] args) {
        if (args.length < 4 || args.length > 5) {
            throw new IllegalArgumentException(USAGE);
        }
        if (args.length == 5 && !args[4].equals("terminate")) {
            throw new IllegalArgumentException("The 5th argument can only be 'terminate', got: " + args[4]);
        }
        int managerClientsN = positive(args[2], "manager-clients-n");
        int workerFilesN = positive(args[3], "worker-files-n");
        return new Args(Path.of(args[0]), Path.of(args[1]), managerClientsN, workerFilesN,
                args.length == 5);
    }

    private static int positive(String value, String name) {
        try {
            int n = Integer.parseInt(value);
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        throw new IllegalArgumentException(name + " must be a whole number >= 1, got: " + value);
    }

    public static void main(String[] argv) throws Exception {
        Args args;
        CloudConfig config;
        try {
            args = parse(argv);
            config = CloudConfig.fromEnvironment();
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(2);
            return;
        }
        if (!Files.isRegularFile(args.input())) {
            System.err.println("Input file not found: " + args.input());
            System.exit(2);
        }

        long start = System.currentTimeMillis();
        Region region = config.region();
        try (SqsClient sqs = SqsClient.builder().region(region).build();
             S3Client s3 = S3Client.builder().region(region).build();
             Ec2Client ec2 = Ec2Client.builder().region(region).build()) {

            CloudClient client = new CloudClient(
                    new SqsQueueService(sqs),
                    new S3StorageService(s3, config.bucket()),
                    new Ec2ManagerLocator(ec2, config.amiId(), config.instanceType(),
                            config.instanceProfile(),
                            managerId -> BootScripts.managerScript(config, managerId)));

            client.run(args.input(), args.output(), args.managerClientsN(), args.workerFilesN(),
                    args.terminate());
        }
        long seconds = (System.currentTimeMillis() - start) / 1000;
        System.out.println("HTML created: " + args.output().toAbsolutePath()
                + " (took " + seconds + " seconds)");
    }
}