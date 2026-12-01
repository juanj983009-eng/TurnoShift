package com.turnoshift.team.infrastructure.web;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import com.turnoshift.team.domain.ImportBatchResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para la importación masiva y atómica de colaboradores desde Excel.
 *
 * <p>Invariante de privacidad y persistencia:
 * <ul>
 *   <li>La huella canónica se calcula sobre las filas parseadas y normalizadas.</li>
 *   <li>La respuesta persistida almacena exclusivamente el JSON terminal {@code {"importedCount": N}}.</li>
 *   <li>Nunca se persisten bytes de archivo ni datos personales en {@code api_operations}.</li>
 * </ul>
 */
public class ImportEmployeesIdempotentCommand implements BusinessIdempotentCommand<ImportBatchResult> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String canonicalPayload;
    private final ObjectMapper objectMapper;

    public ImportEmployeesIdempotentCommand(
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
        return "/api/v1/employees/import";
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
    public int httpStatus(ImportBatchResult response) {
        return 201;
    }

    @Override
    public String outcome(ImportBatchResult response) {
        return "SUCCEEDED";
    }

    @Override
    public String responseContentType() {
        return "application/json";
    }

    @Override
    public String sanitizeResponseBody(ImportBatchResult response) {
        try {
            return objectMapper.writeValueAsString(ImportEmployeesResponse.from(response));
        } catch (Exception e) {
            throw new RuntimeException("Error serializando respuesta persistida de importación", e);
        }
    }

    @Override
    public ImportBatchResult deserializeResponseBody(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            if (root != null && root.isObject() && root.has("importedCount")) {
                int count = root.get("importedCount").asInt();
                return new ImportBatchResult(count);
            }
            throw new IllegalArgumentException("Estructura JSON no reconocida para respuesta persistida de importación");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta persistida de importación", e);
        }
    }
}
