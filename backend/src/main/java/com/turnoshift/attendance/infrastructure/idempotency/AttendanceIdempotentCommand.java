package com.turnoshift.attendance.infrastructure.idempotency;

import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando de negocio idempotente para marcaciones de asistencia (clock-in / clock-out).
 */
public class AttendanceIdempotentCommand implements BusinessIdempotentCommand<AttendanceRecordResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public AttendanceIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String method,
            String path,
            String canonicalPayload,
            int successHttpStatus,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.method = Objects.requireNonNull(method, "method no puede ser nulo");
        this.path = Objects.requireNonNull(path, "path no puede ser nulo");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload no puede ser nulo");
        this.successHttpStatus = successHttpStatus;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    public static String buildClockInCanonicalPayload(UUID employeeId) {
        return (employeeId != null ? employeeId.toString() : "") + "|CLOCK_IN";
    }

    public static String buildClockOutCanonicalPayload(UUID employeeId, UUID attendanceRecordId) {
        return buildClockOutCanonicalPayload(employeeId, attendanceRecordId, false, null);
    }

    public static String buildClockOutCanonicalPayload(UUID employeeId, UUID attendanceRecordId, Boolean closeOpenBreak, UUID attendanceBreakId) {
        return (employeeId != null ? employeeId.toString() : "")
                + "|CLOCK_OUT|"
                + (attendanceRecordId != null ? attendanceRecordId.toString() : "")
                + (Boolean.TRUE.equals(closeOpenBreak) ? "|CLOSE_BREAK|" + (attendanceBreakId != null ? attendanceBreakId.toString() : "") : "");
    }

    @Override
    public UUID organizationId() {
        return organizationId;
    }

    @Override
    public UUID actorUserId() {
        return actorUserId;
    }

    @Override
    public UUID idempotencyKey() {
        return idempotencyKey;
    }

    @Override
    public String method() {
        return method;
    }

    @Override
    public String path() {
        return path;
    }

    @Override
    public String schemaVersion() {
        return "1.0";
    }

    @Override
    public String canonicalPayload() {
        return canonicalPayload;
    }

    @Override
    public int httpStatus(AttendanceRecordResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AttendanceRecordResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar AttendanceRecordResponse", e);
        }
    }

    @Override
    public AttendanceRecordResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, AttendanceRecordResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar AttendanceRecordResponse", e);
        }
    }
}
