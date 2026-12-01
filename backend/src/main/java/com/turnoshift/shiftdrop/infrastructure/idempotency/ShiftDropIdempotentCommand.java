package com.turnoshift.shiftdrop.infrastructure.idempotency;

import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Comando idempotente para las mutaciones de cesión unilateral de turnos y bolsa de cobertura (Bloque 5 / V41).
 */
public class ShiftDropIdempotentCommand<T> implements BusinessIdempotentCommand<T> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successStatus;
    private final Class<T> responseType;
    private final ObjectMapper objectMapper;

    public ShiftDropIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String method,
            String path,
            String canonicalPayload,
            int successStatus,
            Class<T> responseType,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.method = Objects.requireNonNull(method, "method no puede ser nulo");
        this.path = Objects.requireNonNull(path, "path no puede ser nulo");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload no puede ser nulo");
        this.successStatus = successStatus;
        this.responseType = Objects.requireNonNull(responseType, "responseType no puede ser nulo");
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
    public int httpStatus(T response) {
        return successStatus;
    }

    @Override
    public String sanitizeResponseBody(T response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error sanitizando respuesta de cesión de turno", e);
        }
    }

    @Override
    public T deserializeResponseBody(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, responseType);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta persistida de cesión de turno", e);
        }
    }

    public static String buildCreateDropCanonicalPayload(UUID assignmentId, String reasonNote) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, assignmentId != null ? assignmentId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, reasonNote != null ? reasonNote.trim() : "");
        return sb.toString();
    }

    public static String buildApplyClaimCanonicalPayload(String candidateNote) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, candidateNote != null ? candidateNote.trim() : "");
        return sb.toString();
    }

    public static String buildTransitionCanonicalPayload(Long expectedVersion, String reason) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, expectedVersion != null ? String.valueOf(expectedVersion) : "");
        BusinessFingerprintCalculator.appendField(sb, reason != null ? reason.trim() : "");
        return sb.toString();
    }

    public static String buildApproveCanonicalPayload(
            UUID claimId,
            long expectedDropVersion,
            long expectedClaimVersion,
            String fingerprint,
            String reason,
            Set<String> acknowledgedWarnings
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, claimId != null ? claimId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedDropVersion));
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedClaimVersion));
        BusinessFingerprintCalculator.appendField(sb, fingerprint != null ? fingerprint.trim() : "");
        BusinessFingerprintCalculator.appendField(sb, reason != null ? reason.trim() : "");
        if (acknowledgedWarnings != null) {
            acknowledgedWarnings.stream().sorted().forEach(w -> BusinessFingerprintCalculator.appendField(sb, w.toLowerCase()));
        }
        return sb.toString();
    }
}
