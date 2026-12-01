package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetMyOpenShiftClaimsUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;

    public GetMyOpenShiftClaimsUseCase(OpenShiftClaimRepository openShiftClaimRepository) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<OpenShiftClaimView> execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        if (!"COLABORADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo los colaboradores pueden consultar sus postulaciones personales.");
        }

        if (employeeId == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para consultar sus postulaciones.");
        }

        return openShiftClaimRepository.findClaimsByEmployee(organizationId, employeeId);
    }
}
