package com.turnoshift.rotation.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio que representa la suscripción de un colaborador a un patrón de rotación.
 * Define la fecha de anclaje, el desfase de fase (phaseOffsetDays) y el período de vigencia.
 */
public record EmployeeRotationSubscription(
        UUID id,
        UUID organizationId,
        UUID siteId,
        UUID employeeId,
        UUID patternId,
        LocalDate anchorDate,
        int phaseOffsetDays,
        LocalDate validFrom,
        LocalDate validUntil,
        UUID customPositionId,
        boolean isActive,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt
) {
    public EmployeeRotationSubscription {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(patternId, "patternId no puede ser nulo");
        Objects.requireNonNull(anchorDate, "anchorDate no puede ser nulo");
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");

        if (phaseOffsetDays < 0) {
            throw new InvalidRotationSubscriptionException("phaseOffsetDays debe ser mayor o igual a 0. Recibido: " + phaseOffsetDays);
        }
        if (validUntil != null && validUntil.isBefore(validFrom)) {
            throw new InvalidRotationSubscriptionException(
                    "validUntil (" + validUntil + ") no puede ser anterior a validFrom (" + validFrom + ")"
            );
        }
    }

    public boolean isCovered(LocalDate date) {
        Objects.requireNonNull(date, "date no puede ser nulo");
        if (date.isBefore(validFrom)) {
            return false;
        }
        return validUntil == null || !date.isAfter(validUntil);
    }

    public boolean overlapsValidity(LocalDate otherFrom, LocalDate otherUntil) {
        Objects.requireNonNull(otherFrom, "otherFrom no puede ser nulo");
        if (otherUntil != null && otherUntil.isBefore(otherFrom)) {
            throw new IllegalArgumentException("otherUntil no puede ser anterior a otherFrom");
        }
        boolean thisStartsBeforeOtherEnds = (otherUntil == null) || !this.validFrom.isAfter(otherUntil);
        boolean otherStartsBeforeThisEnds = (this.validUntil == null) || !otherFrom.isAfter(this.validUntil);
        return thisStartsBeforeOtherEnds && otherStartsBeforeThisEnds;
    }

    public void validateAgainstPattern(RotationPattern pattern) {
        Objects.requireNonNull(pattern, "pattern no puede ser nulo");
        if (!pattern.id().equals(this.patternId)) {
            throw new InvalidRotationSubscriptionException("El patrón proporcionado no coincide con el patternId de la suscripción");
        }
        if (!pattern.organizationId().equals(this.organizationId)) {
            throw new InvalidRotationSubscriptionException("El patrón pertenece a una organización distinta");
        }
        if (this.phaseOffsetDays >= pattern.cycleLengthDays()) {
            throw new InvalidRotationSubscriptionException(
                    "phaseOffsetDays (" + this.phaseOffsetDays + ") debe ser estrictamente menor que la longitud del ciclo (" + pattern.cycleLengthDays() + ")"
            );
        }
        if (pattern.siteId() != null && !pattern.siteId().equals(this.siteId)) {
            throw new PatternSiteMismatchException(
                    "El patrón está restringido a la sede " + pattern.siteId() + " y no puede ser suscrito en la sede " + this.siteId
            );
        }
    }
}
