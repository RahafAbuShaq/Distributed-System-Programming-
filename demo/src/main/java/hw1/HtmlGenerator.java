package hw1;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class HtmlGenerator {

    public void createHtml(Path summaryFile, Path htmlFile) throws IOException {
        ObjectMapper mapper = new ObjectMapper();

        List<WorkerResult> results = mapper.readValue(
                summaryFile.toFile(),
                new TypeReference<List<WorkerResult>>() {
        }
        );

        StringBuilder html = new StringBuilder();
        html.append("""
                <!doctype html>
                <html>
                <head><meta charset="UTF-8"><title>OCR Results</title></head>
                <body><h1>OCR Results</h1>
                """);

        for (WorkerResult result : results) {
            String url = escapeHtml(result.imageUrl());

            if ("SUCCESS".equals(result.status())) {
                html.append("<p><a href=\"").append(url).append("\">")
                        .append("<img src=\"").append(url)
                        .append("\" alt=\"Original image\" style=\"max-width:400px\">")
                        .append("</a></p><pre>")
                        .append(escapeHtml(result.text()))
                        .append("</pre>");
            } else {
                          html.append("<p><a href=\"").append(url)
                        .append("\">").append(url).append("</a> ")
                        .append(escapeHtml(result.error()))
                        .append("</p>");
            }
        }

        html.append("</body></html>");

        Files.writeString(htmlFile, html.toString(), StandardCharsets.UTF_8);
    }

    private String escapeHtml(String text) {
        if (text == null) {
            return "";
        }

        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
