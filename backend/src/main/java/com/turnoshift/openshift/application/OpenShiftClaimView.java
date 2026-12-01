package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Proyección de lectura completa de una postulación a turno abierto,
 * enriquecida con los metadatos contextuales del turno, sede y puesto.
 */
public record OpenShiftClaimView(
        UUID id,
        UUID organizationId,
        UUID openShiftId,
        UUID employeeId,
        OpenShiftClaimStatus status,
        String rejectionReason,
        String cancellationReason,
        UUID appliedChangeSetId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt,
        UUID scheduleId,
        UUID siteId,
        String siteName,
        UUID positionId,
        String positionName,
        Instant startsAt,
        Instant endsAt,
        String shiftNote,
        OpenShiftStatus shiftStatus
) {
}
