package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ProcessingFailures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Each step has its own processor. Its workers can report failures concurrently. */
public abstract class BatchItemProcessor implements StepExecutionListener {

    public static final String PARTIAL = "PARTIAL";

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final AtomicInteger failures = new AtomicInteger();

    protected void recordFailure(UUID itemId, Exception failure) throws Exception {
        // A broken transaction or a stop request affects the whole chunk.
        if (ProcessingFailures.isCritical(failure)) {
            throw failure;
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
