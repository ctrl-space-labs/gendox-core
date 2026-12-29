package dev.ctrlspace.gendox.spring.batch.jobs.training.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.EmbeddingResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentSectionCriteriaJobParamsConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.DocumentInstanceSectionCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.EmbeddingGroupRepository.SectionHash;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TemplateRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.DocumentSectionService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.EmbeddingService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectAgentService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The training processor asks the embedding model for a section's vector, or returns null when the
 * section already has a vector for the same text (Spring Batch "filters" it).
 */
class DocumentInstanceSectionProcessorTest {

    @Test
    void aSectionTheModelCouldNotEmbedIsNotTreatedAsAlreadyEmbedded() throws Exception {
        // null would mean "already embedded": the run would end COMPLETED, its window would move on,
        // and the section would stay unsearchable with nothing to show for it
        EmbeddingService embeddingService = mock(EmbeddingService.class);
        ProjectAgentService projectAgentService = mock(ProjectAgentService.class);
        TemplateRepository templateRepository = mock(TemplateRepository.class);
        CryptographyUtils cryptographyUtils = mock(CryptographyUtils.class);
        DocumentUtils documentUtils = mock(DocumentUtils.class);

        ProjectAgent agent = new ProjectAgent();
        agent.setProject(new Project());
        agent.setSectionTemplateId(UUID.randomUUID());
        agent.setSemanticSearchModel(new AiModel());
        agent.getSemanticSearchModel().setId(UUID.randomUUID());
        Template template = new Template();
        template.setText("{{sectionText}}");
        when(projectAgentService.getAgentByDocumentId(any())).thenReturn(agent);
        when(templateRepository.findByIdIs(any())).thenReturn(template);
        when(documentUtils.extractDocumentNameFromUrl(any())).thenReturn("report");
        when(cryptographyUtils.calculateSHA256(anyString())).thenReturn("hash");
        when(embeddingService.getEmbeddingForMessage(any(ProjectAgent.class), anyString(), any()))
                .thenThrow(new GendoxException("EMBEDDING_FAILED", "rate limited", HttpStatus.TOO_MANY_REQUESTS))
                .thenReturn(mock(EmbeddingResponse.class));

        DocumentInstance document = new DocumentInstance();
        document.setId(UUID.randomUUID());
        document.setRemoteUrl("file:/storage/report.pdf");
        DocumentInstanceSection section = new DocumentInstanceSection();
        section.setId(UUID.randomUUID());
        section.setDocumentInstance(document);
        section.setSectionValue("The method of least squares.");

        DocumentSectionService sections = mock(DocumentSectionService.class);
        var other = new DocumentInstanceSection();
        other.setId(UUID.randomUUID());
        other.setDocumentInstance(document);
        other.setSectionValue("Another section.");
        when(sections.getAllSections(any(), any())).thenReturn(new PageImpl<>(List.of(section, other)));
        var reader = new DocumentInstanceSectionReader(sections, new DocumentSectionCriteriaJobParamsConverter(),
                embeddingService, projectAgentService, templateRepository);
        ReflectionTestUtils.setField(reader, "criteria", DocumentInstanceSectionCriteria.builder().build());
        ReflectionTestUtils.setField(reader, "sort", Sort.by("id"));
        ReflectionTestUtils.setField(reader, "skipKnownEmbeddings", true);
        var ids = List.of(section.getId(), other.getId());
        when(embeddingService.getSectionHashes(ids)).thenReturn(List.of(
                new SectionHash(section.getId(), agent.getSemanticSearchModel().getId(), "hash"),
                new SectionHash(section.getId(), agent.getSemanticSearchModel().getId(), "old hash"),
                new SectionHash(other.getId(), UUID.randomUUID(), "hash")));

        var inputs = reader.getPageFromRepository(PageRequest.of(0, 10)).getContent();
        var processor = new DocumentInstanceSectionProcessor(embeddingService, cryptographyUtils, documentUtils);
        assertNull(processor.process(inputs.getFirst()));
        // The text is identical, but the second embedding belongs to an old model.
        assertNull(processor.process(inputs.getLast()));
        assertNotNull(processor.process(inputs.getLast()));
        var step = mock(StepExecution.class);
        when(step.getStatus()).thenReturn(BatchStatus.COMPLETED);
        assertEquals("PARTIAL", processor.afterStep(step).getExitCode());
        verify(step).setStatus(BatchStatus.FAILED);
        verify(projectAgentService).getAgentByDocumentId(document.getId());
        verify(templateRepository).findByIdIs(agent.getSectionTemplateId());
        verify(embeddingService).getSectionHashes(ids);
    }
}
