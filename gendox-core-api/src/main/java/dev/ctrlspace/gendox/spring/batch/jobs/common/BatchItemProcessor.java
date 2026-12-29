package dev.ctrlspace.gendox.spring.batch.jobs.common;

import jakarta.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobInterruptedException;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

/** Each step has its own processor. Its workers can report failures concurrently. */
public abstract class BatchItemProcessor implements StepExecutionListener {

    public static final String PARTIAL = "PARTIAL";

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final AtomicInteger failures = new AtomicInteger();

    protected void recordFailure(UUID itemId, Exception failure) throws Exception {
        // A broken transaction or a stop request affects the whole chunk.
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataAccessException || cause instanceof PersistenceException
                    || cause instanceof SQLException || cause instanceof TransactionException
                    || (cause instanceof FileSystemException && !(cause instanceof NoSuchFileException))
                    || cause instanceof InterruptedException
                    || cause instanceof JobInterruptedException || cause instanceof CancellationException
                    || cause instanceof Error) {
                throw failure;
            }
        }
        log.error("Failed to process item {}", itemId, failure);
        failures.incrementAndGet();
    }

    protected void recordMissing(int count) {
        if (count > 0) {
            failures.addAndGet(count);
        }
    }

    protected int failureCount() {
        return failures.get();
    }

    /** Commit successful chunks, but keep the failed run out of the next run's date calculation. */
    @Override
    public ExitStatus afterStep(StepExecution step) {
        if (step.getStatus() != BatchStatus.COMPLETED || failureCount() == 0) {
            return null;
        }
        step.setStatus(BatchStatus.FAILED);
        return new ExitStatus(PARTIAL, "Items that failed: " + failureCount());
    }
}
