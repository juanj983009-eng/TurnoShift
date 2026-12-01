package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class GetOpenShiftClaimByIdUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;

    public GetOpenShiftClaimByIdUseCase(OpenShiftClaimRepository openShiftClaimRepository) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public OpenShiftClaimView execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID claimId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        OpenShiftClaimView claimView = openShiftClaimRepository.findViewById(organizationId, claimId)
                .orElseThrow(() -> new OpenShiftClaimNotFoundException(claimId));

        if (!claimView.organizationId().equals(organizationId)) {
            throw new OpenShiftClaimNotFoundException(claimId);
        }

        // Si es COLABORADOR: solo ve sus propias postulaciones
        if ("COLABORADOR".equalsIgnoreCase(userRole)) {
            if (employeeId == null) {
                throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para consultar postulaciones.");
            }
            if (!claimView.employeeId().equals(employeeId)) {
                throw new OpenShiftClaimNotFoundException(claimId);
            }
        }

        return claimView;
    }
}
