package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para solicitudes de revisión/corrección de asistencia o pausas.
 */
public record AttendanceCorrectionRequestResponse(
        UUID id,
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        UUID attendanceRecordId,
        Instant recordClockInAt,
        Instant recordClockOutAt,
        String targetField,
        Instant proposedDateTime,
        String reason,
        String status,
        UUID reviewedByUserId,
        String reviewerDisplayName,
        Instant reviewedAt,
        String reviewComment,
        Instant createdAt,
        Instant updatedAt,
        long lockVersion,
        UUID attendanceBreakId,
        String breakType,
        Instant proposedBreakEnd,
        Instant currentBreakInAt,
        Instant currentBreakOutAt
) {
    public AttendanceCorrectionRequestResponse(
            UUID id,
            UUID employeeId,
            String employeeCode,
            String employeeDisplayName,
            UUID attendanceRecordId,
            Instant recordClockInAt,
            Instant recordClockOutAt,
            String targetField,
            Instant proposedDateTime,
            String reason,
            String status,
            UUID reviewedByUserId,
            String reviewerDisplayName,
            Instant reviewedAt,
            String reviewComment,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        this(
                id,
                employeeId,
                employeeCode,
                employeeDisplayName,
                attendanceRecordId,
                recordClockInAt,
                recordClockOutAt,
                targetField,
                proposedDateTime,
                reason,
                status,
                reviewedByUserId,
                reviewerDisplayName,
                reviewedAt,
                reviewComment,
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

    public static AttendanceCorrectionRequestResponse fromDomain(AttendanceCorrectionRequest r) {
        if (r == null) {
            return null;
        }
        return new AttendanceCorrectionRequestResponse(
                r.id(),
                r.employeeId(),
                null,
                null,
                r.attendanceRecordId(),
                null,
                null,
                r.targetField().name(),
                r.proposedDateTime(),
                r.reason(),
                r.status().name(),
                r.reviewedByUserId(),
                null,
                r.reviewedAt(),
                r.reviewComment(),
                r.createdAt(),
                r.updatedAt(),
                r.lockVersion(),
                r.attendanceBreakId(),
                r.breakType(),
                r.proposedBreakEnd(),
                null,
                null
        );
    }

    public static AttendanceCorrectionRequestResponse fromDetails(AttendanceCorrectionRequestWithDetails d) {
        if (d == null) {
            return null;
        }
        return new AttendanceCorrectionRequestResponse(
                d.id(),
                d.employeeId(),
                d.employeeCode(),
                d.employeeDisplayName(),
                d.attendanceRecordId(),
                d.recordClockInAt(),
                d.recordClockOutAt(),
                d.targetField().name(),
                d.proposedDateTime(),
                d.reason(),
                d.status().name(),
                d.reviewedByUserId(),
                d.reviewerDisplayName(),
                d.reviewedAt(),
                d.reviewComment(),
                d.createdAt(),
                d.updatedAt(),
                d.lockVersion(),
                d.attendanceBreakId(),
                d.breakType(),
                d.proposedBreakEnd(),
                d.currentBreakInAt(),
                d.currentBreakOutAt()
        );
    }
}
