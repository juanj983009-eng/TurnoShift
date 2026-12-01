package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar las solicitudes de cesión creadas por el colaborador autenticado.
 */
@Service
public class GetMyShiftDropsUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;

    @Autowired
    public GetMyShiftDropsUseCase(ShiftDropRequestRepository shiftDropRequestRepository) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<ShiftDropRequest> execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        return shiftDropRequestRepository.findByTitularEmployee(organizationId, employeeId);
    }
}
