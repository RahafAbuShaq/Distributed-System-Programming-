package hw1;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;

import javax.imageio.ImageIO;

//the worker gets a url image -> recognized by the ocr service -> returns the text
public class Worker {

    private final OcrService ocrService = new OcrService();

    public Worker() throws IOException {
    }

    //saves it temp in a png -> process -> delete temp
    public WorkerResult processImage(
            String jobId, String taskId, String imageUrl) {

        File tempImage = null;

        try {
              BufferedImage image = ImageIO.read(URI.create(imageUrl).toURL());
            if (image == null) {
                throw new IOException("URL did not return a supported image");
            }

            tempImage = File.createTempFile("dsp-image-", ".png");

            if (!ImageIO.write(image, "png", tempImage)) {
                throw new IOException("Could not save image as PNG");
            }

            String text = ocrService.recognize(tempImage);
            return WorkerResult.success(jobId, taskId, imageUrl, text);

        } catch (Exception e) {
            String error = e.getClass().getSimpleName();
            if (e.getMessage() != null && !e.getMessage().isBlank()) {
                error += ": " + e.getMessage();
            }
            if (error.length() > 200) {
                error = error.substring(0, 197) + "...";
            }

            return WorkerResult.failure(jobId, taskId, imageUrl, error);

        } finally {
            if (tempImage != null) {
                try {
                    Files.deleteIfExists(tempImage.toPath());
                } catch (IOException e) {
                    System.err.println("Could not delete temporary image.");
                }
            }
        }
    }

    public WorkerResult processImage(WorkerTask task) {
        return processImage(task.jobId(), task.taskId(), task.imageUrl());
    }

}
