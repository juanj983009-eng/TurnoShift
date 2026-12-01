package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar las postulaciones realizadas por el colaborador autenticado.
 */
@Service
public class GetMyShiftClaimsUseCase {

    private final ShiftDropClaimRepository shiftDropClaimRepository;

    @Autowired
    public GetMyShiftClaimsUseCase(ShiftDropClaimRepository shiftDropClaimRepository) {
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<ShiftDropClaim> execute(UUID organizationId, UUID candidateEmployeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");
        return shiftDropClaimRepository.findByCandidateEmployeeId(organizationId, candidateEmployeeId);
    }
}
