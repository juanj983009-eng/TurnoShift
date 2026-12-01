package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;

import java.util.List;
import java.util.Objects;

/**
 * Vista completa de una solicitud de cesión, sus postulaciones registradas y su pista de auditoría.
 */
public record ShiftDropDetailView(
        ShiftDropRequest drop,
        List<ShiftDropClaim> claims,
        List<ShiftDropEvent> events
) {
    public ShiftDropDetailView {
        Objects.requireNonNull(drop, "drop no puede ser nulo");
        claims = claims == null ? List.of() : List.copyOf(claims);
        events = events == null ? List.of() : List.copyOf(events);
    }
}
