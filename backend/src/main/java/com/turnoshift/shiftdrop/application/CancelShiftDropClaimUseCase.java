package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Retiro voluntario (cancelación) de una postulación por parte del colaborador candidato.
 */
@Service
public class CancelShiftDropClaimUseCase {

    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final Clock clock;

    @Autowired
    public CancelShiftDropClaimUseCase(ShiftDropClaimRepository shiftDropClaimRepository, Clock clock) {
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public ShiftDropClaim execute(
            UUID organizationId,
            UUID userId,
            UUID candidateEmployeeId,
            UUID dropId,
            UUID claimId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        ShiftDropClaim claim = shiftDropClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new ShiftDropClaimNotFoundException(claimId));

        if (!claim.candidateEmployeeId().equals(candidateEmployeeId)) {
            throw new AccessDeniedException("No se puede cancelar una postulación perteneciente a otro colaborador");
        }

        if (!claim.shiftDropId().equals(dropId)) {
            throw new InvalidShiftDropActionException("La postulación no corresponde a la solicitud de cesión indicada");
        }

        if (claim.status() != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException("Solo se pueden cancelar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")");
        }

        Instant now = Instant.now(clock);
        ShiftDropClaim cancelled = claim.cancel(now);

        return shiftDropClaimRepository.updateStatusWithOptimisticLock(cancelled);
    }
}
