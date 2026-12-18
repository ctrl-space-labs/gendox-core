package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria;

import lombok.Builder;
import lombok.NonNull;
import lombok.Value;

import java.util.UUID;

@Value
@Builder
public class OrganizationConnectorCriteria {
    @NonNull UUID organizationId;
    String connectorType;
    UUID projectId;
    String connectionName;

    // Include both the organization's named connections and this project's overrides.
    boolean includeDefaults;
}
