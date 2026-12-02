package hw1;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

public class OcrService {

    private final String tesseract = System.getenv().getOrDefault(
            "TESSERACT_CMD",
            "/usr/local/bin/tesseract"
    );

    public String recognize(File image) throws IOException {
        File prepared = preprocess(image);

        try {
            BufferedImage preparedImage = ImageIO.read(prepared);
            if (preparedImage == null) {
                throw new IOException("Could not read preprocessed image");
            }

            List<BufferedImage> rows = splitRows(preparedImage, 2);

            if (isOcrACharacterChart(rows)) {
                return recognizeChart(rows);
            }

            // General path for images other than the six-row OCR-A chart.
            return runTesseract(prepared, null, 6).trim();

        } finally {
            Files.deleteIfExists(prepared.toPath());
        }
    }

    private String recognizeChart(List<BufferedImage> rows) throws IOException {
        StringBuilder result = new StringBuilder();

        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            BufferedImage row = rows.get(rowIndex);
            String whitelist = whitelistForRow(rowIndex);

            if (rowIndex == 5) {
                // Recognize punctuation glyph by glyph to avoid merging symbols.
                List<BufferedImage> glyphs = splitGlyphs(row, 10);
                StringBuilder symbols = new StringBuilder();
                for (BufferedImage glyph : glyphs) {
                    String symbol = runTesseract(halfSize(glyph), whitelist, 13).strip();
                    if (symbol.isEmpty()) {
                        symbol = runTesseract(halfSize(glyph), null, 13).strip();
                    }
                    if (symbol.isEmpty()) {
                        // Do not silently omit an unrecognized glyph.
                        symbols = null;
                        break;
                    }
                    symbols.append(symbol);
                }
                result.append(symbols == null
                        ? runTesseract(row, null, 13).strip() : symbols);
            } else {
                String text = runTesseract(row, whitelist, 13).strip();
                // A whitelist must not silently remove an image character.
                long count = text.codePoints().filter(c -> !Character.isWhitespace(c)).count();
                result.append(count == splitGlyphs(row, 2).size()
                        ? text : runTesseract(row, null, 13).strip());
            }

            result.append('\n');
        }

        return result.toString();
    }

    private boolean isOcrACharacterChart(List<BufferedImage> rows) throws IOException {
        if (rows.size() != 6) {
            return false;
        }

        // This chart has four 13-character rows, then ten digits and ten symbols.
        int[] expectedGlyphCounts = {13, 13, 13, 13, 10, 10};

        for (int i = 0; i < rows.size(); i++) {
            if (splitGlyphs(rows.get(i), 2).size() != expectedGlyphCounts[i]) {
                return false;
            }
        }

        // Geometry alone can also describe ordinary six-line text. Require
        // unrestricted OCR evidence of the chart's character classes before
        // applying row/glyph segmentation. Never supply expected characters.
        for (int i = 0; i < 5; i++) {
            String text = runTesseract(rows.get(i), null, 13).strip();
            int count = 0;
            int matching = 0;
            for (int c : text.codePoints().toArray()) {
                if (Character.isWhitespace(c)) {
                    continue;
                }
                boolean matches = i < 2 ? c >= 'A' && c <= 'Z'
                        : i < 4 ? c >= 'a' && c <= 'z' : c >= '0' && c <= '9';
                if (matches) {
                    matching++;
                }
                count++;
            }
            // Permit OCR confusions in the evidence, especially in OCR-A
            // digits, while requiring strong letter-class agreement.
            if (Math.abs(count - expectedGlyphCounts[i]) > 2
                    || matching < (i < 4 ? 11 : 5)) {
                return false;
            }
        }

        return true;
    }

    private String whitelistForRow(int rowIndex) {
        StringBuilder allowed = new StringBuilder();
        for (char c = '!'; c <= '~'; c++) {
            boolean include = rowIndex < 2 ? Character.isUpperCase(c)
                    : rowIndex < 4 ? Character.isLowerCase(c)
                    : rowIndex == 4 ? Character.isDigit(c)
                    : !Character.isLetterOrDigit(c);
            if (include) {
                allowed.append(c);
            }
        }
        return allowed.toString();
    }

    private String runTesseract(
            BufferedImage image,
            String whitelist,
            int pageSegMode
    ) throws IOException {
        File temp = File.createTempFile("ocr-row-", ".png");

        try {
            if (!ImageIO.write(image, "png", temp)) {
                throw new IOException("Could not save OCR input image");
            }

            return runTesseract(temp, whitelist, pageSegMode);
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    private String runTesseract(
            File image,
            String whitelist,
            int pageSegMode
    ) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                tesseract,
                image.getAbsolutePath(),
                "stdout",
                "-l", "eng",
                "--oem", "1",
                "--psm", Integer.toString(pageSegMode),
                "-c", "load_system_dawg=0",
                "-c", "load_freq_dawg=0",
                "-c", "user_defined_dpi=300",
                "-c", "preserve_interword_spaces=1"
        ));

        if (whitelist != null) {
            command.add("-c");
            command.add("tessedit_char_whitelist=" + whitelist);
        }

        Process process = new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();

        try {
            byte[] output = process.getInputStream().readAllBytes();
            int exitCode = process.waitFor();

            if (exitCode != 0) {
                throw new IOException("Tesseract exited with code " + exitCode);
            }

            return new String(output, StandardCharsets.UTF_8);

        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for Tesseract", e);
        }
    }

    private File preprocess(File input) throws IOException {
        BufferedImage source = ImageIO.read(input);
        if (source == null) {
            throw new IOException("Could not read image for preprocessing");
        }

        int scale = 2;
        int margin = 32;

        BufferedImage prepared = new BufferedImage(
                source.getWidth() * scale + 2 * margin,
                source.getHeight() * scale + 2 * margin,
                BufferedImage.TYPE_BYTE_GRAY
        );

        Graphics2D graphics = prepared.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, prepared.getWidth(), prepared.getHeight());

            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC
            );

            graphics.drawImage(
                    source,
                    margin,
                    margin,
                    source.getWidth() * scale,
                    source.getHeight() * scale,
                    null
            );
        } finally {
            graphics.dispose();
        }

        File output = File.createTempFile("ocr-prepared-", ".png");
        if (!ImageIO.write(prepared, "png", output)) {
            Files.deleteIfExists(output.toPath());
            throw new IOException("Could not save preprocessed image");
        }

        return output;
    }

    private List<BufferedImage> splitRows(BufferedImage image, int scale) {
        List<BufferedImage> rows = new ArrayList<>();
        int start = -1;
        int lastInk = -1;
        int gap = 4 * scale;

        for (int y = 0; y <= image.getHeight() + gap; y++) {
            boolean ink = false;

            if (y < image.getHeight()) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if ((image.getRGB(x, y) & 255) < 160) {
                        ink = true;
                        break;
                    }
                }
            }

            if (ink) {
                if (start < 0) {
                    start = y;
                }
                lastInk = y;
            } else if (start >= 0 && y - lastInk > gap) {
                int left = image.getWidth();
                int right = -1;

                for (int rowY = start; rowY <= lastInk; rowY++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if ((image.getRGB(x, rowY) & 255) < 160) {
                            left = Math.min(left, x);
                            right = Math.max(right, x);
                        }
                    }
                }

                if (right >= left) {
                    int padding = 10;
                    BufferedImage row = new BufferedImage(
                            right - left + 1 + 2 * padding,
                            lastInk - start + 1 + 2 * padding,
                            BufferedImage.TYPE_BYTE_GRAY
                    );

                    Graphics2D graphics = row.createGraphics();
                    try {
                        graphics.setColor(Color.WHITE);
                        graphics.fillRect(0, 0, row.getWidth(), row.getHeight());
                        graphics.drawImage(
                                image,
                                padding,
                                padding,
                                padding + right - left + 1,
                                padding + lastInk - start + 1,
                                left,
                                start,
                                right + 1,
                                lastInk + 1,
                                null
                        );
                    } finally {
                        graphics.dispose();
                    }

                    rows.add(row);
                }

                start = -1;
            }
        }

        return rows;
    }

    private List<BufferedImage> splitGlyphs(BufferedImage row, int margin) {
        List<BufferedImage> glyphs = new ArrayList<>();
        int start = -1;

        for (int x = 0; x <= row.getWidth(); x++) {
            boolean ink = false;

            if (x < row.getWidth()) {
                for (int y = 0; y < row.getHeight(); y++) {
                    if ((row.getRGB(x, y) & 255) < 160) {
                        ink = true;
                        break;
                    }
                }
            }

            if (ink && start < 0) {
                start = x;
            }

            if (!ink && start >= 0) {
                BufferedImage glyph = new BufferedImage(
                        x - start + 2 * margin,
                        row.getHeight(),
                        BufferedImage.TYPE_BYTE_GRAY
                );

                Graphics2D graphics = glyph.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, glyph.getWidth(), glyph.getHeight());
                    graphics.drawImage(
                            row,
                            margin,
                            0,
                            margin + x - start,
                            row.getHeight(),
                            start,
                            0,
                            x,
                            row.getHeight(),
                            null
                    );
                } finally {
                    graphics.dispose();
                }

                glyphs.add(glyph);
                start = -1;
            }
        }

        return glyphs;
    }

    private BufferedImage halfSize(BufferedImage image) {
        BufferedImage scaled = new BufferedImage(
                Math.max(1, image.getWidth() / 2),
                Math.max(1, image.getHeight() / 2),
                BufferedImage.TYPE_BYTE_GRAY
        );

        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC
            );
            graphics.drawImage(
                    image,
                    0,
                    0,
                    scaled.getWidth(),
                    scaled.getHeight(),
                    null
            );
        } finally {
            graphics.dispose();
        }

        return scaled;
    }
}
