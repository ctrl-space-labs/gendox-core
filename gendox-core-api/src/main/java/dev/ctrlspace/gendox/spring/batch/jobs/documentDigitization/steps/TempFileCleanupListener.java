package dev.ctrlspace.gendox.spring.batch.jobs.documentDigitization.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.services.DownloadService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class TempFileCleanupListener implements StepExecutionListener {

    private static final Logger logger = LoggerFactory.getLogger(TempFileCleanupListener.class);
    private final DownloadService downloadService;

    public TempFileCleanupListener(DownloadService downloadService) {
        this.downloadService = downloadService;
    }

    static String jobPrefix(StepExecution step) {
        return "digitization-instance-id-" + step.getJobExecution().getJobInstance().getInstanceId() + "-";
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        String prefix = jobPrefix(stepExecution);
        try {
            downloadService.deleteTempFiles(prefix);
        } catch (IOException failure) {
            logger.warn("Could not clean up temporary files for {}", prefix, failure);
        }
        return null;
    }
}
