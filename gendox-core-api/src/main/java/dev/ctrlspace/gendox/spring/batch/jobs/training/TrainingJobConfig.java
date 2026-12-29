package dev.ctrlspace.gendox.spring.batch.jobs.training;

import dev.ctrlspace.gendox.spring.batch.jobs.common.UniqueInstanceDecider;
import dev.ctrlspace.gendox.spring.batch.jobs.training.steps.*;
import dev.ctrlspace.gendox.spring.batch.jobs.training.steps.DocumentInstanceSectionReader.TrainingSection;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.FlowBuilder;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.flow.Flow;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Job that reads all the document section in a period and create embeddings for them
 */
@Configuration
@ComponentScan(basePackageClasses = {DocumentInstanceReader.class})
public class TrainingJobConfig {

    @Value("${gendox.batch-jobs.document-training.job.name}")
    private String documentTrainingJobName;
    @Value("${gendox.batch-jobs.document-training.job.thread-pool-size}")
    private Integer threadPoolSize;
    @Value("${gendox.batch-jobs.document-training.job.steps.document-training-step.name}")
    private String documentTrainingStepName;
    @Value("${gendox.batch-jobs.document-training.job.steps.document-training-step.chunk-size}")
    private Integer chunkSize;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private UniqueInstanceDecider uniqueInstanceDecider;

    @Bean
    @Qualifier("autoResume")
    public Job documentTrainingJob(Step documentTrainingStep) {

        // Build the job flow with the uniqueInstanceDecider
        Flow documentTrainingFlow = new FlowBuilder<Flow>(documentTrainingJobName + "Flow")
                .start(documentTrainingStep)
                .build();
        return new JobBuilder(documentTrainingJobName, jobRepository)
                .start(uniqueInstanceDecider.uniqueExecutionFlow(documentTrainingFlow))
                .end()
                .build();
    }

    @Bean
    public Step documentTrainingStep(DocumentInstanceSectionReader documentInstanceSectionReader,
                                     DocumentInstanceSectionProcessor documentInstanceSectionProcessor,
                                     DocumentSectionEmbeddingWriter documentSectionEmbeddingWriter,
                                     TaskExecutor asyncBatchTrainingExecutor,
                                     PlatformTransactionManager platformTransactionManager) {
        StepBuilder documentTrainingStepBuilder = new StepBuilder(documentTrainingStepName, jobRepository);

        return documentTrainingStepBuilder
                .<TrainingSection, SectionEmbeddingDTO>chunk(chunkSize, platformTransactionManager) // Write in chunks of 10
                .reader(documentInstanceSectionReader)
                .processor(documentInstanceSectionProcessor)
                .writer(documentSectionEmbeddingWriter)
                .taskExecutor(asyncBatchTrainingExecutor)
                .build();
    }

    @Bean
    public TaskExecutor asyncBatchTrainingExecutor(TaskDecorator taskDecorator) {

        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("b-training-");
        // switch to Loom’s virtual threads (each task → its own VT)
        executor.setVirtualThreads(true);

        executor.setTaskDecorator(taskDecorator);
        // Throttle concurrency
        executor.setConcurrencyLimit(threadPoolSize);
        return executor;

    }

}
