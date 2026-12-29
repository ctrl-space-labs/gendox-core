package dev.ctrlspace.gendox.gendoxcoreapi.utils;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class StrictPdfRendererTest {

    @Test
    void imageWithoutDecoder_failsInsteadOfBlankPage() throws IOException {
        // the check only means something where no JPEG 2000 reader is installed
        assumeFalse(ImageIO.getImageReadersByFormatName("JPEG2000").hasNext());

        try (PDDocument doc = new PDDocument()) {
            PDImageXObject jpx = new PDImageXObject(doc, new ByteArrayInputStream(new byte[]{1, 2, 3}),
                    COSName.JPX_DECODE, 100, 100, 8, PDDeviceRGB.INSTANCE);
            addPageWithImage(doc, jpx);

            // PDFBox's own renderer logs the error and returns a blank page
            new PDFRenderer(doc).renderImage(0, 1f, ImageType.RGB);

            IOException e = assertThrows(IOException.class,
                    () -> new StrictPdfRenderer(doc).renderImage(0, 1f, ImageType.RGB));
            assertTrue(e.getMessage().contains("JPEG2000"), e.getMessage());
        }
    }

    @Test
    void readableImage_isRendered() throws IOException {
        BufferedImage black = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = black.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 100, 100);
        g.dispose();

        try (PDDocument doc = new PDDocument()) {
            addPageWithImage(doc, LosslessFactory.createFromImage(doc, black));

            BufferedImage page = new StrictPdfRenderer(doc).renderImage(0, 1f, ImageType.RGB);

            assertEquals(0, page.getRGB(page.getWidth() / 2, page.getHeight() / 2) & 0xFFFFFF);
        }
    }

    private static void addPageWithImage(PDDocument doc, PDImageXObject image) throws IOException {
        PDPage page = new PDPage();
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
        }
    }
}
