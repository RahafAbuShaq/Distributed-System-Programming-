package hw1;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class LocalApplication {

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 5) {
            System.err.println("Usage: java -jar yourjar.jar inputFileName outputFileName manager-clients-n worker-files-n [terminate]");
            System.exit(2);
        }

        Path inputFile = Path.of(args[0]);
        Path outputHtml = Path.of(args[1]);
        int managerClientsN = Integer.parseInt(args[2]);
        int workerFilesN = Integer.parseInt(args[3]);
        boolean terminate = args.length == 5 && args[4].equals("terminate");

        Path summaryFile = Path.of(args[1] + ".summary.json");

        List<String> imageUrls = Files.readAllLines(inputFile)
                .stream()
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .toList();

        if (imageUrls.isEmpty()) {
            throw new IllegalArgumentException("Input file has no image URLs");
        }

        int workerCount = Math.min(18, (imageUrls.size() + workerFilesN - 1) / workerFilesN);

        String jobId = "local-job-" + System.currentTimeMillis();
        Manager manager = new Manager();

        try (LocalWorkerRunner workers = new LocalWorkerRunner(manager, workerCount)) {
            manager.submitJob(jobId, imageUrls);
            manager.awaitJob(jobId);
            manager.writeSummary(jobId, summaryFile);
            new HtmlGenerator().createHtml(summaryFile, outputHtml);
        }

        System.out.println("HTML created: " + outputHtml.toAbsolutePath());
    }
}