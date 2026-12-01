package com.turnoshift.openshift.infrastructure.idempotency;

import com.turnoshift.openshift.infrastructure.web.dto.AdjudicationResultResponse;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Comando idempotente empresarial para la adjudicación y aprobación de turnos abiertos.
 */
public class OpenShiftAdjudicationIdempotentCommand implements BusinessIdempotentCommand<AdjudicationResultResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public OpenShiftAdjudicationIdempotentCommand(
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

    public static String buildApproveCanonicalPayload(
            Long expectedVersion,
            String validationFingerprint,
            String reason,
            Set<String> acks
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, expectedVersion != null ? expectedVersion.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, validationFingerprint != null ? validationFingerprint.trim().toLowerCase() : "");
        BusinessFingerprintCalculator.appendField(sb, reason != null ? reason.trim() : "");
        if (acks != null && !acks.isEmpty()) {
            TreeSet<String> sortedAcks = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            sortedAcks.addAll(acks);
            BusinessFingerprintCalculator.appendField(sb, String.join(",", sortedAcks));
        } else {
            BusinessFingerprintCalculator.appendField(sb, "");
        }
        return sb.toString();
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
    public int httpStatus(AdjudicationResultResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(AdjudicationResultResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar AdjudicationResultResponse", e);
        }
    }

    @Override
    public AdjudicationResultResponse deserializeResponseBody(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, AdjudicationResultResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar AdjudicationResultResponse", e);
        }
    }
}
