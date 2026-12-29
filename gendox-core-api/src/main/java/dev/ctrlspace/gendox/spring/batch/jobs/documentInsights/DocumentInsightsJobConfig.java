package dev.ctrlspace.gendox.spring.batch.jobs.documentInsights;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.InsightDocumentAnswersWithSummaryDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskAnswerBatchDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskDocumentQuestionsDTO;
import org.springframework.core.task.TaskDecorator;
import dev.ctrlspace.gendox.spring.batch.jobs.common.TaskAnswerWriter;
import dev.ctrlspace.gendox.spring.batch.jobs.common.UniqueInstanceDecider;
import dev.ctrlspace.gendox.spring.batch.jobs.documentInsights.steps.*;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.job.builder.FlowBuilder;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.flow.Flow;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class DocumentInsightsJobConfig {

    @Value("${gendox.batch-jobs.document-insights.job.thread-pool-size}")
    private Integer threadPoolSize;
    @Value("${gendox.batch-jobs.document-insights.job.steps.document-insights-step.chunk-size}")
    private Integer chunkSize;
    @Value("${gendox.batch-jobs.document-insights.job.name}")
    private String documentInsightsJobName;
    @Value("${gendox.batch-jobs.document-insights.job.steps.document-insights-step.name}")
    private String documentInsightsStepName;


    @Autowired
    private JobRepository jobRepository;
    @Autowired
    private UniqueInstanceDecider uniqueInstanceDecider;

    @Bean
    @Qualifier("autoResume")
    public Job documentInsightsJob(Step clearPreviousAnswersStep, Step documentInsightsStep,
                                   Step insightsSummaryStep) {

        Flow documentInsightsFlow = new FlowBuilder<Flow>(documentInsightsJobName + "Flow")
                .start(clearPreviousAnswersStep)
                .next(documentInsightsStep)
                .next(insightsSummaryStep)
                .build();

        return new JobBuilder(documentInsightsJobName, jobRepository)
                .start(uniqueInstanceDecider.uniqueExecutionFlow(documentInsightsFlow))
                .end()
                .build();
    }

    @Bean
    public Step documentInsightsStep(DocumentInsightsReader reader,
                                     DocumentInsightsProcessor processor,
                                     TaskAnswerWriter writer,
                                     TaskExecutor asyncBatchInsightsExecutor,
                                     PlatformTransactionManager platformTransactionManager) {

        StepBuilder stepBuilder = new StepBuilder(documentInsightsStepName, jobRepository);

        return stepBuilder
                .<TaskDocumentQuestionsDTO, TaskAnswerBatchDTO>chunk(chunkSize, platformTransactionManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                .taskExecutor(asyncBatchInsightsExecutor)
                .build();
    }

    @Bean
    public Step insightsSummaryStep(InsightsSummaryReader reader,
                                    InsightsSummaryProcessor processor,
                                    InsightsSummaryWriter writer,
                                    TaskExecutor asyncBatchInsightsExecutor,
                                    PlatformTransactionManager platformTransactionManager) {

        StepBuilder stepBuilder = new StepBuilder("insightsSummaryStep", jobRepository);

        return stepBuilder
                .<TaskDocumentQuestionsDTO, InsightDocumentAnswersWithSummaryDTO>chunk(chunkSize, platformTransactionManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                .taskExecutor(asyncBatchInsightsExecutor)
                .build();
    }

    @Bean
    public TaskExecutor asyncBatchInsightsExecutor(TaskDecorator taskDecorator) {

        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("b-document-insights-");
        // switch to Loom’s virtual threads (each task → its own VT)
        executor.setVirtualThreads(true);

        executor.setTaskDecorator(taskDecorator);
        // Throttle concurrency
        executor.setConcurrencyLimit(threadPoolSize);
        return executor;
    }
}
