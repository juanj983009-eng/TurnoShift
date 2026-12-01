package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar los turnos disponibles en la bolsa de cobertura.
 */
@Service
public class GetCoveragePoolShiftsUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final Clock clock;

    @Autowired
    public GetCoveragePoolShiftsUseCase(ShiftDropRequestRepository shiftDropRequestRepository, Clock clock) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<ShiftDropRequest> execute(UUID organizationId, UUID siteId) {
        return execute(organizationId, null, siteId);
    }

    @Transactional(readOnly = true)
    public List<ShiftDropRequest> execute(UUID organizationId, UUID candidateEmployeeId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Instant now = Instant.now(clock);
        List<ShiftDropRequest> available = shiftDropRequestRepository.findAvailableInPool(organizationId, siteId, now);
        if (candidateEmployeeId != null) {
            return available.stream()
                    .filter(d -> !d.titularEmployeeId().equals(candidateEmployeeId))
                    .toList();
        }
        return available;
    }
}
