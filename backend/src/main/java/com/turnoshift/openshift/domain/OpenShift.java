package com.turnoshift.openshift.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio inmutable que representa una oferta de turno abierto.
 */
public record OpenShift(
        UUID id,
        UUID organizationId,
        UUID scheduleId,
        UUID siteId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        OpenShiftStatus status,
        String note,
        UUID createdByUserId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public OpenShift {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (!startsAt.isBefore(endsAt)) {
            throw new OpenShiftValidationException("startsAt debe ser anterior a endsAt");
        }

        long minutes = Duration.between(startsAt, endsAt).toMinutes();
        if (minutes < 15 || minutes > 960) {
            throw new OpenShiftValidationException("La duración del turno debe estar entre 15 y 960 minutos (actual: " + minutes + " min)");
        }

        if (lockVersion < 0) {
            throw new OpenShiftValidationException("lockVersion no puede ser negativo");
        }
    }

    public static OpenShift create(
            UUID organizationId,
            UUID scheduleId,
            UUID siteId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String note,
            UUID createdByUserId,
            Instant now
    ) {
        return new OpenShift(
                UUID.randomUUID(),
                organizationId,
                scheduleId,
                siteId,
                positionId,
                startsAt,
                endsAt,
                OpenShiftStatus.DISPONIBLE,
                note,
                createdByUserId,
                0L,
                now,
                now
        );
    }

    public OpenShift adjudicate(Instant now) {
        if (status != OpenShiftStatus.DISPONIBLE) {
            throw new OpenShiftClaimConflictException("Solo se pueden adjudicar ofertas en estado DISPONIBLE (estado actual: " + status + ").");
        }
        return new OpenShift(
                id,
                organizationId,
                scheduleId,
                siteId,
                positionId,
                startsAt,
                endsAt,
                OpenShiftStatus.ADJUDICADO,
                note,
                createdByUserId,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public boolean isExpired(Instant now) {
        return !startsAt.isAfter(now);
    }

    public boolean isAvailable() {
        return status == OpenShiftStatus.DISPONIBLE;
    }

    public long durationMinutes() {
        return Duration.between(startsAt, endsAt).toMinutes();
    }
}
