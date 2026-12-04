package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An organization's usage for one day, project and model.
 * The cost is estimated in USD from the model's current prices.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ModelUsageDTO {
    private LocalDate date;
    private UUID projectId;
    private String projectName;
    private String model;
    private long modelCalls;
    private long inputTokens;
    private long outputTokens;
    private long webSearches;
    private BigDecimal cost;
}
