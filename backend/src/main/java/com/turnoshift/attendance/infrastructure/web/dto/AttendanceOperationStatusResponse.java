package com.turnoshift.attendance.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Consulta de estado de una operación de asistencia en el registro técnico api_operations.
 * Respeta el usuario, organización, retención y estados realmente existentes (IN_PROGRESS, COMPLETED, EXPIRED).
 */
public record AttendanceOperationStatusResponse(
        UUID idempotencyKey,
        String status,          // "IN_PROGRESS" | "COMPLETED" | "EXPIRED"
        String outcome,         // "SUCCEEDED" | "REJECTED" | null
        Integer httpStatus,
        AttendanceRecordResponse response,
        Instant completedAt,
        Instant expiresAt
) {
}
