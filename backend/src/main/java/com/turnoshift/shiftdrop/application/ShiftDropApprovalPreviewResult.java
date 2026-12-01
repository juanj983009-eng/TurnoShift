package com.turnoshift.shiftdrop.application;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.domain.validation.ValidationWarning;

import java.util.List;
import java.util.UUID;

/**
 * Resultado de la previsualización de aprobación de cesión de turnos (Barrera 2 previa).
 */
public record ShiftDropApprovalPreviewResult(
        UUID shiftDropId,
        UUID claimId,
        UUID candidateEmployeeId,
        long dropVersion,
        long claimVersion,
        UUID policyVersionId,
        boolean canProceed,
        List<ValidationBlockingError> blockers,
        List<ValidationWarning> warnings,
        String validationFingerprint,
        boolean reasonRequired
) {}
