package hw1;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;

public class WorkerDemo {

    public static void main(String[] args) throws Exception {

        ////CHECKING THE WORKER CLASS
        // //String imageUrl = "http://ct.mob0.com/Fonts/CharacterMap/ocraextended.png";
        // String imageUrl = "http://www.columbiamt.com/CMT-Marking-Stamps/images/OCR-A-Font.gif";
        // Worker worker = new Worker();
        // ObjectMapper mapper = new ObjectMapper();

        // WorkerResult result
        //         = worker.processImage("demo-job", "task-1", imageUrl);

        // System.out.println(mapper.writeValueAsString(result));

        //----------------------------
        //CHECKING THE WORKER CLASS WITH WORKERTASK-MANAGER 1:1
        // List<String> imageUrls = List.of(
        //         "http://ct.mob0.com/Fonts/CharacterMap/ocraextended.png",
        //         "http://www.columbiamt.com/CMT-Marking-Stamps/images/OCR-A-Font.gif"
        // );

        // Manager manager = new Manager();
        // List<WorkerTask> tasks = manager.createTasks("demo-job", imageUrls);

        // Worker worker = new Worker();
        // ObjectMapper mapper = new ObjectMapper();

        // for (WorkerTask task : tasks) {
        //     WorkerResult result = worker.processImage(task);
        //     System.out.println(mapper.writeValueAsString(result));
        // }


        //checking concuruuncy with multiple workers 
        List<String> firstJobUrls = List.of(
                "http://ct.mob0.com/Fonts/CharacterMap/ocraextended.png",
                "http://www.columbiamt.com/CMT-Marking-Stamps/images/OCR-A-Font.gif"
        );

        List<String> secondJobUrls = List.of(
                "http://ct.mob0.com/Fonts/CharacterMap/ocraextended.png"
        );

        Manager manager = new Manager();
        ObjectMapper mapper = new ObjectMapper();

        try (LocalWorkerRunner workers = new LocalWorkerRunner(manager, 2)) {
            manager.submitJob("job-1", firstJobUrls);
            manager.submitJob("job-2", secondJobUrls);

            manager.awaitJob("job-1");
            manager.awaitJob("job-2");

            manager.writeSummary("job-1", Path.of("job-1-summary.json"));
            manager.writeSummary("job-2", Path.of("job-2-summary.json"));

            for (WorkerResult result : manager.getResults("job-1")) {
                System.out.println(mapper.writeValueAsString(result));
            }

            for (WorkerResult result : manager.getResults("job-2")) {
                System.out.println(mapper.writeValueAsString(result));
            }

            HtmlGenerator htmlGenerator = new HtmlGenerator();

            htmlGenerator.createHtml(
                    Path.of("job-1-summary.json"),
                    Path.of("job-1.html")
            );

            htmlGenerator.createHtml(
                    Path.of("job-2-summary.json"),
                    Path.of("job-2.html")
            );
        }
    }
}
