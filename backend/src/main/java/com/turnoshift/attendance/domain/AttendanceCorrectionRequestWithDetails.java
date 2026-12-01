package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Proyección enriquecida de una solicitud de corrección de asistencia con información
 * del colaborador, marcación original del registro, pausas y usuario revisor.
 */
public record AttendanceCorrectionRequestWithDetails(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        UUID attendanceRecordId,
        Instant recordClockInAt,
        Instant recordClockOutAt,
        AttendanceRecordStatus recordStatus,
        AttendanceCorrectionTargetField targetField,
        Instant proposedDateTime,
        String reason,
        AttendanceCorrectionRequestStatus status,
        UUID reviewedByUserId,
        String reviewerDisplayName,
        Instant reviewedAt,
        String reviewComment,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        long lockVersion,
        UUID attendanceBreakId,
        String breakType,
        Instant proposedBreakEnd,
        Instant currentBreakInAt,
        Instant currentBreakOutAt
) {
    public AttendanceCorrectionRequestWithDetails(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            String employeeCode,
            String employeeDisplayName,
            UUID attendanceRecordId,
            Instant recordClockInAt,
            Instant recordClockOutAt,
            AttendanceRecordStatus recordStatus,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            AttendanceCorrectionRequestStatus status,
            UUID reviewedByUserId,
            String reviewerDisplayName,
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
                employeeCode,
                employeeDisplayName,
                attendanceRecordId,
                recordClockInAt,
                recordClockOutAt,
                recordStatus,
                targetField,
                proposedDateTime,
                reason,
                status,
                reviewedByUserId,
                reviewerDisplayName,
                reviewedAt,
                reviewComment,
                createdByUserId,
                createdAt,
                updatedAt,
                lockVersion,
                null,
                null,
                null,
                null,
                null
        );
    }

    public AttendanceCorrectionRequestWithDetails {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(targetField, "targetField no puede ser nulo");
        Objects.requireNonNull(reason, "reason no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
    }
}
