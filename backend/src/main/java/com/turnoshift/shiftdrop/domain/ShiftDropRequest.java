package com.turnoshift.shiftdrop.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Agregado raíz de solicitud de cesión unilateral de turnos publicados (Bloque 5).
 * Encapsula invariantes de negocio, restricciones de resolución y transiciones de estado.
 */
public class ShiftDropRequest {

    private final UUID id;
    private final UUID organizationId;
    private final UUID scheduleId;
    private final UUID siteId;
    private final UUID assignmentId;
    private final UUID sourcePublicationId;
    private final UUID sourceRevisionId;
    private final UUID titularEmployeeId;
    private final UUID positionId;
    private final Instant startsAt;
    private final Instant endsAt;
    private final ShiftDropStatus status;
    private final String reasonNote;
    private final Instant expiresAt;
    private final Instant resolvedAt;
    private final String resolutionNote;
    private final UUID adjudicatedClaimId;
    private final UUID appliedChangeSetId;
    private final long lockVersion;
    private final Instant createdAt;
    private final Instant updatedAt;

    public ShiftDropRequest(
            UUID id,
            UUID organizationId,
            UUID scheduleId,
            UUID siteId,
            UUID assignmentId,
            UUID sourcePublicationId,
            UUID sourceRevisionId,
            UUID titularEmployeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            ShiftDropStatus status,
            String reasonNote,
            Instant expiresAt,
            Instant resolvedAt,
            String resolutionNote,
            UUID adjudicatedClaimId,
            UUID appliedChangeSetId,
            long lockVersion,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = Objects.requireNonNull(id, "id no puede ser nulo");
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.scheduleId = Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        this.siteId = Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        this.assignmentId = Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        this.sourcePublicationId = Objects.requireNonNull(sourcePublicationId, "sourcePublicationId no puede ser nulo");
        this.sourceRevisionId = Objects.requireNonNull(sourceRevisionId, "sourceRevisionId no puede ser nulo");
        this.titularEmployeeId = Objects.requireNonNull(titularEmployeeId, "titularEmployeeId no puede ser nulo");
        this.positionId = Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        this.status = Objects.requireNonNull(status, "status no puede ser nulo");
        this.reasonNote = reasonNote;
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt no puede ser nulo");
        this.resolvedAt = resolvedAt;
        this.resolutionNote = resolutionNote;
        this.adjudicatedClaimId = adjudicatedClaimId;
        this.appliedChangeSetId = appliedChangeSetId;
        this.lockVersion = lockVersion;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (!startsAt.isBefore(endsAt)) {
            throw new ShiftDropConflictException("startsAt debe ser anterior a endsAt");
        }

        long durationMinutes = Duration.between(startsAt, endsAt).toMinutes();
        if (durationMinutes < 15 || durationMinutes > 960) {
            throw new ShiftDropConflictException(
                    "La duración del turno debe estar entre 15 y 960 minutos (duración actual: " + durationMinutes + " min)"
            );
        }

        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo");
        }

        // Validación de coherencia de resolución (coincide con chk_shift_drop_resolution en BD)
        if (status == ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            if (resolvedAt != null || appliedChangeSetId != null || adjudicatedClaimId != null) {
                throw new ShiftDropConflictException(
                        "Una solicitud DISPONIBLE_EN_BOLSA no puede tener resolvedAt, appliedChangeSetId ni adjudicatedClaimId"
                );
            }
        } else if (status == ShiftDropStatus.APROBADA) {
            if (resolvedAt == null || appliedChangeSetId == null || adjudicatedClaimId == null) {
                throw new ShiftDropConflictException(
                        "Una solicitud APROBADA debe tener resolvedAt, appliedChangeSetId y adjudicatedClaimId"
                );
            }
        } else {
            // RECHAZADA, RETIRADA, VENCIDA
            if (resolvedAt == null || appliedChangeSetId != null || adjudicatedClaimId != null) {
                throw new ShiftDropConflictException(
                        "Una solicitud " + status + " debe tener resolvedAt y no puede tener appliedChangeSetId ni adjudicatedClaimId"
                );
            }
        }
    }

    public static ShiftDropRequest create(
            UUID id,
            UUID organizationId,
            UUID scheduleId,
            UUID siteId,
            UUID assignmentId,
            UUID sourcePublicationId,
            UUID sourceRevisionId,
            UUID titularEmployeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String reasonNote,
            Instant expiresAt,
            Instant now
    ) {
        return new ShiftDropRequest(
                id,
                organizationId,
                scheduleId,
                siteId,
                assignmentId,
                sourcePublicationId,
                sourceRevisionId,
                titularEmployeeId,
                positionId,
                startsAt,
                endsAt,
                ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                reasonNote,
                expiresAt,
                null,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }

    public UUID id() { return id; }
    public UUID organizationId() { return organizationId; }
    public UUID scheduleId() { return scheduleId; }
    public UUID siteId() { return siteId; }
    public UUID assignmentId() { return assignmentId; }
    public UUID sourcePublicationId() { return sourcePublicationId; }
    public UUID sourceRevisionId() { return sourceRevisionId; }
    public UUID titularEmployeeId() { return titularEmployeeId; }
    public UUID positionId() { return positionId; }
    public Instant startsAt() { return startsAt; }
    public Instant endsAt() { return endsAt; }
    public ShiftDropStatus status() { return status; }
    public String reasonNote() { return reasonNote; }
    public Instant expiresAt() { return expiresAt; }
    public Instant resolvedAt() { return resolvedAt; }
    public String resolutionNote() { return resolutionNote; }
    public UUID adjudicatedClaimId() { return adjudicatedClaimId; }
    public UUID appliedChangeSetId() { return appliedChangeSetId; }
    public long lockVersion() { return lockVersion; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public boolean isTitular(UUID employeeId) {
        return titularEmployeeId.equals(employeeId);
    }

    public ShiftDropRequest approve(UUID winningClaimId, UUID appliedChangeSetId, String resolutionNote, Instant now) {
        if (status != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden aprobar solicitudes en estado DISPONIBLE_EN_BOLSA (estado actual: " + status + ")"
            );
        }
        if (isExpired(now)) {
            throw new ShiftDropExpiredException("La solicitud de cesión ha vencido porque la hora de expiración ha pasado");
        }
        Objects.requireNonNull(winningClaimId, "winningClaimId no puede ser nulo al aprobar");
        Objects.requireNonNull(appliedChangeSetId, "appliedChangeSetId no puede ser nulo al aprobar");

        return new ShiftDropRequest(
                id,
                organizationId,
                scheduleId,
                siteId,
                assignmentId,
                sourcePublicationId,
                sourceRevisionId,
                titularEmployeeId,
                positionId,
                startsAt,
                endsAt,
                ShiftDropStatus.APROBADA,
                reasonNote,
                expiresAt,
                now,
                resolutionNote,
                winningClaimId,
                appliedChangeSetId,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropRequest reject(String resolutionNote, Instant now) {
        if (status != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden rechazar solicitudes en estado DISPONIBLE_EN_BOLSA (estado actual: " + status + ")"
            );
        }

        return new ShiftDropRequest(
                id,
                organizationId,
                scheduleId,
                siteId,
                assignmentId,
                sourcePublicationId,
                sourceRevisionId,
                titularEmployeeId,
                positionId,
                startsAt,
                endsAt,
                ShiftDropStatus.RECHAZADA,
                reasonNote,
                expiresAt,
                now,
                resolutionNote,
                null,
                null,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropRequest withdraw(String resolutionNote, Instant now) {
        if (status != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new InvalidShiftDropActionException(
                    "Solo se pueden retirar solicitudes en estado DISPONIBLE_EN_BOLSA (estado actual: " + status + ")"
            );
        }

        return new ShiftDropRequest(
                id,
                organizationId,
                scheduleId,
                siteId,
                assignmentId,
                sourcePublicationId,
                sourceRevisionId,
                titularEmployeeId,
                positionId,
                startsAt,
                endsAt,
                ShiftDropStatus.RETIRADA,
                reasonNote,
                expiresAt,
                now,
                resolutionNote,
                null,
                null,
                lockVersion + 1,
                createdAt,
                now
        );
    }

    public ShiftDropRequest expire(Instant now) {
        if (!status.isPending()) {
            return this;
        }

        return new ShiftDropRequest(
                id,
                organizationId,
                scheduleId,
                siteId,
                assignmentId,
                sourcePublicationId,
                sourceRevisionId,
                titularEmployeeId,
                positionId,
                startsAt,
                endsAt,
                ShiftDropStatus.VENCIDA,
                reasonNote,
                expiresAt,
                now,
                "Vencida automáticamente por inicio del turno",
                null,
                null,
                lockVersion + 1,
                createdAt,
                now
        );
    }
}
