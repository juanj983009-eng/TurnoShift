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
 * Caso de uso: Rechazo de la postulación de un candidato específico por parte del supervisor.
 * La solicitud de cesión continúa abierta en bolsa para evaluar a otros candidatos.
 */
@Service
public class RejectShiftDropClaimUseCase {

    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final Clock clock;

    @Autowired
    public RejectShiftDropClaimUseCase(ShiftDropClaimRepository shiftDropClaimRepository, Clock clock) {
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public ShiftDropClaim execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID dropId,
            UUID claimId,
            String rejectionReason
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(userRole, "userRole no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(userRole) && !"ADMINISTRADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden rechazar postulaciones de colaboradores");
        }

        ShiftDropClaim claim = shiftDropClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new ShiftDropClaimNotFoundException(claimId));

        if (!claim.shiftDropId().equals(dropId)) {
            throw new InvalidShiftDropActionException("La postulación no corresponde a la solicitud de cesión indicada");
        }

        if (claim.status() != ShiftDropClaimStatus.PENDIENTE) {
            throw new InvalidShiftDropActionException("Solo se pueden rechazar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")");
        }

        Instant now = Instant.now(clock);
        String reason = (rejectionReason != null && !rejectionReason.isBlank()) ? rejectionReason : "Rechazado por criterio del supervisor";
        ShiftDropClaim rejected = claim.reject(reason, now);

        return shiftDropClaimRepository.updateStatusWithOptimisticLock(rejected);
    }
}
