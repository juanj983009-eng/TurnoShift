package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropStatus;

import java.util.UUID;

/**
 * Resultado de la confirmación atómica de aprobación de cesión de turnos.
 */
public record ShiftDropApprovalResult(
        UUID shiftDropId,
        UUID claimId,
        UUID candidateEmployeeId,
        ShiftDropStatus status,
        UUID publicationId,
        int publicationNumber,
        UUID changeSetId,
        UUID newRevisionId,
        long dropVersion,
        long claimVersion
) {}
