package dev.ctrlspace.gendox.spring.batch.jobs.training.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentSectionCriteriaJobParamsConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstanceSection;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.DocumentInstanceSectionCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.EmbeddingGroupRepository.SectionHash;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TemplateRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.DocumentSectionService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.EmbeddingService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectAgentService;
import dev.ctrlspace.gendox.spring.batch.jobs.common.GendoxJpaPageReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
@StepScope
public class DocumentInstanceSectionReader extends GendoxJpaPageReader<DocumentInstanceSectionReader.TrainingSection> {

    public record TrainingSection(DocumentInstanceSection section, ProjectAgent agent, String template, String knownHash) {}
    private record SectionModel(UUID sectionId, UUID modelId) {}

    @Value("#{jobParameters['skipKnownEmbeddings']}")
    private Boolean skipKnownEmbeddings;
    private final EmbeddingService embeddingService;
    private final ProjectAgentService projectAgentService;
    private final TemplateRepository templateRepository;

    Logger logger = LoggerFactory.getLogger(getClass());

    private DocumentInstanceSectionCriteria criteria;
    private Sort sort;
    private DocumentSectionService documentSectionService;
    private DocumentSectionCriteriaJobParamsConverter documentSectionCriteriaJobParamsConverter;

    @Autowired
    public DocumentInstanceSectionReader(DocumentSectionService documentSectionService,
                                         DocumentSectionCriteriaJobParamsConverter documentSectionCriteriaJobParamsConverter,
                                         EmbeddingService embeddingService, ProjectAgentService projectAgentService,
                                         TemplateRepository templateRepository) {
        this.embeddingService = embeddingService;
        this.projectAgentService = projectAgentService;
        this.templateRepository = templateRepository;
        this.documentSectionService = documentSectionService;
        this.documentSectionCriteriaJobParamsConverter = documentSectionCriteriaJobParamsConverter;
    }

    @Override
    protected ExitStatus initializeJpaPredicate(JobParameters jobParameters) {
        //sort by documentInstanceId desc and createdAt asc
        sort = Sort.by(Sort.Direction.DESC, "documentInstanceId").and(Sort.by(Sort.Direction.ASC, "createdAt"));
        criteria = documentSectionCriteriaJobParamsConverter.toEntity(jobParameters);

        // validate criteria
        // now is mandatory for all readers before job execution
        if (super.now == null) {
            logger.error("Job parameter 'now' is mandatory for all readers");
            return ExitStatus.FAILED;
        }

        if (criteria.getUpdatedBetween() != null && criteria.getUpdatedBetween().to() != null
                && criteria.getUpdatedBetween().to().isAfter(now)) {
            logger.error("Job parameter 'to' must not be in the future");
            return ExitStatus.FAILED;
        }

        if (criteria.getUpdatedBetween() != null && criteria.getUpdatedBetween().from() != null
                && criteria.getUpdatedBetween().to() != null
                && criteria.getUpdatedBetween().from()
                        .isAfter(criteria.getUpdatedBetween().to())) {
            logger.error("Job parameter 'from' must be before 'to'");
            return ExitStatus.FAILED;
        }

        if (pageSize <= 0 || pageSize > 1000) {
            logger.error("Job parameter 'pageSize' must be between 1 and 1000");
            return ExitStatus.FAILED;
        }

        return null;

    }

    @Override
    protected Page<TrainingSection> getPageFromRepository(Pageable pageable) throws GendoxException {
        logger.trace("Is virtual thread? {}", Thread.currentThread().isVirtual());
        PageRequest sortedPageRequest = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort.and(pageable.getSort()));
        Page<DocumentInstanceSection> sections = documentSectionService.getAllSections(criteria, sortedPageRequest);
        Map<SectionModel, String> hashes = Boolean.TRUE.equals(skipKnownEmbeddings) && sections.hasContent()
                ? embeddingService.getSectionHashes(sections.stream().map(DocumentInstanceSection::getId).toList())
                    .stream().collect(Collectors.toMap(h -> new SectionModel(h.sectionId(), h.modelId()), SectionHash::hash))
                : Map.of();

        // Bound lookups and their lifetime to one page. Workers never depend on a mutable "current page".
        Map<UUID, ProjectAgent> agents = new HashMap<>();
        Map<UUID, String> templates = new HashMap<>();
        UUID projectId = criteria.getProjectId() == null ? null : UUID.fromString(criteria.getProjectId());
        return sections.map(section -> {
            ProjectAgent agent = projectId == null
                    ? agents.computeIfAbsent(section.getDocumentInstance().getId(), projectAgentService::getAgentByDocumentId)
                    : agents.computeIfAbsent(projectId, projectAgentService::getAgentByProjectId);
            String template = templates.computeIfAbsent(agent.getSectionTemplateId(), id -> templateRepository.findByIdIs(id).getText());
            String knownHash = hashes.get(new SectionModel(section.getId(), agent.getSemanticSearchModel().getId()));
            return new TrainingSection(section, agent, template, knownHash);
        });
    }

    @Override
    @Value("${gendox.batch-jobs.document-training.job.steps.document-training-step.pageable-size}")
    public void setPageSize(Integer pageSize) {
        super.pageSize = pageSize;
    }


}
