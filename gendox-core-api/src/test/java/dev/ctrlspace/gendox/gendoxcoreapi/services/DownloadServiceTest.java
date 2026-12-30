package dev.ctrlspace.gendox.gendoxcoreapi.services;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.EncodingRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.DocPageToImageOptions;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ImageUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.WordToPdfConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocxFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.ExcelFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.PptxFileReader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class DownloadServiceTest {

    Logger logger = LoggerFactory.getLogger(this.getClass());


    private DownloadService downloadService;

    @Mock
    private ImageUtils imageUtils;

    @BeforeEach
    void setUp() {
        downloadService = new DownloadService(new DefaultResourceLoader(), imageUtils, "Page %s\n", 2,
                new ExcelFileReader(), new DocxFileReader(), new DocFileReader(), new PptxFileReader(), new WordToPdfConverter());
    }

    @Test
    void readDocxContent_SampleDocx() throws Exception {
        // given
        Resource docx = new ClassPathResource("/test-data/word-docs/file-sample_100kB.docx");   // src/test/resources/sample.docx
        String expectedText = "Lorem ipsum dolor sit amet, consectetur adipiscing elit. Nunc ac faucibus odio";
        String expectedImage = "data:image/jpeg;base64";

        // when
        String actual = downloadService.readDocxContent(docx);


        assertTrue(actual.contains(expectedText), "Service output should contain expected Markdown");
        assertTrue(actual.contains(expectedImage), "Service output should contain expected table column");

    }



    @Test
    void readWordContent_FormattedDocx() throws Exception {
        // given
        Resource docx = new ClassPathResource("/test-data/word-docs/file-sample-multiple-formats.docx");   // src/test/resources/sample.docx
        String expectedText = "This document demonstrates";
        String expectedTableColumn = "| Highlighter |"; // table entry, if it breaks, might need adjustment
        String expectedTableHeader = "| College";
        String expectedFooter = "Endnotes are typically used for longer notes";

        // when
        String actual = downloadService.readDocxContent(docx);


        assertTrue(actual.contains(expectedText), "Service output should contain expected Markdown");
        assertTrue(actual.contains(expectedTableColumn), "Service output should contain expected table column");
        assertTrue(actual.contains(expectedTableHeader), "Service output should contain expected table header");
        assertTrue(actual.contains(expectedFooter), "Service output should contain expected footer");
        // verify that the converter was called with the correct document

    }

    @Disabled("Not implemented yet")
    @Test
    void readDocxContent_SampleDoc() throws Exception {

        assertTrue(false, "Not implemented yet");
    }

    @Disabled("Not implemented yet")
    @Test
    void readDocxContent_SamplePptx() throws Exception {
        assertTrue(false, "Not implemented yet");

    }



    @Test
    void pdfToBase64Pages_corruptImage_skipsOnlyThatPage(@TempDir Path temp) throws Exception {
        Path pdf = temp.resolve("corrupt-page-2.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            PDPage corrupt = new PDPage();
            doc.addPage(corrupt);
            doc.addPage(new PDPage());
            PDImageXObject image = new PDImageXObject(doc, new ByteArrayInputStream(new byte[]{1, 2, 3}),
                    COSName.DCT_DECODE, 100, 100, 8, PDDeviceRGB.INSTANCE);
            try (PDPageContentStream content = new PDPageContentStream(doc, corrupt)) {
                content.drawImage(image, 0, 0, 300, 300);
            }
            doc.save(pdf.toFile());
        }
        DownloadService service = new DownloadService(new DefaultResourceLoader(), new ImageUtils(null), "Page %s\n", 2,
                new ExcelFileReader(), new DocxFileReader(), new DocFileReader(), new PptxFileReader(), new WordToPdfConverter());

        List<String> pages = service.pdfToBase64Pages(pdf, DocPageToImageOptions.builder().minSide(100).build());

        assertEquals(3, pages.size());
        assertNotNull(pages.get(0));
        assertNull(pages.get(1));
        assertNotNull(pages.get(2));
    }

    @Test
    void renderingContinuesAfterAPageErrorButPropagatesDiskErrors(@TempDir Path temp) throws Exception {
        Path pdf = temp.resolve("test.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            doc.save(pdf.toFile());
        }
        when(imageUtils.enhanceForOCR(any(), anyFloat(), anyFloat(), anyFloat())).thenAnswer(call -> call.getArgument(0));
        when(imageUtils.computeScaleForMinSide(any(), anyInt())).thenReturn(0.1f);
        when(imageUtils.toBase64Jpeg(any(), anyFloat()))
                .thenThrow(new IOException("damaged page"))
                .thenReturn("second")
                .thenThrow(new UncheckedIOException(new FileSystemException("disk full")));
        var options = DocPageToImageOptions.builder().build();

        var pages = downloadService.pdfToBase64Pages(pdf, options);
        assertEquals(java.util.Arrays.asList(null, "second"), pages);
        assertThrows(UncheckedIOException.class, () -> downloadService.pdfToBase64Pages(pdf, options));
    }
}
