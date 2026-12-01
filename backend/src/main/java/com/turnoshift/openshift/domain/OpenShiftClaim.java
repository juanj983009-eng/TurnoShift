package com.turnoshift.openshift.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio inmutable que representa la postulación de un colaborador
 * a una oferta de turno abierto.
 */
public record OpenShiftClaim(
        UUID id,
        UUID organizationId,
        UUID openShiftId,
        UUID employeeId,
        OpenShiftClaimStatus status,
        String rejectionReason,
        String cancellationReason,
        UUID appliedChangeSetId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public OpenShiftClaim {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(openShiftId, "openShiftId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (lockVersion < 0) {
            throw new OpenShiftValidationException("lockVersion no puede ser negativo");
        }
    }

    public static OpenShiftClaim create(
            UUID organizationId,
            UUID openShiftId,
            UUID employeeId,
            Instant now
    ) {
        return new OpenShiftClaim(
                UUID.randomUUID(),
                organizationId,
                openShiftId,
                employeeId,
                OpenShiftClaimStatus.PENDIENTE,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }

    public OpenShiftClaim cancel(String reason, Instant now) {
        if (status != OpenShiftClaimStatus.PENDIENTE) {
            throw new OpenShiftClaimConflictException("Solo se pueden retirar postulaciones en estado PENDIENTE (estado actual: " + status + ").");
        }
        return new OpenShiftClaim(
                id,
                organizationId,
                openShiftId,
                employeeId,
                OpenShiftClaimStatus.CANCELADA,
                rejectionReason,
                reason,
                appliedChangeSetId,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public OpenShiftClaim approve(UUID changeSetId, Instant now) {
        if (status != OpenShiftClaimStatus.PENDIENTE) {
            throw new OpenShiftClaimConflictException("Solo se pueden aprobar postulaciones en estado PENDIENTE (estado actual: " + status + ").");
        }
        return new OpenShiftClaim(
                id,
                organizationId,
                openShiftId,
                employeeId,
                OpenShiftClaimStatus.APROBADA,
                rejectionReason,
                cancellationReason,
                changeSetId,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public OpenShiftClaim reject(String reason, Instant now) {
        if (status != OpenShiftClaimStatus.PENDIENTE) {
            throw new OpenShiftClaimConflictException("Solo se pueden rechazar postulaciones en estado PENDIENTE (estado actual: " + status + ").");
        }
        return new OpenShiftClaim(
                id,
                organizationId,
                openShiftId,
                employeeId,
                OpenShiftClaimStatus.RECHAZADA,
                reason,
                cancellationReason,
                appliedChangeSetId,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public boolean isPending() {
        return status == OpenShiftClaimStatus.PENDIENTE;
    }

    public boolean isRejected() {
        return status == OpenShiftClaimStatus.RECHAZADA;
    }

    public boolean isCancelled() {
        return status == OpenShiftClaimStatus.CANCELADA;
    }
}
