package dev.ctrlspace.gendox.spring.batch.jobs.training.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.services.EmbeddingService;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.stereotype.Component;

import java.util.Comparator;

@Component
public class DocumentSectionEmbeddingWriter implements ItemWriter<SectionEmbeddingDTO> {

    private final EmbeddingService embeddingService;

    public DocumentSectionEmbeddingWriter(EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    @Override
    public void write(Chunk<? extends SectionEmbeddingDTO> chunk) throws Exception {
        // Overlapping project and global runs must take section locks in the same order.
        var items = chunk.getItems().stream().sorted(Comparator.comparing(SectionEmbeddingDTO::sectionId)).toList();
        for (SectionEmbeddingDTO item : items) {
            embeddingService.saveSectionEmbedding(item.embeddingResponse(), item.projectId(),
                    item.sectionId(), item.modelId(), item.organizationId(), item.sectionSha256Hash());
        }
    }
}
