package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para la mutación de requisitos de certificación por puesto.
 */
public class PositionRequirementsIdempotentCommand implements BusinessIdempotentCommand<PositionRequirementsExecutionResult> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final ObjectMapper objectMapper;

    public PositionRequirementsIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String method,
            String path,
            String canonicalPayload,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.method = Objects.requireNonNull(method, "method no puede ser nulo");
        this.path = Objects.requireNonNull(path, "path no puede ser nulo");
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
    public int httpStatus(PositionRequirementsExecutionResult response) {
        if (response instanceof PositionRequirementsExecutionResult.Success) {
            return 200;
        } else if (response instanceof PositionRequirementsExecutionResult.PositionNotFound ||
                   response instanceof PositionRequirementsExecutionResult.CertificationNotFound) {
            return 404;
        } else if (response instanceof PositionRequirementsExecutionResult.PositionStaleVersion ||
                   response instanceof PositionRequirementsExecutionResult.CertificationInactive) {
            return 409;
        }
        return 500;
    }

    @Override
    public String outcome(PositionRequirementsExecutionResult response) {
        return (response instanceof PositionRequirementsExecutionResult.Success) ? "SUCCEEDED" : "REJECTED";
    }

    @Override
    public String responseContentType(PositionRequirementsExecutionResult response) {
        return (response instanceof PositionRequirementsExecutionResult.Success) ? "application/json" : "application/problem+json";
    }

    @Override
    public String sanitizeResponseBody(PositionRequirementsExecutionResult response) {
        if (response instanceof PositionRequirementsExecutionResult.Success(var reqs)) {
            try {
                return objectMapper.writeValueAsString(reqs);
            } catch (Exception e) {
                throw new RuntimeException("Error sanitizando respuesta de requisitos de puesto", e);
            }
        } else if (response instanceof PositionRequirementsExecutionResult.PositionNotFound) {
            return """
                    {"type":"/problems/position-not-found","title":"Puesto no encontrado","status":404,"detail":"El puesto solicitado no existe o no pertenece a la organización.","code":"POSITION_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof PositionRequirementsExecutionResult.PositionStaleVersion) {
            return """
                    {"type":"/problems/concurrent-modification","title":"Conflicto de concurrencia","status":409,"detail":"El puesto fue modificado por otra operación concurrente.","code":"CONCURRENT_MODIFICATION","errors":[]}
                    """.strip();
        } else if (response instanceof PositionRequirementsExecutionResult.CertificationNotFound) {
            return """
                    {"type":"/problems/certification-not-found","title":"Certificación no encontrada","status":404,"detail":"Una o más certificaciones solicitadas no existen en la organización.","code":"CERTIFICATION_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof PositionRequirementsExecutionResult.CertificationInactive(var code)) {
            return ("""
                    {"type":"/problems/certification-inactive","title":"Certificación inactiva","status":409,"detail":"No se puede exigir la certificación inactiva: %s","code":"CERTIFICATION_INACTIVE","errors":[]}
                    """).formatted(code).strip();
        }
        throw new IllegalStateException("Resultado no reconocido: " + response);
    }

    @Override
    public PositionRequirementsExecutionResult deserializeResponseBody(String responseBody) {
        if (responseBody.contains("\"code\":\"POSITION_NOT_FOUND\"")) {
            return new PositionRequirementsExecutionResult.PositionNotFound();
        } else if (responseBody.contains("\"code\":\"CONCURRENT_MODIFICATION\"")) {
            return new PositionRequirementsExecutionResult.PositionStaleVersion();
        } else if (responseBody.contains("\"code\":\"CERTIFICATION_NOT_FOUND\"")) {
            return new PositionRequirementsExecutionResult.CertificationNotFound();
        } else if (responseBody.contains("\"code\":\"CERTIFICATION_INACTIVE\"")) {
            return new PositionRequirementsExecutionResult.CertificationInactive("");
        } else {
            try {
                PositionCertificationRequirementsResponse reqs =
                        objectMapper.readValue(responseBody, PositionCertificationRequirementsResponse.class);
                return new PositionRequirementsExecutionResult.Success(reqs);
            } catch (Exception e) {
                throw new RuntimeException("Error deserializando respuesta persistida de requisitos de puesto", e);
            }
        }
    }
}
