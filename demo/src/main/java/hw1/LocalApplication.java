package hw1;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Hello world!
 *
 */
public class LocalApplication {

    public static void main(String[] args) throws Exception {
        //System.out.println("Hello World!");

        //hardcoded paths - must change it later as required in the assignment
        Path inputFile = Path.of("../input-example.txt");
        Path outputHtml = Path.of("output.html");
        Path summaryFile = Path.of("summary.json");
        int workerFilesN = 2;

        List<String> imageUrls = Files.readAllLines(inputFile)
                .stream()
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .toList();

        if (imageUrls.isEmpty()) {
            throw new IllegalArgumentException("input.txt has no image URLs");
        }

        int workerCount = Math.min(
                19,
                Math.max(1, (imageUrls.size() + workerFilesN - 1) / workerFilesN)
        );

        String jobId = "local-job-" + System.currentTimeMillis();
        Manager manager = new Manager();

        try (LocalWorkerRunner workers
                = new LocalWorkerRunner(manager, workerCount)) {
            manager.submitJob(jobId, imageUrls);
            manager.awaitJob(jobId);
            manager.writeSummary(jobId, summaryFile);

            new HtmlGenerator().createHtml(summaryFile, outputHtml);
        }

        System.out.println("HTML created: " + outputHtml.toAbsolutePath());
    }
}
