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

        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>OCR Results</title>
                  <style>
                    body {
                      font-family: Arial, sans-serif;
                      line-height: 1.5;
                      max-width: 900px;
                      margin: 32px auto;
                      padding: 0 20px;
                      color: #222;
                    }
                    h1 { margin-bottom: 24px; }
                    .result {
                      margin: 0 0 24px;
                      padding: 16px;
                      border-bottom: 1px solid #ddd;
                      overflow-wrap: anywhere;
                    }
                    img {
                      max-width: 400px;
                      max-height: 300px;
                      object-fit: contain;
                      object-position: left;
                    }
                    pre {
                      white-space: pre-wrap;
                      font: inherit;
                      margin: 8px 0 0;
                    }
                    .error { color: #9b1c1c; }
                  </style>
                </head>
                <body>
                <h1>OCR Results</h1>
                """);

        for (WorkerResult result : results) {
            String url = result.imageUrl() == null ? "" : result.imageUrl();
            String escapedUrl = escapeHtml(url);

            html.append("<p class=\"result\">");

            if ("SUCCESS".equalsIgnoreCase(result.status())) {
                html.append("<a href=\"")
                        .append(escapedUrl)
                        .append("\" target=\"_blank\" rel=\"noopener noreferrer\">")
                        .append("<img src=\"")
                        .append(escapedUrl)
                        .append("\" alt=\"Original image\">")
                        .append("</a><br>");

                html.append("<pre>")
                        .append(escapeHtml(result.text()))
                        .append("</pre>");
            } else {
                html.append("<span class=\"error\"><a href=\"")
                        .append(escapedUrl)
                        .append("\" target=\"_blank\" rel=\"noopener noreferrer\">")
                        .append(escapedUrl)
                        .append("</a> ")
                        .append(escapeHtml(result.error()))
                        .append("</span>");
            }

            html.append("</p>\n");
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
