package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.EmbeddingResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.EmbeddingGroupRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.EmbeddingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmbeddingServiceTest {

    @Mock
    private EmbeddingRepository embeddingRepository;
    @Mock
    private EmbeddingGroupRepository embeddingGroupRepository;
    @InjectMocks
    private EmbeddingService embeddingService;

    @Test
    void aSectionDeletedDuringTrainingIsSkipped() throws Exception {
        UUID projectId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        when(embeddingGroupRepository.lockSection(sectionId, projectId)).thenReturn(Optional.empty());

        embeddingService.saveSectionEmbedding(new EmbeddingResponse(), projectId, sectionId,
                UUID.randomUUID(), UUID.randomUUID(), "hash");

        verifyNoMoreInteractions(embeddingGroupRepository);
        verifyNoInteractions(embeddingRepository);
    }
}
