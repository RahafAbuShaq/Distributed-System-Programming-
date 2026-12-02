package hw1;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import javax.imageio.ImageIO;

// One image: download (with limits) -> OCR -> text, or a short error description.
public class Worker {

    private final OcrService ocrService = new OcrService();
    private final ImageDownloader downloader = new ImageDownloader();

    public Worker() throws IOException {
    }

    // saves it as a temp png -> OCR -> deletes the temp file
    public WorkerResult processImage(String jobId, String taskId, String imageUrl) {
        File tempImage = null;
        try {
            ImageDownloader.DownloadResponse response = downloader.downloadResponse(imageUrl);
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(response.bytes()));
            if (image == null) {
                throw new IOException("URL did not return a supported image (" + response.responseDetails() + ")");
            }

            tempImage = File.createTempFile("dsp-image-", ".png");
            if (!ImageIO.write(image, "png", tempImage)) {
                throw new IOException("Could not save image as PNG");
            }

            String text = ocrService.recognize(tempImage);
            return WorkerResult.success(jobId, taskId, imageUrl, text);

        } catch (Exception | Error e) { // Error too: e.g. a huge image -> OutOfMemoryError
            return WorkerResult.failure(jobId, taskId, imageUrl, shortDescription(e));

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

    // "<a short description of the exception>" (PDF), at most 200 characters
    static String shortDescription(Throwable e) {
        String error = e.getClass().getSimpleName();
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            error += ": " + e.getMessage();
        }
        return error.length() > 200 ? error.substring(0, 197) + "..." : error;
    }
}
