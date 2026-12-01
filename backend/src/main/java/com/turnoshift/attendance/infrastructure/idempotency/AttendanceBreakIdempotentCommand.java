package com.turnoshift.attendance.infrastructure.idempotency;

import com.turnoshift.attendance.infrastructure.web.dto.AttendanceBreakResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando de negocio idempotente para pausas de asistencia intrajornada (break-in / break-out).
 */
public class AttendanceBreakIdempotentCommand implements BusinessIdempotentCommand<AttendanceBreakResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public AttendanceBreakIdempotentCommand(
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

    public static String buildBreakInCanonicalPayload(UUID employeeId, UUID attendanceRecordId, String breakType) {
        return (employeeId != null ? employeeId.toString() : "")
                + "|BREAK_IN|"
                + (attendanceRecordId != null ? attendanceRecordId.toString() : "")
                + "|"
                + (breakType != null ? breakType.trim().toUpperCase() : "");
    }

    public static String buildBreakOutCanonicalPayload(UUID employeeId, UUID attendanceRecordId, UUID attendanceBreakId) {
        return (employeeId != null ? employeeId.toString() : "")
                + "|BREAK_OUT|"
                + (attendanceRecordId != null ? attendanceRecordId.toString() : "")
                + "|"
                + (attendanceBreakId != null ? attendanceBreakId.toString() : "");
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
    public int httpStatus(AttendanceBreakResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AttendanceBreakResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar AttendanceBreakResponse", e);
        }
    }

    @Override
    public AttendanceBreakResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, AttendanceBreakResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar AttendanceBreakResponse", e);
        }
    }
}
