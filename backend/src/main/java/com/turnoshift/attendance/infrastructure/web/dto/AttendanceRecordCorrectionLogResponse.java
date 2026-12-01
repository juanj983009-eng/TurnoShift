package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para una entrada del historial inmutable de correcciones aplicadas a una jornada.
 */
public record AttendanceRecordCorrectionLogResponse(
        UUID id,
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
    public AttendanceRecordCorrectionLogResponse(
            UUID id,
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

    public static AttendanceRecordCorrectionLogResponse fromDomain(AttendanceRecordCorrectionLog log) {
        if (log == null) return null;
        return new AttendanceRecordCorrectionLogResponse(
                log.id(),
                log.attendanceRecordId(),
                log.correctionRequestId(),
                log.targetField(),
                log.previousValue(),
                log.newValue(),
                log.appliedByUserId(),
                log.appliedByDisplayName(),
                log.appliedAt(),
                log.reason(),
                log.attendanceBreakId(),
                log.previousEndValue(),
                log.newEndValue()
        );
    }
}
