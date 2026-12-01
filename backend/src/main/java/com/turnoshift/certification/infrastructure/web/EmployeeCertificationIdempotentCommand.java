package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

public class EmployeeCertificationIdempotentCommand implements BusinessIdempotentCommand<EmployeeCertificationExecutionResult> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final boolean isCreate;
    private final ObjectMapper objectMapper;

    public EmployeeCertificationIdempotentCommand(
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
    public int httpStatus(EmployeeCertificationExecutionResult response) {
        if (response instanceof EmployeeCertificationExecutionResult.Success) {
            return isCreate ? 201 : 200;
        } else if (response instanceof EmployeeCertificationExecutionResult.EmployeeNotFound ||
                   response instanceof EmployeeCertificationExecutionResult.CertificationNotFound ||
                   response instanceof EmployeeCertificationExecutionResult.AccreditationNotFound) {
            return 404;
        } else if (response instanceof EmployeeCertificationExecutionResult.CertificationInactive ||
                   response instanceof EmployeeCertificationExecutionResult.AlreadyRevoked ||
                   response instanceof EmployeeCertificationExecutionResult.StaleVersion ||
                   response instanceof EmployeeCertificationExecutionResult.OverlapConflict) {
            return 409;
        }
        return 500;
    }

    @Override
    public String outcome(EmployeeCertificationExecutionResult response) {
        return (response instanceof EmployeeCertificationExecutionResult.Success) ? "SUCCEEDED" : "REJECTED";
    }

    @Override
    public String responseContentType(EmployeeCertificationExecutionResult response) {
        return (response instanceof EmployeeCertificationExecutionResult.Success) ? "application/json" : "application/problem+json";
    }

    @Override
    public String sanitizeResponseBody(EmployeeCertificationExecutionResult response) {
        if (response instanceof EmployeeCertificationExecutionResult.Success(var cert)) {
            try {
                return objectMapper.writeValueAsString(cert);
            } catch (Exception e) {
                throw new RuntimeException("Error sanitizando respuesta de acreditación", e);
            }
        } else if (response instanceof EmployeeCertificationExecutionResult.EmployeeNotFound) {
            return """
                    {"type":"/problems/employee-not-found","title":"Colaborador no encontrado","status":404,"detail":"El colaborador solicitado no existe o no pertenece a la organización.","code":"EMPLOYEE_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.CertificationNotFound) {
            return """
                    {"type":"/problems/certification-not-found","title":"Certificación no encontrada","status":404,"detail":"La certificación solicitada no existe o no pertenece a la organización.","code":"CERTIFICATION_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.CertificationInactive(var code)) {
            return ("""
                    {"type":"/problems/certification-inactive","title":"Certificación inactiva","status":409,"detail":"No se puede otorgar la certificación inactiva: %s","code":"CERTIFICATION_INACTIVE","errors":[]}
                    """).formatted(code).strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.AccreditationNotFound) {
            return """
                    {"type":"/problems/resource-not-found","title":"Acreditación no encontrada","status":404,"detail":"La acreditación solicitada no existe o no pertenece al colaborador.","code":"EMPLOYEE_CERTIFICATION_NOT_FOUND","errors":[]}
                    """.strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.AlreadyRevoked) {
            return """
                    {"type":"/problems/employee-certification-revoked","title":"Acreditación revocada","status":409,"detail":"La acreditación ya se encuentra revocada y no admite modificaciones.","code":"EMPLOYEE_CERTIFICATION_REVOKED","errors":[]}
                    """.strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.StaleVersion) {
            return """
                    {"type":"/problems/concurrent-modification","title":"Conflicto de concurrencia","status":409,"detail":"La acreditación fue modificada por otra operación concurrente.","code":"CONCURRENT_MODIFICATION","errors":[]}
                    """.strip();
        } else if (response instanceof EmployeeCertificationExecutionResult.OverlapConflict) {
            return """
                    {"type":"/problems/employee-certification-overlap","title":"Solapamiento de vigencia","status":409,"detail":"El periodo de vigencia propuesto se solapa con otra acreditación activa del colaborador.","code":"EMPLOYEE_CERTIFICATION_OVERLAP","errors":[]}
                    """.strip();
        }
        throw new IllegalStateException("Resultado no reconocido: " + response);
    }

    @Override
    public EmployeeCertificationExecutionResult deserializeResponseBody(String responseBody) {
        if (responseBody.contains("\"code\":\"EMPLOYEE_NOT_FOUND\"")) {
            return new EmployeeCertificationExecutionResult.EmployeeNotFound();
        } else if (responseBody.contains("\"code\":\"CERTIFICATION_NOT_FOUND\"")) {
            return new EmployeeCertificationExecutionResult.CertificationNotFound();
        } else if (responseBody.contains("\"code\":\"CERTIFICATION_INACTIVE\"")) {
            return new EmployeeCertificationExecutionResult.CertificationInactive("");
        } else if (responseBody.contains("\"code\":\"EMPLOYEE_CERTIFICATION_NOT_FOUND\"")) {
            return new EmployeeCertificationExecutionResult.AccreditationNotFound();
        } else if (responseBody.contains("\"code\":\"EMPLOYEE_CERTIFICATION_REVOKED\"")) {
            return new EmployeeCertificationExecutionResult.AlreadyRevoked();
        } else if (responseBody.contains("\"code\":\"CONCURRENT_MODIFICATION\"")) {
            return new EmployeeCertificationExecutionResult.StaleVersion();
        } else if (responseBody.contains("\"code\":\"EMPLOYEE_CERTIFICATION_OVERLAP\"")) {
            return new EmployeeCertificationExecutionResult.OverlapConflict();
        } else {
            try {
                EmployeeCertificationResponse cert = objectMapper.readValue(responseBody, EmployeeCertificationResponse.class);
                return new EmployeeCertificationExecutionResult.Success(cert);
            } catch (Exception e) {
                throw new RuntimeException("Error deserializando respuesta persistida de acreditación", e);
            }
        }
    }

    @Override
    public byte[] calculateFingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(schemaVersion().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(method.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(canonicalPayload.getBytes(StandardCharsets.UTF_8));
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Algoritmo SHA-256 no disponible", e);
        }
    }
}
