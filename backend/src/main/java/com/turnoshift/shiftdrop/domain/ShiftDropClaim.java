package com.turnoshift.shiftdrop.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio que representa la postulación voluntaria de un colaborador
 * para cubrir una solicitud de cesión en la bolsa de cobertura.
 */
public record ShiftDropClaim(
        UUID id,
        UUID organizationId,
        UUID shiftDropId,
        UUID candidateEmployeeId,
        ShiftDropClaimStatus status,
        String candidateNote,
        String rejectionReason,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public ShiftDropClaim {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(shiftDropId, "shiftDropId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo");
        }
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
    }

    public static ShiftDropClaim create(
            UUID id,
            UUID organizationId,
            UUID shiftDropId,
            UUID candidateEmployeeId,
            String candidateNote,
            Instant now
    ) {
        return new ShiftDropClaim(
                Objects.requireNonNull(id, "id no puede ser nulo"),
                organizationId,
                shiftDropId,
                candidateEmployeeId,
                ShiftDropClaimStatus.PENDIENTE,
                candidateNote,
                null,
                0L,
                now,
                now
        );
    }

    public ShiftDropClaim approve(Instant now) {
        if (status != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden aprobar postulaciones en estado PENDIENTE (estado actual: " + status + ")"
            );
        }
        return new ShiftDropClaim(
                id,
                organizationId,
                shiftDropId,
                candidateEmployeeId,
                ShiftDropClaimStatus.APROBADA,
                candidateNote,
                rejectionReason,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropClaim reject(String reason, Instant now) {
        if (status != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden rechazar postulaciones en estado PENDIENTE (estado actual: " + status + ")"
            );
        }
        return new ShiftDropClaim(
                id,
                organizationId,
                shiftDropId,
                candidateEmployeeId,
                ShiftDropClaimStatus.RECHAZADA,
                candidateNote,
                reason,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropClaim discard(String reason, Instant now) {
        if (status != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden descartar postulaciones en estado PENDIENTE (estado actual: " + status + ")"
            );
        }
        return new ShiftDropClaim(
                id,
                organizationId,
                shiftDropId,
                candidateEmployeeId,
                ShiftDropClaimStatus.DESCARTADA,
                candidateNote,
                reason,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropClaim cancel(Instant now) {
        if (status != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden cancelar postulaciones en estado PENDIENTE (estado actual: " + status + ")"
            );
        }
        return new ShiftDropClaim(
                id,
                organizationId,
                shiftDropId,
                candidateEmployeeId,
                ShiftDropClaimStatus.CANCELADA,
                candidateNote,
                rejectionReason,
                lockVersion + 1,
                createdAt,
                now
        );
    }
}
