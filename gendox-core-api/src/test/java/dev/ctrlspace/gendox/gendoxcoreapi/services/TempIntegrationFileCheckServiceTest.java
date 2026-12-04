package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.model.Integration;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TempIntegrationFileCheckRepository;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class TempIntegrationFileCheckServiceTest {

    final TempIntegrationFileCheckRepository repository = mock(TempIntegrationFileCheckRepository.class);
    final TempIntegrationFileCheckService service = new TempIntegrationFileCheckService(repository,
            mock(TypeService.class), mock(OrganizationWebSiteService.class), mock(Tracer.class));

    @Test
    void theSiteContentToDeleteIsLookedUpAcrossTheOrganizationByTheSiteUrl() {
        Integration integration = new Integration();
        integration.setId(UUID.randomUUID());
        integration.setOrganizationId(UUID.randomUUID());
        integration.setUrl("/wp-json/gendox/v1");
        List<UUID> stale = List.of(UUID.randomUUID());
        String prefix = "https://shop.example.com/wp-json/gendox/v1/content?content_id=";
        when(repository.findSiteDocsToDelete(integration.getId(), "trace", integration.getOrganizationId(), prefix))
                .thenReturn(stale);

        // no list of projects: a project whose last post was removed is no longer in the site's answer
        assertEquals(stale, service.getDocsToDelete(integration, "https://shop.example.com", "trace"));
    }

    @Test
    void theSyncedContentUrlStartsWithThePrefixTheDeleteUses() {
        assertEquals("https://shop.example.com/wp-json/gendox/v1/content?content_id=",
                TempIntegrationFileCheckService.contentUrlPrefix("https://shop.example.com", "/wp-json/gendox/v1"));
    }
}
