package dev.ctrlspace.gendox.spring.batch.jobs.training.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.services.EmbeddingService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.templates.agents.EmbeddingTemplateAuthor;
import dev.ctrlspace.gendox.spring.batch.jobs.common.BatchItemProcessor;
import dev.ctrlspace.gendox.spring.batch.jobs.training.steps.DocumentInstanceSectionReader.TrainingSection;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.stereotype.Component;

@Component
@StepScope
public class DocumentInstanceSectionProcessor extends BatchItemProcessor implements ItemProcessor<TrainingSection, SectionEmbeddingDTO> {

    private final EmbeddingService embeddingService;
    private final CryptographyUtils cryptographyUtils;
    private final DocumentUtils documentUtils;
    private final EmbeddingTemplateAuthor author = new EmbeddingTemplateAuthor();

    public DocumentInstanceSectionProcessor(EmbeddingService embeddingService, CryptographyUtils cryptographyUtils,
                                            DocumentUtils documentUtils) {
        this.embeddingService = embeddingService;
        this.cryptographyUtils = cryptographyUtils;
        this.documentUtils = documentUtils;
    }

    @Override
    public SectionEmbeddingDTO process(TrainingSection input) throws Exception {
        try {
            return embed(input);
        } catch (Exception failure) {
            recordFailure(input.section().getId(), failure);
            return null;
        }
    }

    private SectionEmbeddingDTO embed(TrainingSection input) throws Exception {
        var section = input.section();
        String title = documentUtils.extractDocumentNameFromUrl(section.getDocumentInstance().getRemoteUrl());
        String value = author.sectionValueForEmbedding(section, title, input.template());
        String hash = cryptographyUtils.calculateSHA256(value);
        if (hash.equals(input.knownHash())) {
            return null;
        }
        var agent = input.agent();
        var model = agent.getSemanticSearchModel();
        var response = embeddingService.getEmbeddingForMessage(agent, value, model);
        return new SectionEmbeddingDTO(section.getId(), agent.getProject().getId(),
                agent.getProject().getOrganizationId(), model.getId(), response, hash);
    }
}
