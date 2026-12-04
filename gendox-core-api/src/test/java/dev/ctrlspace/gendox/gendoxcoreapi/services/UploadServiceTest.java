package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentInstanceConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.DocumentInstanceDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Upserting a document looks for it in its own project, so the same content can be in several projects. */
class UploadServiceTest {

    final UUID organizationId = UUID.randomUUID();
    final UUID projectA = UUID.randomUUID();
    final UUID projectB = UUID.randomUUID();
    final String remoteUrl = "https://shop.example.com/wp-json/gendox/v1/content?content_id=42";

    final DocumentService documentService = mock(DocumentService.class);
    final ProjectDocumentService projectDocumentService = mock(ProjectDocumentService.class);
    final DocumentInstanceConverter converter = mock(DocumentInstanceConverter.class);
    final ChatThreadService chatThreadService = mock(ChatThreadService.class);
    UploadService service;

    @BeforeEach
    void setup() throws Exception {
        service = new UploadService(documentService, projectDocumentService, mock(TypeService.class),
                mock(AuditLogsService.class), mock(DocumentUtils.class), converter, chatThreadService);
        when(converter.toEntity(any(DocumentInstanceDTO.class))).thenAnswer(invocation -> {
            DocumentInstanceDTO dto = invocation.getArgument(0);
            DocumentInstance instance = new DocumentInstance();
            instance.setId(dto.getId());
            instance.setOrganizationId(dto.getOrganizationId());
            instance.setRemoteUrl(dto.getRemoteUrl());
            return instance;
        });
        when(documentService.createDocumentInstance(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(documentService.updateDocument(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private DocumentInstanceDTO post() {
        return DocumentInstanceDTO.builder().organizationId(organizationId).remoteUrl(remoteUrl).title("Post").build();
    }

    @Test
    void contentAlreadyInAnotherProjectGetsAnInstanceOfItsOwnInThisOne() throws Exception {
        DocumentInstance inProjectA = new DocumentInstance();
        inProjectA.setId(UUID.randomUUID());
        when(documentService.getDocumentByRemoteUrl(organizationId, remoteUrl)).thenReturn(inProjectA);
        when(documentService.getProjectDocumentByRemoteUrl(projectA, remoteUrl)).thenReturn(inProjectA);

        DocumentInstance inProjectB = service.upsertDocumentInstance(projectB, post(), false, null);

        verify(documentService).createDocumentInstance(any());
        verify(projectDocumentService).createProjectDocument(projectB, inProjectB.getId());
        verify(documentService, never()).updateDocument(any());
    }

    @Test
    void contentAlreadyInThisProjectIsUpdatedInPlace() throws Exception {
        DocumentInstance existing = new DocumentInstance();
        existing.setId(UUID.randomUUID());
        existing.setOrganizationId(organizationId);
        when(documentService.getProjectDocumentByRemoteUrl(projectA, remoteUrl)).thenReturn(existing);

        DocumentInstance updated = service.upsertDocumentInstance(projectA, post(), false, null);

        assertEquals(existing.getId(), updated.getId());
        verify(documentService, never()).createDocumentInstance(any());
        verify(projectDocumentService, never()).createProjectDocument(any(UUID.class), any(UUID.class));
    }

    @Test
    void anAttachmentIsStillLookedUpAcrossTheOrganization() throws Exception {
        DocumentInstance existing = new DocumentInstance();
        existing.setId(UUID.randomUUID());
        existing.setOrganizationId(organizationId);
        when(documentService.getDocumentByRemoteUrl(organizationId, remoteUrl)).thenReturn(existing);

        service.upsertDocumentInstance(projectA, post(), true, UUID.randomUUID());

        verify(documentService).updateDocument(any());
        verify(documentService, never()).getProjectDocumentByRemoteUrl(any(), anyString());
    }
}
