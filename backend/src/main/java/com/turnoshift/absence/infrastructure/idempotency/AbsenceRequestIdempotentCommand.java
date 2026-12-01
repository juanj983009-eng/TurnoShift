package com.turnoshift.absence.infrastructure.idempotency;

import com.turnoshift.absence.infrastructure.web.dto.AbsenceRequestResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

public class AbsenceRequestIdempotentCommand implements BusinessIdempotentCommand<AbsenceRequestResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public AbsenceRequestIdempotentCommand(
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

    public static String buildCreateCanonicalPayload(String startsAt, String endsAt, String reasonCode, String explanation) {
        return (startsAt != null ? startsAt.trim() : "") + "|"
                + (endsAt != null ? endsAt.trim() : "") + "|"
                + (reasonCode != null ? reasonCode.trim().toUpperCase() : "") + "|"
                + (explanation != null ? explanation.trim() : "");
    }

    public static String buildActionCanonicalPayload(UUID requestId, String comment) {
        return (requestId != null ? requestId.toString() : "") + "|"
                + (comment != null ? comment.trim() : "");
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
    public int httpStatus(AbsenceRequestResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AbsenceRequestResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar AbsenceRequestResponse", e);
        }
    }

    @Override
    public AbsenceRequestResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, AbsenceRequestResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar AbsenceRequestResponse", e);
        }
    }
}
