package com.turnoshift.certification.application;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Detalle de un turno publicado oficial afectado por deficiencias de certificación.
 */
public record AffectedPublishedShiftDetail(
        @JsonProperty("scheduleId") UUID scheduleId,
        @JsonProperty("siteId") UUID siteId,
        @JsonProperty("siteName") String siteName,
        @JsonProperty("weekStart") LocalDate weekStart,
        @JsonProperty("assignmentId") UUID assignmentId,
        @JsonProperty("employeeId") UUID employeeId,
        @JsonProperty("employeeName") String employeeName,
        @JsonProperty("positionId") UUID positionId,
        @JsonProperty("positionName") String positionName,
        @JsonProperty("shiftStartsAt") Instant shiftStartsAt,
        @JsonProperty("shiftEndsAt") Instant shiftEndsAt,
        @JsonProperty("isStarted") boolean isStarted,
        @JsonProperty("requiresRegularization") boolean requiresRegularization,
        @JsonProperty("actionRequired") String actionRequired,
        @JsonProperty("violationCode") String violationCode,
        @JsonProperty("certificationId") UUID certificationId,
        @JsonProperty("certificationCode") String certificationCode
) {}
