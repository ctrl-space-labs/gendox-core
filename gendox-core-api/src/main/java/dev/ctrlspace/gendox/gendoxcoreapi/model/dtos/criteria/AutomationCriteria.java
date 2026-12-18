package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria;

import lombok.Builder;
import lombok.NonNull;
import lombok.Value;

import java.util.UUID;

/** Created from the authenticated user and validated route, never bound from the request body. */
@Value
@Builder(toBuilder = true)
public class AutomationCriteria {
    @NonNull UUID organizationId;
    @NonNull UUID projectId;
    @NonNull UUID ownerId;
    UUID id;
}
