package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO para aplicar formalmente una corrección autorizada sobre una jornada o pausa de asistencia.
 */
public record ApplyAttendanceCorrectionDto(
        AttendanceCorrectionTargetField targetField,
        Instant newInstant,
        String reason,
        long expectedRecordLockVersion,
        long expectedRequestLockVersion,
        UUID attendanceBreakId,
        Long expectedBreakLockVersion,
        Instant newBreakEnd,
        String breakType
) {
    public ApplyAttendanceCorrectionDto(
            AttendanceCorrectionTargetField targetField,
            Instant newInstant,
            String reason,
            long expectedRecordLockVersion,
            long expectedRequestLockVersion
    ) {
        this(targetField, newInstant, reason, expectedRecordLockVersion, expectedRequestLockVersion, null, null, null, null);
    }
}
