package dev.ctrlspace.gendox.spring.batch.jobs.training.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.EmbeddingResponse;

import java.util.UUID;

public record SectionEmbeddingDTO(UUID sectionId, UUID projectId, UUID organizationId, UUID modelId,
                                  EmbeddingResponse embeddingResponse, String sectionSha256Hash) {
}
