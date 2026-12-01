package com.turnoshift.vacation.infrastructure.idempotency;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import com.turnoshift.vacation.infrastructure.web.dto.VacationBalanceResponse;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente para mutaciones de saldo de vacaciones (asignación y ajuste administrativo).
 */
public class VacationBalanceIdempotentCommand implements BusinessIdempotentCommand<VacationBalanceResponse> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successHttpStatus;
    private final ObjectMapper objectMapper;

    public VacationBalanceIdempotentCommand(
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

    public static String buildCanonicalPayload(
            UUID employeeId,
            String action,
            Integer periodYear,
            BigDecimal totalDays,
            String reasonOrNotes
    ) {
        return (employeeId != null ? employeeId.toString() : "") + "|"
                + (action != null ? action.trim().toUpperCase() : "") + "|"
                + (periodYear != null ? periodYear.toString() : "") + "|"
                + (totalDays != null ? totalDays.stripTrailingZeros().toPlainString() : "") + "|"
                + (reasonOrNotes != null ? reasonOrNotes.trim() : "");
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
    public int httpStatus(VacationBalanceResponse response) {
        return successHttpStatus;
    }

    @Override
    public String sanitizeResponseBody(VacationBalanceResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar VacationBalanceResponse", e);
        }
    }

    @Override
    public VacationBalanceResponse deserializeResponseBody(String json) {
        try {
            return objectMapper.readValue(json, VacationBalanceResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Error al deserializar VacationBalanceResponse", e);
        }
    }
}
