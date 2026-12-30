package dev.ctrlspace.gendox.gendoxcoreapi.services;

import com.amazonaws.AmazonClientException;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.GetObjectMetadataRequest;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.DocumentDownloadException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ProcessingFailures;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.DocPageToImageOptions;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.PageText;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ImageUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ScannedPageImageFinder;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.StrictPdfRenderer;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.WordToPdfConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.DocxFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.ExcelFileReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.PdfPageTextReader;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.document.readers.PptxFileReader;
import org.springframework.core.io.FileSystemResource;
import io.micrometer.observation.annotation.Observed;
import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.stream.Stream;
import java.util.concurrent.Semaphore;

@Service
public class DownloadService {

    // Rendering keeps several full-size RGB buffers per worker. Model calls use a separate executor.
    private final Semaphore pageRenderers;
    private final ExcelFileReader excelFileReader;
    private final DocxFileReader docxFileReader;
    private final DocFileReader docFileReader;
    private final PptxFileReader pptxFileReader;
    private final WordToPdfConverter wordToPdfConverter;
    Logger logger = LoggerFactory.getLogger(DownloadService.class);


    @Autowired(required = false)
    private AmazonS3 s3;

    private ResourceLoader resourceLoader;
    private String pageSeparatorTemplate;
    private ImageUtils imageUtils;



    @Autowired
    public DownloadService(ResourceLoader resourceLoader,
                           ImageUtils imageUtils,
                           @Value("${gendox.documents.page-separator-template}") String pageSeparatorTemplate,
                           @Value("${gendox.documents.concurrent-page-renderers}") int concurrentPageRenderers,
                           ExcelFileReader excelFileReader,
                           DocxFileReader docxFileReader,
                           DocFileReader docFileReader,
                           PptxFileReader pptxFileReader,
                           WordToPdfConverter wordToPdfConverter) {
        this.resourceLoader = resourceLoader;
        this.imageUtils = imageUtils;
        this.pageSeparatorTemplate = pageSeparatorTemplate;
        this.pageRenderers = new Semaphore(concurrentPageRenderers, true);
        this.excelFileReader = excelFileReader;
        this.docxFileReader = docxFileReader;
        this.docFileReader = docFileReader;
        this.pptxFileReader = pptxFileReader;
        this.wordToPdfConverter = wordToPdfConverter;
    }

    @PostConstruct
    public void cleanTempDirOnStartup() throws IOException {
        Path sysTemp = Paths.get(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        Path tempDir = getTempDir();

        try {
            if (!tempDir.startsWith(sysTemp)) {
                logger.warn("Skipping cleanup: resolved tempDir {} is outside system temp {}", tempDir, sysTemp);
                return;
            }

            if (Files.exists(tempDir)) {
                try (Stream<Path> walk = Files.walk(tempDir)) {
                    walk.filter(p -> !p.equals(tempDir))
                            .sorted(Comparator.reverseOrder())
                            .forEach(p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (IOException e) {
                                    logger.warn("Failed to delete {}: {}", p, e.getMessage());
                                }
                            });
                }
            }

            Files.createDirectories(tempDir);
            logger.info("Cleaned temp dir {}", tempDir);
        } catch (IOException e) {
            logger.error("Failed to clean temp dir {}: {}", tempDir, e.getMessage());
        }
    }

    public byte[] readDocumentBytes(String documentUrl) throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        }
    }

    /**
     * Deletes the temp files whose names start with {@code prefix}: a {@link #downloadToTemp} download
     * and the files made next to it, such as a DOCX's PDF.
     */
    public void deleteTempFiles(String prefix) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(getTempDir(), prefix + "*")) {
            for (Path file : files) {
                Files.deleteIfExists(file);
            }
        }
    }

    public Path getTempDir() throws IOException {
        Path tempDir = Paths.get(System.getProperty("java.io.tmpdir"), "gendox-docs");
        Files.createDirectories(tempDir);
        return tempDir;
    }

    /** A missing or composite checksum requires verifying the downloaded bytes. */
    public boolean matchesChecksum(String url, String sha256) {
        if (s3 == null || !url.startsWith("s3://") || url.contains("?") || url.contains("#") || url.contains("%")) {
            return false;
        }
        int slash = url.indexOf('/', 5);
        if (slash < 0) {
            return false;
        }
        var request = new GetObjectMetadataRequest(url.substring(5, slash), url.substring(slash + 1));
        request.putCustomRequestHeader("x-amz-checksum-mode", "ENABLED");
        try {
            Object value = s3.getObjectMetadata(request).getRawMetadataValue("x-amz-checksum-sha256");
            // Multipart checksums have a part-count suffix and cannot match the digest of the complete file.
            return value instanceof String hash && hash.length() == 44
                    && HexFormat.of().formatHex(Base64.getDecoder().decode(hash)).equals(sha256);
        } catch (AmazonClientException | IllegalArgumentException e) {
            logger.debug("Checksum unavailable, verifying downloaded bytes", e);
            return false;
        }
    }

    /**
     * Downloads the document from the given URL to a temporary file.
     * If the file already exists, it returns the existing path.
     * Otherwise, it copies the content from the resource to the temp file.
     *
     * @param documentUrl the URL of the document to download
     * @param prefix an optional prefix to add to the temp file name
     * @return
     * @throws GendoxException
     * @throws IOException
     */
    public Path downloadToTemp(String documentUrl, @Nullable String prefix) throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);

        String fileName = StringUtils.getFilename(resource.getFilename());
        String namePrefix = StringUtils.hasText(prefix) ? prefix + "-" : "";
        // Leave space for the suffixes added during DOCX conversion, and reuse the same name on every chunk.
        if (!StringUtils.hasText(fileName) || (namePrefix + fileName).getBytes(StandardCharsets.UTF_8).length > 200) {
            String extension = getFileExtension(fileName);
            fileName = UUID.nameUUIDFromBytes(documentUrl.getBytes(StandardCharsets.UTF_8))
                    + (extension == null ? ".tmp" : extension);
        }

        Path tempDir = getTempDir();
        Path tempFile = tempDir.resolve(namePrefix + fileName);

        if (Files.exists(tempFile)) {
            logger.debug("Temp file already exists: {}", tempFile.toString());
            return tempFile;
        }


        // under its own name only when complete: a download cut short by a shutdown must not be taken for the file
        Path partialFile = Files.createTempFile(tempDir, prefix, ".part");
        try (InputStream in = resource.getInputStream()) {
            logger.debug("Downloading temp file to: {}", tempFile.toString());
            Files.copy(in, partialFile, StandardCopyOption.REPLACE_EXISTING);
            Files.move(partialFile, tempFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (FileNotFoundException | NoSuchFileException missing) {
            throw missing;
        } catch (IOException failure) {
            throw new DocumentDownloadException(failure);
        } finally {
            Files.deleteIfExists(partialFile);
        }

        logger.debug("Temp file copied to: {} | file size: {}", tempFile.toString(), tempFile.toFile().length());
        return tempFile;
    }

    public String readDocumentContent(String documentUrl) throws GendoxException, IOException {
        return readDocumentContent(documentUrl, null);
    }

    /**
     * @param filePath optional local copy from {@link #downloadToTemp}
     */
    public String readDocumentContent(String documentUrl, @Nullable Path filePath) throws GendoxException, IOException {
        // Get the Resource from openResource
        Resource resource = openResource(documentUrl);

        String fileExtension = getFileExtension(documentUrl, resource);
        resource = resolveResource(resource, filePath);

        // TODO @Giannis check if the API Integrations remote url, breaks the logic of file extentions
        if (isTextFile(fileExtension)) {
            return readTxtFileContent(resource);
        } else if (isPdfFile(fileExtension)) {
            return readPdfContent(resource);
        } else if (isDocxFile(fileExtension)) {
            return readDocxContent(resource);
        } else if (isDocFile(fileExtension)) {
            return readDocContent(resource);
        } else if (isXlsFile(fileExtension) || isXlsxFile(fileExtension)) {
            return readExcelContent(resource);
        } else if (isImageFile(fileExtension)) {
            throw new GendoxException("ERROR_IMAGE_FILE_TYPE", "File type " + fileExtension + " is an image and cannot be converted to text.", HttpStatus.UNSUPPORTED_MEDIA_TYPE );
        } else {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "Unsupported file type: " + fileExtension, HttpStatus.BAD_REQUEST);
        }

    }

    public String readDocumentImageToBase64(String documentUrl) throws GendoxException, IOException {
        return readDocumentImageToBase64(documentUrl, null);
    }

    /**
     * @param filePath optional local copy from {@link #downloadToTemp}
     */
    public String readDocumentImageToBase64(String documentUrl, @Nullable Path filePath) throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);

        String fileExtension = getFileExtension(documentUrl, resource);
        resource = resolveResource(resource, filePath);

        if (!isImageFile(fileExtension)) {
            throw new GendoxException(
                    "ERROR_NOT_IMAGE_FILE_TYPE",
                    "File type " + fileExtension + " is not an image and cannot be converted to Base64.",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE
            );
        }

        return imageUtils.toBase64(resource, fileExtension);
    }

    /**
     * It "prints" the document pages to Base64-encoded JPEG images.
     *
     * TODO: If images exist in page, get bounding boxes extract images (see {@link <a href="https://ai.google.dev/gemini-api/docs/image-understanding#object-detection">...</a>})
     * @param documentUrl
     * @return
     * @throws GendoxException
     * @throws IOException
     */
    public List<String> printDocumentPages(String documentUrl, Path filePath, @Nullable DocPageToImageOptions printOptions) throws GendoxException, IOException {
        try {
            pageRenderers.acquire();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting to render document pages", interrupted);
        }
        try {
            return renderPages(documentUrl, filePath, printOptions);
        } finally {
            pageRenderers.release();
        }
    }

    private List<String> renderPages(String documentUrl, Path filePath, @Nullable DocPageToImageOptions printOptions)
            throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);
        String fileExtension = getFileExtension(documentUrl, resource);
        if (printOptions == null) {
            printOptions = DocPageToImageOptions.builder().build();
        }

        if (isTextFile(fileExtension)) {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "Document is already in text format. Unsupported file type: " + fileExtension, HttpStatus.BAD_REQUEST);
        } else if (isPdfFile(fileExtension)) {
            return pdfToBase64Pages(resolvePdfPath(documentUrl, resource, filePath), printOptions);
        } else if (isDocxFile(fileExtension)) {
            return pdfToBase64Pages(resolveDocxAsPdf(documentUrl, filePath), printOptions);
        } else if (isPptxFile(fileExtension)) {
            return pptxToBase64Pages(resolveResource(resource, filePath), printOptions);
        } else {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "Unsupported file type for page printing: " + fileExtension, HttpStatus.BAD_REQUEST);
        }

    }

    public Integer countDocumentPages(String documentUrl) throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);
        String fileExtension = getFileExtension(documentUrl, resource);

        if (isPdfFile(fileExtension)) {
            // PDFBox reads a file as it needs it, while a byte array holds the whole book in memory
            if (resource.isFile()) {
                try (PDDocument doc = Loader.loadPDF(resource.getFile())) {
                    return doc.getNumberOfPages();
                }
            }
            // a remote PDF is copied to disk under a short name of its own: the original name plus a prefix
            // can pass the file system's limit of 255 bytes, and a null page count makes digitization read one page
            Path copy = Files.createTempFile(getTempDir(), "page-count-", ".pdf");
            try {
                try (InputStream in = resource.getInputStream()) {
                    Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
                }
                try (PDDocument doc = Loader.loadPDF(copy.toFile())) {
                    return doc.getNumberOfPages();
                }
            } finally {
                Files.deleteIfExists(copy);
            }
        } else if (isDocxFile(fileExtension)) {
            // a copy just for counting, deleted with its PDF once the pages are counted
            String prefix = "page-count-" + UUID.randomUUID();
            try {
                Path pdfPath = wordToPdfConverter.convertDocxToPdf(downloadToTemp(documentUrl, prefix));
                try (PDDocument doc = Loader.loadPDF(pdfPath.toFile())) {
                    return doc.getNumberOfPages();
                }
            } finally {
                deleteTempFiles(prefix);
            }
        } else if (isDocFile(fileExtension)) {
            return 1;
        } else if (isPptxFile(fileExtension)) {
            return pptxFileReader.countSlides(resource);
        } else if (isXlsFile(fileExtension) || isXlsxFile(fileExtension)) {
            return excelFileReader.countSheets(resource);
        } else if (isTextFile(fileExtension)) {
            return 1;
        } else {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "Unsupported file type for page counting: " + fileExtension, HttpStatus.BAD_REQUEST);
        }
    }

    public boolean isPdfUrl(String documentUrl) throws GendoxException {
        String extension = getFileExtension(documentUrl);
        if (extension == null) {
            Resource resource = openResource(documentUrl);
            extension = getFileExtension(resource.getFilename());
        }
        return isPdfFile(extension);
    }


    public @NotNull String getFileExtension(String documentUrl, Resource resource) throws GendoxException {
        String fileExtension = getFileExtension(documentUrl);
        if (fileExtension == null) {
            fileExtension = getFileExtension(resource.getFilename());
        }
        if (fileExtension == null) {
            throw new GendoxException("ERROR_UNKNOWN_FILE_TYPE", "Unknown file type for: " + documentUrl, HttpStatus.BAD_REQUEST);
        }
        return fileExtension;
    }

    @Observed(name = "DownloadService.readTxtFileContent",
            contextualName = "DownloadService#readTxtFileContent")
    private String readTxtFileContent(Resource fileResource) throws IOException {
        return fileResource.getContentAsString(StandardCharsets.UTF_8);
    }


    public Resource openResource(String fileUrl) throws GendoxException {
        try {
            return resourceLoader.getResource(fileUrl);
        } catch (Exception e) {
            throw new GendoxException("ERROR_OPENING_RESOURCE", "Error opening resource: " + fileUrl, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Observed(name = "DownloadService.readPdfContent",
            contextualName = "DownloadService#readPdfContent")
    private String readPdfContent(Resource fileResource) throws IOException {
        // Use the PagePdfDocumentReader to read the PDF content
        var pages = new PagePdfDocumentReader(fileResource).get();

        // Concatenate all pages' content
        StringBuilder allPagesContent = new StringBuilder();
        pages.stream()
                .filter(page -> page.getFormattedContent(MetadataMode.NONE).length() > 10)
                .forEach(page -> allPagesContent
                        .append(String.format(pageSeparatorTemplate, page.getMetadata().get("page_number")))
                        .append(page.getFormattedContent(MetadataMode.NONE)));

        return allPagesContent.toString().replace("\u0000", "");
    }

    /**
     * @param fileResource any Spring {@link Resource} (MultipartFile, class-path, S3, etc.)
     * @return Markdown with inlined <code>data:image/…;base64,…</code> pictures
     */
    public String readDocxContent(Resource fileResource) throws IOException {

        return docxFileReader.readDocxContent(fileResource);
    }

    public String readDocContent(Resource fileResource) throws IOException {

        return docFileReader.readDocContent(fileResource);
    }

    private String readExcelContent(Resource resource) throws GendoxException {
        return excelFileReader.readExcelContent(resource);

    }

    /**
     * Converts PDF pages to Base64-encoded JPEG images.
     * WARNING: Processing more than 100 pages may cause Out-Of-Memory issues.
     *
     * @param filePath path to the local PDF file (authoritative input for all I/O)
     * @param options  rendering options
     * @return list of Base64-encoded JPEG strings, one per page in the requested range; null for a page that cannot be rendered
     * @throws GendoxException
     * @throws IOException
     */
    public List<String> pdfToBase64Pages(Path filePath, DocPageToImageOptions options) throws GendoxException, IOException {
        List<String> allPagesContent = new ArrayList<>();

        try (PDDocument doc = Loader.loadPDF(filePath.toFile())) {

            options = options.applyDefaults(doc.getNumberOfPages());

            PDFRenderer renderer = new StrictPdfRenderer(doc);

            for (int i = options.getPageFrom(); i <= options.getPageTo() ; i++) {

                try {
                    allPagesContent.add(pdfPageToBase64(doc, renderer, i, options, filePath));
                } catch (IOException | RuntimeException e) {
                    if (ProcessingFailures.isCritical(e)) {
                        throw e;
                    }
                    logger.error("Doc: {} | Page {} cannot be rendered, skipping it: {}", filePath.getFileName(), i + 1, e.toString());
                    allPagesContent.add(null);
                }
            }
        }

        return allPagesContent;
    }

    private String pdfPageToBase64(PDDocument doc, PDFRenderer renderer, int i, DocPageToImageOptions options, Path filePath)
            throws IOException {
        PDImageXObject scan = findScanToSendAsOriginal(doc.getPage(i), options);
        if (scan != null) {
            String original = imageUtils.toBase64Original(scan);
            // null when the image cannot be sent as stored (e.g. JPEG 2000, CMYK); it is rendered instead
            if (original != null) {
                logger.debug("Page {}: original scan, {} bytes", i + 1, original.length());
                return original;
            }
        }

        BufferedImage img;

        if (options.getRenderDPI() != null) {
            // legacy path (bigger memory): render with DPI
            img = renderer.renderImageWithDPI(i, options.getRenderDPI(), ImageType.RGB);
            // then optionally scale down
            img = imageUtils.scaleToMinSide(img, options.getMinSide());
        } else {
            // new path (preferred): render directly at the pixel size you need
            float scale = imageUtils.computeScaleForMinSide(doc.getPage(i), options.getMinSide());
            renderer.setSubsamplingAllowed(true);
            img = renderer.renderImage(i, scale, ImageType.RGB);
            int w = img.getWidth();
            int h = img.getHeight();
            int minSide = Math.min(w, h);

            if (minSide > 768) {
                logger.warn(
                        "Doc: {} | Page {}: shortest side is {}px (> 768). You may want to lower the render scale.",
                        filePath.getFileName(), i, minSide
                );
            }
        }

        BufferedImage enhanced = imageUtils.enhanceForOCR(img, options.getImageContrast(), options.getImageBrightness(), options.getImageSharpen());
        String dataUri = imageUtils.toBase64Jpeg(enhanced, options.getJpegQ());
        img.flush();
        enhanced.flush();


        logger.debug("Page {}: {} bytes", i + 1, dataUri.length());
        return dataUri;
    }



    /**
     * Returns the scanned image to send instead of rendering the page, or {@code null} if the page is to be
     * rendered. A page is sent as its original scan when both hold:
     * <ol>
     *     <li>The page is nothing but one scanned image: one upright image covers at least 90% of the page,
     *     its text is invisible (an OCR layer), nothing visible is drawn over the image, and it has no
     *     rotation or annotations other than links (see {@link ScannedPageImageFinder}).</li>
     *     <li>The scan's shortest side is at most {@code minSide}: rendering at {@code minSide} would only
     *     enlarge it, which adds no detail.</li>
     * </ol>
     * No enhancement (contrast, brightness, sharpen) is applied to an original scan.
     */
    private PDImageXObject findScanToSendAsOriginal(PDPage page, DocPageToImageOptions options) throws IOException {
        // The page must be nothing but one scanned image (see ScannedPageImageFinder)
        PDImageXObject scan = ScannedPageImageFinder.find(page);
        if (scan == null) {
            return null;
        }
        // Rendering at minSide would only enlarge a scan that is no bigger, which adds no detail
        int scanShortSide = Math.min(scan.getWidth(), scan.getHeight());
        if (scanShortSide > options.getMinSide()) {
            return null;
        }
        return scan;
    }

    public List<String> readDocumentAdvancedOCR(List<String> docBase64Pages) throws GendoxException{

        return null;

    }

    /**
     * Returns the text content of a document as one element per logical page / sheet.
     * Supported: .pdf, .docx, .pptx, .doc, .xls, .xlsx, .txt, .md, .csv, .log
     * Not applicable for images (use readDocumentImageToBase64).
     *
     * <p>{@code .pdf} and {@code .docx} text use {@link #readPdfPagesAsList} (DOCX via FOP-generated PDF,
     * aligned with {@link #printDocumentPages} images). {@code .pptx} text is extracted per slide via POI.
     *
     * @param filePath optional local copy from {@link #downloadToTemp} (same as {@link #printDocumentPages})
     */
    public List<String> readDocumentPages(String documentUrl) throws GendoxException, IOException {
        return readDocumentPages(documentUrl, null);
    }

    public List<String> readDocumentPages(String documentUrl, @Nullable Path filePath) throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);
        String ext = getFileExtension(documentUrl, resource);

        if (isPdfFile(ext)) {
            return readPdfPagesAsList(resolvePdfPath(documentUrl, resource, filePath));
        } else if (isDocxFile(ext)) {
            return readPdfPagesAsList(resolveDocxAsPdf(documentUrl, filePath));
        } else if (isPptxFile(ext)) {
            return pptxFileReader.readPptxPages(resolveResource(resource, filePath));
        } else if (isDocFile(ext)) {
            return List.of(readDocContent(resolveResource(resource, filePath)));
        } else if (isXlsFile(ext) || isXlsxFile(ext)) {
            Resource excelResource = resolveResource(resource, filePath);
            int sheetCount = excelFileReader.countSheets(excelResource);
            List<String> pages = new ArrayList<>();
            for (int i = 0; i < sheetCount; i++) {
                pages.add(excelFileReader.readSheetContent(excelResource, i));
            }
            return pages;
        } else if (isTextFile(ext)) {
            return List.of(readTxtFileContent(resolveResource(resource, filePath)));
        } else {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "readDocumentPages not supported for file type: " + ext, HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * The text of each page of a format {@link #printDocumentPages} can print (.pdf, .docx, .pptx), aligned with
     * its images, with how much of that text is visible on the page.
     *
     * @param filePath optional local copy from {@link #downloadToTemp}
     */
    public List<PageText> readDocumentPageTexts(String documentUrl, @Nullable Path filePath, int from, int to)
            throws GendoxException, IOException {
        Resource resource = openResource(documentUrl);
        String ext = getFileExtension(documentUrl, resource);

        if (isPdfFile(ext)) {
            return PdfPageTextReader.read(resolvePdfPath(documentUrl, resource, filePath), from, to);
        } else if (isDocxFile(ext)) {
            // .docx doesn't have native pages. So we print them to PDF so we can get consistent pages for the document
            return PdfPageTextReader.read(resolveDocxAsPdf(documentUrl, filePath), from, to);
        } else if (isPptxFile(ext)) {
            // slide text from POI is the text drawn on the slide
            return pptxFileReader.readPptxPages(resolveResource(resource, filePath), from, to).stream()
                    .map(text -> new PageText(text, text.replaceAll("\\s", "").length()))
                    .toList();
        } else if (isDocFile(ext) && from == 0) {
            String text = readDocContent(resolveResource(resource, filePath));
            return List.of(new PageText(text, text.length()));
        } else {
            throw new GendoxException("ERROR_UNSUPPORTED_FILE_TYPE", "readDocumentPageTexts not supported for file type: " + ext, HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * Resolves a local PDF path. Uses {@code pdfPath} when it already points to an existing file
     * (e.g. digitization batch temp file); otherwise downloads from {@code documentUrl}.
     */
    private Path resolvePdfPath(String documentUrl, Resource resource, @Nullable Path pdfPath) throws GendoxException, IOException {
        if (pdfPath != null && Files.exists(pdfPath)) {
            return pdfPath;
        }
        if (resource instanceof FileSystemResource fsr) {
            File file = fsr.getFile();
            if (file.exists()) {
                return file.toPath();
            }
        }
        return downloadToTemp(documentUrl, null);
    }

    /**
     * Uses the local {@code filePath} when present (e.g. digitization batch temp file); otherwise the remote resource.
     */
    private Resource resolveResource(Resource resource, @Nullable Path filePath) {
        if (filePath != null && Files.exists(filePath)) {
            return new FileSystemResource(filePath.toFile());
        }
        return resource;
    }

    /**
     * Converts a DOCX to a PDF next to it. Uses {@code docxPath} when it already points to a local file
     * (e.g. digitization batch temp file), so the PDF is deleted with that file's prefix; otherwise downloads
     * a copy of its own, which stays in the temp dir until it is cleaned on startup.
     */
    private Path resolveDocxAsPdf(String documentUrl, @Nullable Path docxPath) throws GendoxException, IOException {
        Path localDocx = (docxPath != null && Files.exists(docxPath))
                ? docxPath
                : downloadToTemp(documentUrl, "docx-" + UUID.randomUUID());
        return wordToPdfConverter.convertDocxToPdf(localDocx);
    }

    /**
     * Returns one text string per PDF page index, aligned with {@link #pdfToBase64Pages} and
     * {@link PDDocument#getNumberOfPages()} (including pages with little or no extractable text).
     */
    private List<String> readPdfPagesAsList(Path pdfPath) throws IOException {
        List<String> pages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdfPath.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            int total = doc.getNumberOfPages();
            for (int i = 1; i <= total; i++) {
                stripper.setStartPage(i);
                stripper.setEndPage(i);
                pages.add(stripper.getText(doc).replace("\u0000", "").strip());
            }
        }
        return pages;
    }

    /**
     * Renders each PPTX slide to a Base64-encoded JPEG image.
     */
    private List<String> pptxToBase64Pages(Resource resource, DocPageToImageOptions options) throws GendoxException, IOException {
        List<String> pages = new ArrayList<>();

        try (InputStream in = resource.getInputStream();
             XMLSlideShow pptx = new XMLSlideShow(in)) {

            if (options == null) {
                options = DocPageToImageOptions.builder().build();
            }
            options = options.applyDefaults(pptx.getSlides().size());

            Dimension dim = pptx.getPageSize();
            List<XSLFSlide> slides = pptx.getSlides();

            for (int i = options.getPageFrom(); i <= options.getPageTo(); i++) {
                XSLFSlide slide = slides.get(i);

                double scale = ImageUtils.pageScale(dim.width, dim.height, options.getMinSide());
                int w = (int) (dim.width * scale);
                int h = (int) (dim.height * scale);

                BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = img.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g.scale(scale, scale);
                slide.draw(g);
                g.dispose();

                BufferedImage enhanced = imageUtils.enhanceForOCR(img, options.getImageContrast(), options.getImageBrightness(), options.getImageSharpen());
                pages.add(imageUtils.toBase64Jpeg(enhanced, options.getJpegQ()));
                img.flush();
                enhanced.flush();
            }
        }

        return pages;
    }

    public String getFileExtension(String filename) {
        if (filename == null) return null;
        int lastDotIndex = filename.lastIndexOf('.');
        if (lastDotIndex >= 0) {
            return filename.substring(lastDotIndex).toLowerCase();
        }
        return null;
    }

    public boolean isTextFile(String extension) {
        return extension != null && Set.of(".txt", ".md", ".csv", ".log").contains(extension);
    }

    public boolean isPdfFile(String extension) {
        return ".pdf".equals(extension);
    }

    public boolean isDocxFile(String extension) {
        return ".docx".equals(extension);
    }

    public boolean isDocFile(String extension) {
        return ".doc".equals(extension);
    }

    public boolean isPptxFile(String extension) {
        return ".pptx".equals(extension);
    }

    public boolean isXlsFile(String fileExtension) {
        return ".xls".equals(fileExtension);
    }

    public boolean isXlsxFile(String extension) {
        return ".xlsx".equals(extension);
    }

    /**
     * Returns true for formats that have multiple pages and support both
     * rendered-image and text extraction per page.
     */
    public boolean isPagedFormat(String extension) {
        return isPdfFile(extension) || isDocxFile(extension) || isDocFile(extension) || isPptxFile(extension);
    }

    /**
     * Returns true for formats where text can be extracted page-by-page
     * but image rendering is not meaningful (flat text, spreadsheets).
     */
    public boolean isTextExtractable(String extension) {
        return isTextFile(extension) || isXlsFile(extension) || isXlsxFile(extension);
    }

    public boolean isImageFile(String extension) {
        return extension != null && Set.of(".jpg", ".jpeg", ".png", ".bmp", ".gif", ".tif", ".tiff", ".webp", ".avif", ".heic", ".heif", ".jxl", ".ico", ".svg")
                .contains(extension);
    }


}
