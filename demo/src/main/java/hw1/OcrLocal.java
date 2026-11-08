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

               if (args.length != 1) {
            System.err.println("Usage: OcrLocal <imageFile>");
            return;
        }
        File image = new File(args[0]);
        String text = ocr.doOCR(image);

        System.out.println(text);

    }
}
