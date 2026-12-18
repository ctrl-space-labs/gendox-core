package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.OrganizationConnectorConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.OrganizationConnectorDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.OrganizationConnectorCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.OrganizationConnectorPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationConnectorRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.WebScrapeConstants;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrganizationConnectorService {

    private final OrganizationConnectorRepository organizationConnectorRepository;
    private final OrganizationConnectorConverter organizationConnectorConverter;
    private final TypeService typeService;

    @Autowired
    public OrganizationConnectorService(OrganizationConnectorRepository organizationConnectorRepository,
                                        OrganizationConnectorConverter organizationConnectorConverter,
                                        TypeService typeService) {
        this.organizationConnectorRepository = organizationConnectorRepository;
        this.organizationConnectorConverter = organizationConnectorConverter;
        this.typeService = typeService;
    }

    public List<OrganizationConnector> getAllByOrganizationId(UUID organizationId) {
        var criteria = OrganizationConnectorCriteria.builder().organizationId(organizationId).build();
        return organizationConnectorRepository.findAll(OrganizationConnectorPredicates.build(criteria));
    }

    private Optional<OrganizationConnector> findConnector(UUID organizationId, String connectorTypeName) {
        var criteria = OrganizationConnectorCriteria.builder()
                .organizationId(organizationId).connectorType(connectorTypeName).build();
        return organizationConnectorRepository.findOne(OrganizationConnectorPredicates.build(criteria));
    }

    public OrganizationConnector getByOrganizationAndType(UUID organizationId, String connectorTypeName) throws GendoxException {
        return findConnector(organizationId, connectorTypeName)
                .orElseThrow(() -> new GendoxException(
                        "ORGANIZATION_CONNECTOR_NOT_FOUND",
                        "Connector of type '" + connectorTypeName + "' not found for organization " + organizationId,
                        HttpStatus.NOT_FOUND));
    }

    /**
     * The API key of the organization's own active connector of this type, or null when it has none: the
     * caller then uses Gendox's key.
     */
    @Nullable
    public String getActiveApiKey(UUID organizationId, String connectorTypeName) throws GendoxException {
        Optional<OrganizationConnector> connector = findConnector(organizationId, connectorTypeName)
                .filter(found -> Boolean.TRUE.equals(found.getActive()));
        if (connector.isEmpty()) {
            return null;
        }
        Object apiKey = organizationConnectorConverter.toDTO(connector.get()).getConfig().get(WebScrapeConstants.Config.API_KEY);
        return apiKey == null || apiKey.toString().isBlank() ? null : apiKey.toString();
    }

    public OrganizationConnector upsert(UUID organizationId, String connectorTypeName, OrganizationConnectorDTO dto) throws GendoxException {
        if (ConnectorTypesConstants.AGENT_CONNECTION.equals(connectorTypeName)) {
            throw new GendoxException("INVALID_CONNECTOR_TYPE", "Use a named connection", HttpStatus.BAD_REQUEST);
        }
        var incoming = organizationConnectorConverter.toEntity(dto);
        var connector = findConnector(organizationId, connectorTypeName).orElseGet(OrganizationConnector::new);
        connector.setOrganizationId(organizationId);
        return save(connector, connectorTypeName, incoming.getActive(), incoming.getConfig());
    }

    public List<OrganizationConnector> getConnections(UUID organizationId, UUID projectId) {
        var criteria = OrganizationConnectorCriteria.builder()
                .organizationId(organizationId).projectId(projectId).includeDefaults(true).build();
        return organizationConnectorRepository.findAll(OrganizationConnectorPredicates.build(criteria));
    }

    public Optional<OrganizationConnector> findConnection(UUID organizationId, UUID projectId, String name) {
        var criteria = OrganizationConnectorCriteria.builder()
                .organizationId(organizationId).projectId(projectId).connectionName(name).build();
        return organizationConnectorRepository.findOne(OrganizationConnectorPredicates.build(criteria));
    }

    public OrganizationConnector upsertConnection(UUID organizationId, UUID projectId, String name,
                                                   boolean active, String config) throws GendoxException {
        var connector = findConnection(organizationId, projectId, name).orElseGet(OrganizationConnector::new);
        connector.setOrganizationId(organizationId);
        connector.setProjectId(projectId);
        connector.setConnectionName(name);
        return save(connector, ConnectorTypesConstants.AGENT_CONNECTION, active, config);
    }

    private OrganizationConnector save(OrganizationConnector connector, String type, boolean active,
                                       String config) throws GendoxException {
        connector.setConnectorType(typeService.getByCategoryAndName(ConnectorTypesConstants.CATEGORY, type));
        connector.setActive(active);
        connector.setConfig(config);
        return organizationConnectorRepository.save(connector);
    }

    public void deleteConnection(UUID organizationId, UUID projectId, String name) {
        findConnection(organizationId, projectId, name).ifPresent(organizationConnectorRepository::delete);
    }

    public void delete(UUID organizationId, String connectorTypeName) throws GendoxException {
        OrganizationConnector existing = getByOrganizationAndType(organizationId, connectorTypeName);
        organizationConnectorRepository.delete(existing);
    }
}
