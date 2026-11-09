package hw1;

import software.amazon.awssdk.services.sqs.SqsClient;

// Runs on a worker's EC2 machine, started by its User Data script:
//   java -cp app.jar hw1.WorkerMain <managerId>
// Works on its own manager's tasks queue until the manager terminates the machine.
public class WorkerMain {

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("Usage: java -cp app.jar hw1.WorkerMain <managerId>");
            System.exit(2);
        }
        String managerId = CloudNames.checkManagerId(args[0]);
        CloudConfig config = CloudConfig.fromEnvironment();

        try (SqsClient sqs = SqsClient.builder().region(config.region()).build()) {
            QueueService queues = new SqsQueueService(sqs);
            String tasks = queues.findQueue(CloudNames.managerTasksQueue(managerId));
            String results = queues.findQueue(CloudNames.managerResultsQueue(managerId));
            if (tasks == null || results == null) {
                System.err.println("Queues of manager " + managerId + " do not exist (finished?)");
                return; // the script then shuts this machine down
            }

            Worker worker = new Worker(); // loads Tesseract once
            System.out.println("Worker of manager " + managerId + " is running");
            new WorkerNode(queues, tasks, results, worker::processImage).run();
        }
    }
}