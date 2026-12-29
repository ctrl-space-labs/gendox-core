package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.DocPageToImageOptions;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ImageUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.WordToPdfConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocxFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.ExcelFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.PptxFileReader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

import java.io.ByteArrayOutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

/**
 * Integration-style tests for DOCX → PDF → PDFBox paths in {@link DownloadService}.
 */
class DownloadServiceDocxPdfTest {

    private DownloadService downloadService;
    private ResourceLoader resourceLoader;

    @BeforeEach
    void setUp() {
        resourceLoader = new DefaultResourceLoader();
        DownloadService downloadServiceRef = mock(DownloadService.class);
        ImageUtils imageUtils = spy(new ImageUtils(downloadServiceRef));
        downloadService = new DownloadService(
                resourceLoader,
                imageUtils,
                "Page %s\n",
                2,
                new ExcelFileReader(),
                new DocxFileReader(),
                new DocFileReader(),
                new PptxFileReader(),
                new WordToPdfConverter()
        );
    }

    @Test
    void countDocumentPages_docx_usesPdfConversion(@TempDir Path ignored) throws Exception {
        String url = "classpath:/test-data/word-docs/file-sample_100kB.docx";
        Integer pages = downloadService.countDocumentPages(url);
        assertNotNull(pages);
        assertTrue(pages >= 1, "DOCX converted to PDF should report at least one page");
    }

    // 230 characters: within the file system's 255, but not once a temp-file prefix is added to it
    private static final String LONG_PDF_NAME = "b".repeat(226) + ".pdf";

    @Test
    void countDocumentPages_localPdfWithLongName_isCounted(@TempDir Path dir) throws Exception {
        Path pdf = dir.resolve(LONG_PDF_NAME);
        Files.write(pdf, threePagePdf());

        assertEquals(3, downloadService.countDocumentPages(pdf.toUri().toString()));
    }

    @Test
    void countDocumentPages_remotePdf_isCountedFromDiskNotMemory() throws Exception {
        byte[] pdf = threePagePdf();
        // stands in for a book in S3: not a local file, and it fails if anyone asks for all of it at once
        Resource remote = new ByteArrayResource(pdf) {
            @Override
            public String getFilename() {
                return LONG_PDF_NAME;
            }

            @Override
            public byte[] getContentAsByteArray() {
                throw new AssertionError("a remote PDF must not be read into memory whole");
            }
        };
        DefaultResourceLoader remoteLoader = new DefaultResourceLoader();
        remoteLoader.addProtocolResolver((location, loader) -> location.startsWith("remote:") ? remote : null);
        DownloadService service = new DownloadService(
                remoteLoader,
                spy(new ImageUtils(mock(DownloadService.class))),
                "Page %s\n",
                2,
                new ExcelFileReader(),
                new DocxFileReader(),
                new DocFileReader(),
                new PptxFileReader(),
                new WordToPdfConverter()
        );
        Set<Path> before = pageCountCopies(service);

        Integer pages = service.countDocumentPages("remote:/books/" + LONG_PDF_NAME);

        assertEquals(3, pages);
        assertEquals(before, pageCountCopies(service), "the copy made for counting is deleted");
    }

    private static byte[] threePagePdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < 3; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static Set<Path> pageCountCopies(DownloadService service) throws Exception {
        Set<Path> copies = new HashSet<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(service.getTempDir(), "page-count-*")) {
            files.forEach(copies::add);
        }
        return copies;
    }

    @Test
    void printDocumentPages_docx_returnsOneImagePerPage() throws Exception {
        String url = "classpath:/test-data/word-docs/file-sample_100kB.docx";
        Path docxPath = downloadService.downloadToTemp(url, "test");

        int pageCount = downloadService.countDocumentPages(url);
        DocPageToImageOptions options = DocPageToImageOptions.builder()
                .pageFrom(0)
                .pageTo(pageCount - 1)
                .minSide(1024)
                .build();

        List<String> images = downloadService.printDocumentPages(url, docxPath, options);

        assertEquals(pageCount, images.size(), "one rendered image per PDF page");
        assertTrue(images.getFirst().startsWith("data:image/"), "expected base64 JPEG data URI");
    }

    @Test
    void readDocumentPages_docx_alignsWithPdfPageCount() throws Exception {
        String url = "classpath:/test-data/word-docs/file-sample_100kB.docx";
        int pageCount = downloadService.countDocumentPages(url);
        List<String> texts = downloadService.readDocumentPages(url);
        assertEquals(pageCount, texts.size(), "text pages should match PDF page count");
    }

    @Test
    void readDocumentPages_pdf_alignsWithPageCount() throws Exception {
        String url = "classpath:/test-data/pdf/print-vector-poster-a5.pdf";
        int pageCount = downloadService.countDocumentPages(url);
        List<String> texts = downloadService.readDocumentPages(url);
        assertEquals(pageCount, texts.size(), "one text entry per PDF page");
    }
}
