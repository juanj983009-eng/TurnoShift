package com.turnoshift.certification.application;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.List;

/**
 * Respuesta a la consulta de compromisos pendientes de regularización.
 */
public record PendingRegularizationsResponse(
        @JsonProperty("totalPending") int totalPending,
        @JsonProperty("inProgressCount") int inProgressCount,
        @JsonProperty("futureCount") int futureCount,
        @JsonProperty("items") List<AffectedPublishedShiftDetail> items
) {

    public static PendingRegularizationsResponse of(List<AffectedPublishedShiftDetail> items) {
        if (items == null || items.isEmpty()) {
            return new PendingRegularizationsResponse(0, 0, 0, List.of());
        }
        int inProgress = (int) items.stream().filter(AffectedPublishedShiftDetail::isStarted).count();
        int future = items.size() - inProgress;
        return new PendingRegularizationsResponse(items.size(), inProgress, future, Collections.unmodifiableList(items));
    }
}
