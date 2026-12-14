package dev.ctrlspace.gendox.gendoxcoreapi.utils;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.filter.MissingImageReaderException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;

import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * A {@link PDFRenderer} that fails when an image of the page cannot be drawn. PDFBox logs such an error and
 * goes on, so a page whose images it cannot decode (e.g. JPEG 2000 without a decoder) comes out blank and is
 * sent as an empty page. Here it throws instead.
 */
public class StrictPdfRenderer extends PDFRenderer {

    // the operators that draw an image: an XObject (Do) and an inline image (BI ... ID ... EI)
    private static final Set<String> IMAGE_OPERATORS = Set.of(OperatorName.DRAW_OBJECT, OperatorName.BEGIN_INLINE_IMAGE);

    public StrictPdfRenderer(PDDocument document) {
        super(document);
    }

    @Override
    protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
        return new PageDrawer(parameters) {
            @Override
            protected void operatorException(Operator operator, List<COSBase> operands, IOException e) throws IOException {
                if (e instanceof MissingImageReaderException || IMAGE_OPERATORS.contains(operator.getName())) {
                    throw new IOException("Cannot draw an image of the page: " + e.getMessage(), e);
                }
                super.operatorException(operator, operands, e);
            }
        };
    }
}
