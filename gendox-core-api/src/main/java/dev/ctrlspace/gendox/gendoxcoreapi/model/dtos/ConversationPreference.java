package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos;

import dev.ctrlspace.gendox.gendoxcoreapi.model.ChatThreadMember.ConversationStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

// Decimal strings preserve the complete database rank across JavaScript clients.
public record ConversationPreference(
        @NotNull ConversationStatus status,
        @Pattern(regexp = "-?[0-9]{1,24}([.][0-9]{1,512})?") String sortRank) {
    public static ConversationPreference of(ConversationStatus status, BigDecimal rank) {
        return new ConversationPreference(status, rank == null ? null : rank.toPlainString());
    }
}
