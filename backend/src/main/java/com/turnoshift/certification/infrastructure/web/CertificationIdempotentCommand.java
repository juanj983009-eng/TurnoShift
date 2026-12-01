package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para mutaciones sobre el catálogo de certificaciones.
 */
public class CertificationIdempotentCommand implements BusinessIdempotentCommand<CertificationExecutionResult> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final boolean isCreate;
    private final ObjectMapper objectMapper;

    public CertificationIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String method,
            String path,
            String canonicalPayload,
            boolean isCreate,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.method = Objects.requireNonNull(method, "method no puede ser nulo");
        this.path = Objects.requireNonNull(path, "path no puede ser nulo");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload no puede ser nulo");
        this.isCreate = isCreate;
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
    public int httpStatus(CertificationExecutionResult response) {
        if (response instanceof CertificationExecutionResult.Success) {
            return isCreate ? 201 : 200;
        } else if (response instanceof CertificationExecutionResult.NotFound) {
            return 404;
        } else if (response instanceof CertificationExecutionResult.CodeAlreadyExists) {
            return 409;
        } else if (response instanceof CertificationExecutionResult.StaleVersion) {
            return 409;
        }
        return 500;
    }

    @Override
    public String outcome(CertificationExecutionResult response) {
        return (response instanceof CertificationExecutionResult.Success) ? "SUCCEEDED" : "REJECTED";
    }

    @Override
    public String responseContentType(CertificationExecutionResult response) {
        return (response instanceof CertificationExecutionResult.Success) ? "application/json" : "application/problem+json";
    }

    @Override
    public String sanitizeResponseBody(CertificationExecutionResult response) {
        if (response instanceof CertificationExecutionResult.Success(var cert)) {
            try {
                return objectMapper.writeValueAsString(cert);
            } catch (Exception e) {
                throw new RuntimeException("Error sanitizando respuesta de certificación", e);
            }
        } else if (response instanceof CertificationExecutionResult.CodeAlreadyExists) {
            return """
                    {"type":"/problems/certification-code-already-exists","title":"Código de certificación duplicado","status":409,"detail":"El código de certificación ya existe en la organización.","code":"CERTIFICATION_CODE_ALREADY_EXISTS","errors":[]}
                    """.strip();
        } else if (response instanceof CertificationExecutionResult.NotFound) {
            return """
                    {"type":"/problems/certification-not-found","title":"Certificación no encontrada","status":404,"detail":"La certificación solicitada no existe o no pertenece a la organización.","code":"CERTIFICATION_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof CertificationExecutionResult.StaleVersion) {
            return """
                    {"type":"/problems/concurrent-modification","title":"Conflicto de concurrencia","status":409,"detail":"El recurso fue modificado por otra operación concurrente.","code":"CONCURRENT_MODIFICATION","errors":[]}
                    """.strip();
        }
        throw new IllegalStateException("Resultado no reconocido: " + response);
    }

    @Override
    public CertificationExecutionResult deserializeResponseBody(String responseBody) {
        if (responseBody.contains("\"code\":\"CERTIFICATION_CODE_ALREADY_EXISTS\"")) {
            return new CertificationExecutionResult.CodeAlreadyExists("");
        } else if (responseBody.contains("\"code\":\"CERTIFICATION_NOT_FOUND\"")) {
            return new CertificationExecutionResult.NotFound();
        } else if (responseBody.contains("\"code\":\"CONCURRENT_MODIFICATION\"")) {
            return new CertificationExecutionResult.StaleVersion();
        } else {
            try {
                CertificationResponse cert = objectMapper.readValue(responseBody, CertificationResponse.class);
                return new CertificationExecutionResult.Success(cert);
            } catch (Exception e) {
                throw new RuntimeException("Error deserializando respuesta persistida de certificación", e);
            }
        }
    }
}
