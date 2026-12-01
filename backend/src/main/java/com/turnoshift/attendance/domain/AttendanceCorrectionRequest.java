package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio que representa una solicitud de revisión de marcación o pausa de asistencia
 * realizada por un colaborador para uno de sus registros de jornada propios.
 *
 * <p>Invariantes:
 * <ul>
 *   <li>Pertenece a un registro de asistencia del mismo colaborador y organización.</li>
 *   <li>Identifica de forma unívoca el campo u operación objetivo (ENTRADA, SALIDA, PAUSA_AGREGAR, PAUSA_INICIO, PAUSA_FIN, PAUSA_ANULAR).</li>
 *   <li>El motivo es obligatorio (no nulo, no en blanco, longitud máxima 500 caracteres).</li>
 *   <li>La fecha y hora propuesta es informativa y no reemplaza la marcación registrada.</li>
 *   <li>El cambio de estado (REVISADA o RECHAZADA) registra quién respondió y cuándo, bajo control de concurrencia optimista.</li>
 * </ul>
 */
public record AttendanceCorrectionRequest(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        UUID attendanceRecordId,
        AttendanceCorrectionTargetField targetField,
        Instant proposedDateTime,
        String reason,
        AttendanceCorrectionRequestStatus status,
        UUID reviewedByUserId,
        Instant reviewedAt,
        String reviewComment,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        long lockVersion,
        UUID attendanceBreakId,
        String breakType,
        Instant proposedBreakEnd
) {
    public AttendanceCorrectionRequest(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            AttendanceCorrectionRequestStatus status,
            UUID reviewedByUserId,
            Instant reviewedAt,
            String reviewComment,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        this(
                id,
                organizationId,
                employeeId,
                attendanceRecordId,
                targetField,
                proposedDateTime,
                reason,
                status,
                reviewedByUserId,
                reviewedAt,
                reviewComment,
                createdByUserId,
                createdAt,
                updatedAt,
                lockVersion,
                null,
                null,
                null
        );
    }

    public AttendanceCorrectionRequest {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(targetField, "targetField no puede ser nulo");
        Objects.requireNonNull(reason, "reason no puede ser nulo");
        if (reason.isBlank()) {
            throw new IllegalArgumentException("El motivo de la solicitud de corrección no puede estar vacío.");
        }
        if (reason.length() > 500) {
            throw new IllegalArgumentException("El motivo no puede exceder los 500 caracteres.");
        }
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo.");
        }
    }

    public static AttendanceCorrectionRequest createPending(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            UUID createdByUserId,
            Instant now
    ) {
        return createPending(
                id,
                organizationId,
                employeeId,
                attendanceRecordId,
                targetField,
                proposedDateTime,
                reason,
                createdByUserId,
                now,
                null,
                null,
                null
        );
    }

    public static AttendanceCorrectionRequest createPending(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            UUID createdByUserId,
            Instant now,
            UUID attendanceBreakId,
            String breakType,
            Instant proposedBreakEnd
    ) {
        Instant effectiveNow = now != null ? now : Instant.now();
        return new AttendanceCorrectionRequest(
                id != null ? id : UUID.randomUUID(),
                organizationId,
                employeeId,
                attendanceRecordId,
                targetField,
                proposedDateTime,
                reason.trim(),
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                createdByUserId,
                effectiveNow,
                effectiveNow,
                0L,
                attendanceBreakId,
                breakType,
                proposedBreakEnd
        );
    }

    public AttendanceCorrectionRequest markReviewed(
            UUID reviewedByUserId,
            Instant reviewedAt,
            String reviewComment
    ) {
        if (this.status != AttendanceCorrectionRequestStatus.PENDIENTE) {
            throw new IllegalStateException("Solo se pueden revisar solicitudes que se encuentren en estado PENDIENTE.");
        }
        Objects.requireNonNull(reviewedByUserId, "reviewedByUserId no puede ser nulo al revisar");
        Instant effectiveReviewedAt = reviewedAt != null ? reviewedAt : Instant.now();
        String trimmedComment = reviewComment != null && !reviewComment.isBlank() ? reviewComment.trim() : null;
        if (trimmedComment != null && trimmedComment.length() > 500) {
            throw new IllegalArgumentException("El comentario de revisión no puede exceder los 500 caracteres.");
        }
        return new AttendanceCorrectionRequest(
                this.id,
                this.organizationId,
                this.employeeId,
                this.attendanceRecordId,
                this.targetField,
                this.proposedDateTime,
                this.reason,
                AttendanceCorrectionRequestStatus.REVISADA,
                reviewedByUserId,
                effectiveReviewedAt,
                trimmedComment,
                this.createdByUserId,
                this.createdAt,
                effectiveReviewedAt,
                this.lockVersion + 1,
                this.attendanceBreakId,
                this.breakType,
                this.proposedBreakEnd
        );
    }

    public AttendanceCorrectionRequest markRejected(
            UUID reviewedByUserId,
            Instant reviewedAt,
            String reviewComment
    ) {
        if (this.status != AttendanceCorrectionRequestStatus.PENDIENTE) {
            throw new IllegalStateException("Solo se pueden rechazar solicitudes que se encuentren en estado PENDIENTE.");
        }
        Objects.requireNonNull(reviewedByUserId, "reviewedByUserId no puede ser nulo al rechazar");
        Instant effectiveReviewedAt = reviewedAt != null ? reviewedAt : Instant.now();
        String trimmedComment = reviewComment != null && !reviewComment.isBlank() ? reviewComment.trim() : null;
        if (trimmedComment != null && trimmedComment.length() > 500) {
            throw new IllegalArgumentException("El comentario de revisión no puede exceder los 500 caracteres.");
        }
        return new AttendanceCorrectionRequest(
                this.id,
                this.organizationId,
                this.employeeId,
                this.attendanceRecordId,
                this.targetField,
                this.proposedDateTime,
                this.reason,
                AttendanceCorrectionRequestStatus.RECHAZADA,
                reviewedByUserId,
                effectiveReviewedAt,
                trimmedComment,
                this.createdByUserId,
                this.createdAt,
                effectiveReviewedAt,
                this.lockVersion + 1,
                this.attendanceBreakId,
                this.breakType,
                this.proposedBreakEnd
        );
    }

    public AttendanceCorrectionRequest markApplied(
            UUID appliedByUserId,
            Instant appliedAt,
            String applicationReason
    ) {
        if (!this.status.canBeApplied()) {
            throw new IllegalStateException("Solo se pueden aplicar correcciones sobre solicitudes en estado PENDIENTE o REVISADA (estado actual: " + this.status + ").");
        }
        Objects.requireNonNull(appliedByUserId, "appliedByUserId no puede ser nulo al aplicar corrección");
        Instant effectiveAppliedAt = appliedAt != null ? appliedAt : Instant.now();
        String trimmedReason = applicationReason != null ? applicationReason.trim() : null;
        if (trimmedReason == null || trimmedReason.length() < 3) {
            throw new IllegalArgumentException("El motivo de la corrección es obligatorio (mínimo 3 caracteres).");
        }
        if (trimmedReason.length() > 500) {
            throw new IllegalArgumentException("El motivo de la corrección no puede exceder los 500 caracteres.");
        }
        return new AttendanceCorrectionRequest(
                this.id,
                this.organizationId,
                this.employeeId,
                this.attendanceRecordId,
                this.targetField,
                this.proposedDateTime,
                this.reason,
                AttendanceCorrectionRequestStatus.APLICADA,
                appliedByUserId,
                effectiveAppliedAt,
                trimmedReason,
                this.createdByUserId,
                this.createdAt,
                effectiveAppliedAt,
                this.lockVersion + 1,
                this.attendanceBreakId,
                this.breakType,
                this.proposedBreakEnd
        );
    }
}
