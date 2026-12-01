package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar el detalle de una cesión con sus postulaciones y eventos.
 */
@Service
public class GetShiftDropDetailUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;

    @Autowired
    public GetShiftDropDetailUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public ShiftDropDetailView execute(UUID organizationId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        ShiftDropRequest drop = shiftDropRequestRepository.findById(organizationId, dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        List<ShiftDropClaim> claims = shiftDropClaimRepository.findByShiftDropId(organizationId, dropId);
        List<ShiftDropEvent> events = shiftDropRequestRepository.findEventsByDropId(organizationId, dropId);

        return new ShiftDropDetailView(drop, claims, events);
    }
}
