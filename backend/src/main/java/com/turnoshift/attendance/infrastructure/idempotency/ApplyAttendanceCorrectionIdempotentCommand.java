package com.turnoshift.attendance.infrastructure.idempotency;

import com.turnoshift.attendance.infrastructure.web.dto.AttendanceCorrectionApplicationResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente para la aplicación autorizada de correcciones de asistencia.
 */
public class ApplyAttendanceCorrectionIdempotentCommand implements BusinessIdempotentCommand<AttendanceCorrectionApplicationResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public ApplyAttendanceCorrectionIdempotentCommand(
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

    public static String buildCanonicalPayload(
            UUID requestId,
            String targetField,
            Instant newInstant,
            String reason,
            long expectedRecordLockVersion,
            long expectedRequestLockVersion
    ) {
        return buildCanonicalPayload(requestId, targetField, newInstant, reason, expectedRecordLockVersion, expectedRequestLockVersion, null, null);
    }

    public static String buildCanonicalPayload(
            UUID requestId,
            String targetField,
            Instant newInstant,
            String reason,
            long expectedRecordLockVersion,
            long expectedRequestLockVersion,
            UUID attendanceBreakId,
            Long expectedBreakLockVersion
    ) {
        return buildCanonicalPayload(requestId, targetField, newInstant, reason, expectedRecordLockVersion, expectedRequestLockVersion, attendanceBreakId, expectedBreakLockVersion, null, null);
    }

    public static String buildCanonicalPayload(
            UUID requestId,
            String targetField,
            Instant newInstant,
            String reason,
            long expectedRecordLockVersion,
            long expectedRequestLockVersion,
            UUID attendanceBreakId,
            Long expectedBreakLockVersion,
            Instant newBreakEnd,
            String breakType
    ) {
        return (requestId != null ? requestId.toString() : "")
                + "|" + (targetField != null ? targetField.trim().toUpperCase() : "")
                + "|" + (newInstant != null ? newInstant.toString() : "")
                + "|" + (reason != null ? reason.trim() : "")
                + "|" + expectedRecordLockVersion
                + "|" + expectedRequestLockVersion
                + "|" + (attendanceBreakId != null ? attendanceBreakId.toString() : "")
                + "|" + (expectedBreakLockVersion != null ? expectedBreakLockVersion.toString() : "")
                + "|" + (newBreakEnd != null ? newBreakEnd.toString() : "")
                + "|" + (breakType != null ? breakType.trim().toUpperCase() : "");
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
    public int httpStatus(AttendanceCorrectionApplicationResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AttendanceCorrectionApplicationResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error serializando AttendanceCorrectionApplicationResponse", e);
        }
    }

    @Override
    public AttendanceCorrectionApplicationResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, AttendanceCorrectionApplicationResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando AttendanceCorrectionApplicationResponse", e);
        }
    }
}
