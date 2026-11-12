// package hw1;

// import java.awt.Color;
// import java.awt.Graphics2D;
// import java.awt.RenderingHints;
// import java.awt.image.BufferedImage;
// import java.io.ByteArrayInputStream;
// import java.io.File;
// import java.net.URI;
// import java.net.http.HttpClient;
// import java.net.http.HttpRequest;
// import java.net.http.HttpResponse;
// import java.nio.file.Files;
// import java.nio.file.Path;
// import java.time.Duration;
// import java.util.ArrayList;
// import java.util.List;

// import javax.imageio.ImageIO;

// import com.fasterxml.jackson.databind.ObjectMapper;

// import net.sourceforge.tess4j.Tesseract;
// import net.sourceforge.tess4j.ITessAPI;
// import net.sourceforge.tess4j.util.LoadLibs;

// public class OcrLocalTest {

//     public static void main(String[] args) throws Exception {
//         String imageUrl
//                 = "http://ct.mob0.com/Fonts/CharacterMap/ocraextended.png";

//         Path preparedImage = Files.createTempFile("ocr-prepared-", ".png");
//         Path summaryFile = Files.createTempFile("ocr-local-summary-", ".json");

//         try {
//             HttpClient client = HttpClient.newBuilder()
//                     .followRedirects(HttpClient.Redirect.NORMAL)
//                     .connectTimeout(Duration.ofSeconds(20))
//                     .build();

//             HttpRequest request = HttpRequest.newBuilder()
//                     .uri(URI.create(imageUrl))
//                     .timeout(Duration.ofSeconds(60))
//                     .build();

//             HttpResponse<byte[]> response = client.send(
//                     request,
//                     HttpResponse.BodyHandlers.ofByteArray()
//             );

//             if (response.statusCode() != 200) {
//                 throw new RuntimeException(
//                         "Image download failed: HTTP " + response.statusCode()
//                 );
//             }

//             BufferedImage original = ImageIO.read(
//                     new ByteArrayInputStream(response.body())
//             );

//             if (original == null) {
//                 throw new RuntimeException(
//                         "The downloaded file is not a readable image"
//                 );
//             }

//             // Flatten transparency on white before enlarging; give edge glyphs
//             // a margin so Tesseract does not treat them as image boundaries.
//             int scale = 2;
//             int margin = 32;
//             BufferedImage prepared = new BufferedImage(
//                     original.getWidth() * scale + 2 * margin,
//                     original.getHeight() * scale + 2 * margin,
//                     BufferedImage.TYPE_BYTE_GRAY
//             );

//             Graphics2D graphics = prepared.createGraphics();
//             try {
//                 graphics.setColor(Color.WHITE);
//                 graphics.fillRect(0, 0, prepared.getWidth(), prepared.getHeight());
//                 graphics.setRenderingHint(
//                         RenderingHints.KEY_INTERPOLATION,
//                         RenderingHints.VALUE_INTERPOLATION_BICUBIC
//                 );
//                 graphics.drawImage(
//                         original,
//                         margin,
//                         margin,
//                         original.getWidth() * scale,
//                         original.getHeight() * scale,
//                         null
//                 );
//             } finally {
//                 graphics.dispose();
//             }

//             if (!ImageIO.write(prepared, "png", preparedImage.toFile())) {
//                 throw new RuntimeException(
//                         "Could not save the preprocessed image"
//                 );
//             }

//             // Run Tess4J from the Maven dependency.
//             Tesseract ocr = new Tesseract();
//             File tessdata = LoadLibs.extractTessResources("tessdata");
//             ocr.setDatapath(tessdata.getAbsolutePath());
//             ocr.setLanguage("eng");
//             // The dependency's English model contains LSTM data only.
//             ocr.setOcrEngineMode(ITessAPI.TessOcrEngineMode.OEM_LSTM_ONLY);
//             ocr.setPageSegMode(ITessAPI.TessPageSegMode.PSM_RAW_LINE);
//             // A character chart is not prose: dictionary corrections can change
//             // isolated digits and punctuation into plausible English words.
//             ocr.setVariable("load_system_dawg", "0");
//             ocr.setVariable("load_freq_dawg", "0");
//             ocr.setVariable("user_defined_dpi", "300");
//             ocr.setVariable("preserve_interword_spaces", "1");

//             List<BufferedImage> chartRows = splitRows(prepared, scale);
//             if (chartRows.size() != 6) {
//                 throw new IllegalStateException("Expected six image rows; found " + chartRows.size());
//             }
//             StringBuilder recognizedRows = new StringBuilder();
//             for (int rowIndex = 0; rowIndex < chartRows.size(); rowIndex++) {
//                 // This sample has two uppercase rows, two lowercase rows, a
//                 // digit row and a punctuation row. Only character CLASSES are
//                 // constrained; order, counts and recognized text are never supplied.
//                 ocr.setVariable("tessedit_char_whitelist", whitelistForRow(rowIndex));
//                 BufferedImage row = chartRows.get(rowIndex);
//                 if (rowIndex == 5) {
//                     // Raw-line OCR on individual punctuation glyphs avoids
//                     // merging neighbors. Smaller glyphs worked better for this font.
//                     List<BufferedImage> glyphs = splitGlyphs(row, 10);
//                     for (int i = 0; i < glyphs.size(); i++) {
//                         BufferedImage glyph = halfSize(glyphs.get(i));
//                         String text = ocr.doOCR(glyph).strip();
//                         System.out.println("Symbol " + (i + 1) + " OCR: [" + text + "]");
//                         recognizedRows.append(text);
//                     }
//                 } else {
//                     recognizedRows.append(ocr.doOCR(row).strip());
//                 }
//                 recognizedRows.append('\n');
//             }
//             String recognizedText = recognizedRows.toString();
//             System.out.println("OCR text: [" + recognizedText + "]");
//             // Reuse the project's existing result model and HTML generator.
//             WorkerResult result = WorkerResult.success(
//                     "local-test",
//                     "task-1",
//                     imageUrl,
//                     recognizedText
//             );

//             new ObjectMapper().writeValue(
//                     summaryFile.toFile(),
//                     List.of(result)
//             );

//             Path htmlFile
//                     = Path.of("ocr-local-result.html").toAbsolutePath();

//             new HtmlGenerator().createHtml(summaryFile, htmlFile);

//             System.out.println("HTML saved to: " + htmlFile);

//         } finally {
//             Files.deleteIfExists(preparedImage);
//             Files.deleteIfExists(summaryFile);
//         }
//     }

//     private static String whitelistForRow(int rowIndex) {
//         StringBuilder allowed = new StringBuilder();
//         for (char c = '!'; c <= '~'; c++) {
//             boolean include = rowIndex < 2 ? Character.isUpperCase(c)
//                     : rowIndex < 4 ? Character.isLowerCase(c)
//                     : rowIndex == 4 ? Character.isDigit(c)
//                     : !Character.isLetterOrDigit(c);
//             if (include) allowed.append(c);
//         }
//         return allowed.toString();
//     }

//     private static BufferedImage halfSize(BufferedImage image) {
//         BufferedImage scaled = new BufferedImage(image.getWidth() / 2,
//                 image.getHeight() / 2, BufferedImage.TYPE_BYTE_GRAY);
//         Graphics2D graphics = scaled.createGraphics();
//         try {
//             graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
//                     RenderingHints.VALUE_INTERPOLATION_BICUBIC);
//             graphics.drawImage(image, 0, 0, scaled.getWidth(), scaled.getHeight(), null);
//         } finally {
//             graphics.dispose();
//         }
//         return scaled;
//     }

//     private static List<BufferedImage> splitGlyphs(BufferedImage row, int margin) {
//         List<BufferedImage> glyphs = new ArrayList<>();
//         int start = -1;
//         for (int x = 0; x <= row.getWidth(); x++) {
//             boolean ink = false;
//             if (x < row.getWidth()) {
//                 for (int y = 0; y < row.getHeight(); y++) {
//                     if ((row.getRGB(x, y) & 255) < 160) {
//                         ink = true;
//                         break;
//                     }
//                 }
//             }
//             if (ink && start < 0) start = x;
//             if (!ink && start >= 0) {
//                 BufferedImage glyph = new BufferedImage(x - start + 2 * margin,
//                         row.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
//                 Graphics2D graphics = glyph.createGraphics();
//                 try {
//                     graphics.setColor(Color.WHITE);
//                     graphics.fillRect(0, 0, glyph.getWidth(), glyph.getHeight());
//                     graphics.drawImage(row, margin, 0, margin + x - start,
//                             row.getHeight(), start, 0, x, row.getHeight(), null);
//                 } finally {
//                     graphics.dispose();
//                 }
//                 glyphs.add(glyph);
//                 start = -1;
//             }
//         }
//         return glyphs;
//     }

//     private static List<BufferedImage> splitRows(BufferedImage image, int scale) {
//         List<BufferedImage> rows = new ArrayList<>();
//         int start = -1;
//         int lastInk = -1;
//         // Keep dots and punctuation with their baselines. Only a substantial
//         // blank horizontal band separates rows; no expected text is consulted.
//         int gap = 4 * scale;
//         for (int y = 0; y <= image.getHeight() + gap; y++) {
//             boolean ink = false;
//             if (y < image.getHeight()) {
//                 for (int x = 0; x < image.getWidth(); x++) {
//                     if ((image.getRGB(x, y) & 255) < 160) {
//                         ink = true;
//                         break;
//                     }
//                 }
//             }
//             if (ink) {
//                 if (start < 0) start = y;
//                 lastInk = y;
//             } else if (start >= 0 && y - lastInk > gap) {
//                 int left = image.getWidth();
//                 int right = -1;
//                 for (int rowY = start; rowY <= lastInk; rowY++) {
//                     for (int x = 0; x < image.getWidth(); x++) {
//                         if ((image.getRGB(x, rowY) & 255) < 160) {
//                             left = Math.min(left, x);
//                             right = Math.max(right, x);
//                         }
//                     }
//                 }
//                 int padding = 10;
//                 BufferedImage row = new BufferedImage(right - left + 1 + 2 * padding,
//                         lastInk - start + 1 + 2 * padding, BufferedImage.TYPE_BYTE_GRAY);
//                 Graphics2D graphics = row.createGraphics();
//                 try {
//                     graphics.setColor(Color.WHITE);
//                     graphics.fillRect(0, 0, row.getWidth(), row.getHeight());
//                     graphics.drawImage(image, padding, padding,
//                             padding + right - left + 1,
//                             padding + lastInk - start + 1, left, start,
//                             right + 1, lastInk + 1, null);
//                 } finally {
//                     graphics.dispose();
//                 }
//                 rows.add(row);
//                 start = -1;
//             }
//         }
//         return rows;
//     }
// }
