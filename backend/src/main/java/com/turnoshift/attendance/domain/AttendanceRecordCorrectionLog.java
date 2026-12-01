package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Registro inmutable de auditoría para una corrección autorizada aplicada sobre una marcación o pausa de asistencia.
 */
public record AttendanceRecordCorrectionLog(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        UUID attendanceRecordId,
        UUID correctionRequestId,
        AttendanceCorrectionTargetField targetField,
        Instant previousValue,
        Instant newValue,
        UUID appliedByUserId,
        String appliedByDisplayName,
        Instant appliedAt,
        String reason,
        UUID attendanceBreakId,
        Instant previousEndValue,
        Instant newEndValue
) {
    public AttendanceRecordCorrectionLog(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            UUID correctionRequestId,
            AttendanceCorrectionTargetField targetField,
            Instant previousValue,
            Instant newValue,
            UUID appliedByUserId,
            String appliedByDisplayName,
            Instant appliedAt,
            String reason
    ) {
        this(
                id,
                organizationId,
                employeeId,
                attendanceRecordId,
                correctionRequestId,
                targetField,
                previousValue,
                newValue,
                appliedByUserId,
                appliedByDisplayName,
                appliedAt,
                reason,
                null,
                null,
                null
        );
    }

    public AttendanceRecordCorrectionLog {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(correctionRequestId, "correctionRequestId no puede ser nulo");
        Objects.requireNonNull(targetField, "targetField no puede ser nulo");
        Objects.requireNonNull(appliedByUserId, "appliedByUserId no puede ser nulo");
        Objects.requireNonNull(appliedAt, "appliedAt no puede ser nulo");
        Objects.requireNonNull(reason, "reason no puede ser nulo");

        if (reason.trim().length() < 3) {
            throw new IllegalArgumentException("El motivo de la corrección debe contener al menos 3 caracteres.");
        }
    }
}
