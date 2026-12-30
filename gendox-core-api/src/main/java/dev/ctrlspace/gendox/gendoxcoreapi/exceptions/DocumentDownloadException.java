package dev.ctrlspace.gendox.gendoxcoreapi.exceptions;

import java.io.IOException;

/** The transfer failed before the document could be parsed. */
public class DocumentDownloadException extends IOException {
    public DocumentDownloadException(IOException cause) {
        super("Could not download document to temporary storage", cause);
    }
}
