package hw1;

import java.io.File;
import java.io.IOException;

import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import net.sourceforge.tess4j.util.LoadLibs;

//it wraps the ocr setup - run ocr on a downloeaded image file
public class OcrService {

    private final Tesseract ocr;

    public OcrService() throws IOException {
        ocr = new Tesseract();

        File tessDataFolder
                = LoadLibs.extractTessResources("tessdata");

        ocr.setDatapath(tessDataFolder.getAbsolutePath());
        ocr.setLanguage("eng");
    }

    public String recognize(File image) throws TesseractException {
        return ocr.doOCR(image);
    }
}
