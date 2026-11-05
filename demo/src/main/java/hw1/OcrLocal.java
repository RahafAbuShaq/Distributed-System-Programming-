package hw1;

import java.io.File;

import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.util.LoadLibs;

public class OcrLocal {

    public static void main(String[] args) throws Exception {
        Tesseract ocr = new Tesseract();

        File tessDataFolder
                = LoadLibs.extractTessResources("tessdata");

        ocr.setDatapath(tessDataFolder.getAbsolutePath());
        ocr.setLanguage("eng");

        File image = new File("C:\\\\Users\\\\rahaf\\\\Desktop\\\\DSP-HW1\\\\ocraextended.png");
        String text = ocr.doOCR(image);

        System.out.println(text);

    }
}
