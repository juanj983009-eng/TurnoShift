package com.turnoshift.assisted.infrastructure.idempotency;

import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

public class ApplyAssistedAssignmentIdempotentCommand implements BusinessIdempotentCommand<ScheduleDraftDetailResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String canonicalPayload;
    private final ObjectMapper objectMapper;

    public ApplyAssistedAssignmentIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String canonicalPayload,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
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
        return "POST";
    }

    @Override
    public String path() {
        return "/api/v1/planning/assisted-assignment/apply";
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
    public int httpStatus(ScheduleDraftDetailResponse response) {
        return 200;
    }

    @Override
    public String sanitizeResponseBody(ScheduleDraftDetailResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error serializando respuesta para idempotencia", e);
        }
    }

    @Override
    public ScheduleDraftDetailResponse deserializeResponseBody(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, ScheduleDraftDetailResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta almacenada para idempotencia", e);
        }
    }

    public static String buildCanonicalPayload(UUID draftId, long expectedDraftLockVersion, String previewFingerprintHex) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, draftId != null ? draftId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedDraftLockVersion));
        BusinessFingerprintCalculator.appendField(sb, previewFingerprintHex != null ? previewFingerprintHex.trim() : "");
        return sb.toString();
    }
}
