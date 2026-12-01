package com.turnoshift.schedule.infrastructure.idempotency;

import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente genérico para las mutaciones de planificación semanal sobre api_operations.
 */
public class SchedulePlanningIdempotentCommand<T> implements BusinessIdempotentCommand<T> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final int successStatus;
    private final Class<T> responseType;
    private final ObjectMapper objectMapper;

    public SchedulePlanningIdempotentCommand(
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
            throw new RuntimeException("Error sanitizando respuesta de planificación", e);
        }
    }

    @Override
    public T deserializeResponseBody(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, responseType);
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta persistida de planificación", e);
        }
    }

    public static String buildCreateDraftCanonicalPayload(UUID siteId, String weekStart, boolean initFromCurrent) {
        return buildCreateDraftCanonicalPayload(siteId, weekStart, initFromCurrent, false, null);
    }

    public static String buildCreateDraftCanonicalPayload(
            UUID siteId,
            String weekStart,
            boolean initFromCurrent,
            boolean copyFromPreviousWeek,
            UUID expectedSourcePublicationId
    ) {
        return buildCreateDraftCanonicalPayload(siteId, weekStart, initFromCurrent, copyFromPreviousWeek, expectedSourcePublicationId, null);
    }

    public static String buildCreateDraftCanonicalPayload(
            UUID siteId,
            String weekStart,
            boolean initFromCurrent,
            boolean copyFromPreviousWeek,
            UUID expectedSourcePublicationId,
            UUID templateId
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, siteId.toString());
        BusinessFingerprintCalculator.appendField(sb, weekStart);
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(initFromCurrent));
        // Para compatibilidad retrospectiva estricta con claves de idempotencia anteriores a esta función,
        // solo se añaden los campos adicionales cuando efectivamente se copia desde la semana anterior o se usa plantilla.
        if (copyFromPreviousWeek) {
            BusinessFingerprintCalculator.appendField(sb, "true");
            BusinessFingerprintCalculator.appendField(sb, expectedSourcePublicationId != null ? expectedSourcePublicationId.toString() : "");
        }
        if (templateId != null) {
            BusinessFingerprintCalculator.appendField(sb, "template");
            BusinessFingerprintCalculator.appendField(sb, templateId.toString());
        }
        return sb.toString();
    }

    public static String buildCreatePlanningTemplateCanonicalPayload(
            UUID siteId,
            String name,
            String description,
            String sourceWeekStart
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, siteId != null ? siteId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, name != null ? name.trim() : "");
        BusinessFingerprintCalculator.appendField(sb, description != null ? description.trim() : "");
        BusinessFingerprintCalculator.appendField(sb, sourceWeekStart != null ? sourceWeekStart.trim() : "");
        return sb.toString();
    }

    public static String buildAddAssignmentCanonicalPayload(
            UUID employeeId, UUID positionId, String startsAt, String endsAt, long expectedLockVersion
    ) {
        return buildAddAssignmentCanonicalPayload(employeeId, positionId, startsAt, endsAt, expectedLockVersion, null);
    }

    public static String buildAddAssignmentCanonicalPayload(
            UUID employeeId, UUID positionId, String startsAt, String endsAt, long expectedLockVersion,
            java.util.List<com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto> breaks
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, positionId.toString());
        BusinessFingerprintCalculator.appendField(sb, startsAt);
        BusinessFingerprintCalculator.appendField(sb, endsAt);
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        if (breaks != null && !breaks.isEmpty()) {
            java.util.List<com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto> sorted = new java.util.ArrayList<>(breaks);
            sorted.sort(java.util.Comparator.comparing(com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto::breakStart));
            for (com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto b : sorted) {
                BusinessFingerprintCalculator.appendField(sb, b.breakType());
                BusinessFingerprintCalculator.appendField(sb, b.breakStart() != null ? b.breakStart().toString() : "");
                BusinessFingerprintCalculator.appendField(sb, b.breakEnd() != null ? b.breakEnd().toString() : "");
            }
        }
        return sb.toString();
    }

    public static String buildUpdateAssignmentCanonicalPayload(
            UUID draftAssignmentId, UUID employeeId, UUID positionId, String startsAt, String endsAt, long expectedLockVersion
    ) {
        return buildUpdateAssignmentCanonicalPayload(draftAssignmentId, employeeId, positionId, startsAt, endsAt, expectedLockVersion, null);
    }

    public static String buildUpdateAssignmentCanonicalPayload(
            UUID draftAssignmentId, UUID employeeId, UUID positionId, String startsAt, String endsAt, long expectedLockVersion,
            java.util.List<com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto> breaks
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, draftAssignmentId.toString());
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, positionId.toString());
        BusinessFingerprintCalculator.appendField(sb, startsAt);
        BusinessFingerprintCalculator.appendField(sb, endsAt);
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        if (breaks != null && !breaks.isEmpty()) {
            java.util.List<com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto> sorted = new java.util.ArrayList<>(breaks);
            sorted.sort(java.util.Comparator.comparing(com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto::breakStart));
            for (com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto b : sorted) {
                BusinessFingerprintCalculator.appendField(sb, b.breakType());
                BusinessFingerprintCalculator.appendField(sb, b.breakStart() != null ? b.breakStart().toString() : "");
                BusinessFingerprintCalculator.appendField(sb, b.breakEnd() != null ? b.breakEnd().toString() : "");
            }
        }
        return sb.toString();
    }

    public static String buildRemoveAssignmentCanonicalPayload(UUID draftAssignmentId, long expectedLockVersion) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, draftAssignmentId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        return sb.toString();
    }

    public static String buildDiscardDraftCanonicalPayload(UUID draftId, long expectedLockVersion) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, draftId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        return sb.toString();
    }

    public static String buildPublishDraftCanonicalPayload(
            UUID draftId,
            long expectedLockVersion,
            String validationFingerprint,
            boolean confirmEmptySchedule,
            java.util.Set<String> ackWarnings,
            String reason
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, draftId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        BusinessFingerprintCalculator.appendField(sb, validationFingerprint != null ? validationFingerprint : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(confirmEmptySchedule));
        String sortedAcks = ackWarnings != null
                ? ackWarnings.stream().sorted().reduce((a, b) -> a + "," + b).orElse("")
                : "";
        BusinessFingerprintCalculator.appendField(sb, sortedAcks);
        BusinessFingerprintCalculator.appendField(sb, reason != null ? reason : "");
        return sb.toString();
    }

    public static String buildCreateStaffingRequirementCanonicalPayload(
            UUID siteId,
            String weekStart,
            String requirementDate,
            UUID positionId,
            String startTime,
            String endTime,
            int minEmployees
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, siteId != null ? siteId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, weekStart != null ? weekStart : "");
        BusinessFingerprintCalculator.appendField(sb, requirementDate != null ? requirementDate : "");
        BusinessFingerprintCalculator.appendField(sb, positionId != null ? positionId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, startTime != null ? startTime : "");
        BusinessFingerprintCalculator.appendField(sb, endTime != null ? endTime : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(minEmployees));
        return sb.toString();
    }

    public static String buildUpdateStaffingRequirementCanonicalPayload(
            String requirementDate,
            UUID positionId,
            String startTime,
            String endTime,
            int minEmployees,
            long expectedLockVersion
    ) {
        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, requirementDate != null ? requirementDate : "");
        BusinessFingerprintCalculator.appendField(sb, positionId != null ? positionId.toString() : "");
        BusinessFingerprintCalculator.appendField(sb, startTime != null ? startTime : "");
        BusinessFingerprintCalculator.appendField(sb, endTime != null ? endTime : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(minEmployees));
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(expectedLockVersion));
        return sb.toString();
    }
}
