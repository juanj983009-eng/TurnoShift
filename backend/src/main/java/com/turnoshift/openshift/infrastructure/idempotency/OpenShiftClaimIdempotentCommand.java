package com.turnoshift.openshift.infrastructure.idempotency;

import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftClaimResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para las operaciones de postulación y cancelación
 * de turnos abiertos por parte de colaboradores.
 */
public class OpenShiftClaimIdempotentCommand implements BusinessIdempotentCommand<OpenShiftClaimResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public OpenShiftClaimIdempotentCommand(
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

    public static String buildApplyCanonicalPayload(UUID openShiftId) {
        return openShiftId != null ? openShiftId.toString() : "";
    }

    public static String buildCancelCanonicalPayload(UUID claimId, String reason) {
        return buildCancelCanonicalPayload(claimId, reason, null);
    }

    public static String buildCancelCanonicalPayload(UUID claimId, String reason, Long expectedVersion) {
        return (claimId != null ? claimId.toString() : "") + "|"
                + (reason != null ? reason.trim() : "") + "|"
                + (expectedVersion != null ? expectedVersion.toString() : "");
    }

    public static String buildRejectCanonicalPayload(UUID claimId, Long expectedVersion, String reason) {
        return (claimId != null ? claimId.toString() : "") + "|"
                + (expectedVersion != null ? expectedVersion.toString() : "") + "|"
                + (reason != null ? reason.trim() : "");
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
    public int httpStatus(OpenShiftClaimResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(OpenShiftClaimResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar OpenShiftClaimResponse", e);
        }
    }

    @Override
    public OpenShiftClaimResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, OpenShiftClaimResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar OpenShiftClaimResponse", e);
        }
    }
}
