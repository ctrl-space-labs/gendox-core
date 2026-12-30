package dev.ctrlspace.gendox.gendoxcoreapi.exceptions;

import jakarta.persistence.PersistenceException;
import org.springframework.batch.core.job.JobInterruptedException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.sql.SQLException;
import java.util.concurrent.CancellationException;

public final class ProcessingFailures {

    private ProcessingFailures() {}

    /** A single bad page or document can be skipped. These failures affect the entire run. */
    public static boolean isCritical(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataAccessException || cause instanceof PersistenceException
                    || cause instanceof SQLException || cause instanceof TransactionException
                    || cause instanceof DocumentDownloadException
                    || (cause instanceof FileSystemException && !(cause instanceof NoSuchFileException))
                    || cause instanceof InterruptedException
                    || cause instanceof JobInterruptedException || cause instanceof CancellationException
                    || cause instanceof Error) {
                return true;
            }
        }
        return false;
    }
}
