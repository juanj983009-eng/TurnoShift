package com.turnoshift.attendance.infrastructure.idempotency;

import com.turnoshift.attendance.infrastructure.web.dto.AttendanceCorrectionRequestResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente para solicitudes de corrección de asistencia.
 */
public class AttendanceCorrectionIdempotentCommand implements BusinessIdempotentCommand<AttendanceCorrectionRequestResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public AttendanceCorrectionIdempotentCommand(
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

    public static String buildCreateCanonicalPayload(
            UUID attendanceRecordId,
            String targetField,
            String proposedDateTime,
            String reason
    ) {
        return buildCreateCanonicalPayload(attendanceRecordId, targetField, proposedDateTime, reason, null, null, null);
    }

    public static String buildCreateCanonicalPayload(
            UUID attendanceRecordId,
            String targetField,
            String proposedDateTime,
            String reason,
            UUID attendanceBreakId,
            String breakType,
            String proposedBreakEnd
    ) {
        return (attendanceRecordId != null ? attendanceRecordId.toString() : "")
                + "|" + (targetField != null ? targetField.trim().toUpperCase() : "")
                + "|" + (proposedDateTime != null ? proposedDateTime.trim() : "")
                + "|" + (reason != null ? reason.trim() : "")
                + "|" + (attendanceBreakId != null ? attendanceBreakId.toString() : "")
                + "|" + (breakType != null ? breakType.trim() : "")
                + "|" + (proposedBreakEnd != null ? proposedBreakEnd.trim() : "");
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
    public int httpStatus(AttendanceCorrectionRequestResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AttendanceCorrectionRequestResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error serializando AttendanceCorrectionRequestResponse", e);
        }
    }

    @Override
    public AttendanceCorrectionRequestResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, AttendanceCorrectionRequestResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando AttendanceCorrectionRequestResponse", e);
        }
    }
}
