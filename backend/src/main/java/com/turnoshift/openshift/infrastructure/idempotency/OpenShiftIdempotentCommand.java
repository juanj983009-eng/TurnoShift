package com.turnoshift.openshift.infrastructure.idempotency;

import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftResponse;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para la creación de ofertas de turnos abiertos.
 */
public class OpenShiftIdempotentCommand implements BusinessIdempotentCommand<OpenShiftResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final ObjectMapper objectMapper;

    public OpenShiftIdempotentCommand(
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

    public static String buildCreateCanonicalPayload(
            UUID scheduleId,
            UUID siteId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String note
    ) {
        return (scheduleId != null ? scheduleId.toString() : "") + "|"
                + (siteId != null ? siteId.toString() : "") + "|"
                + (positionId != null ? positionId.toString() : "") + "|"
                + (startsAt != null ? startsAt.toString() : "") + "|"
                + (endsAt != null ? endsAt.toString() : "") + "|"
                + (note != null ? note.trim() : "");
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
    public int httpStatus(OpenShiftResponse response) {
        return 201;
    }

    @Override
    public String sanitizeResponseBody(OpenShiftResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error serializando respuesta de turno abierto para idempotencia", e);
        }
    }

    @Override
    public OpenShiftResponse deserializeResponseBody(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, OpenShiftResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta de turno abierto desde idempotencia", e);
        }
    }
}
