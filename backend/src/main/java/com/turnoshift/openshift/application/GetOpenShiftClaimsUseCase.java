package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetOpenShiftClaimsUseCase {

    private final OpenShiftRepository openShiftRepository;
    private final OpenShiftClaimRepository openShiftClaimRepository;

    public GetOpenShiftClaimsUseCase(
            OpenShiftRepository openShiftRepository,
            OpenShiftClaimRepository openShiftClaimRepository
    ) {
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<OpenShiftClaimView> execute(UUID organizationId, UUID actorUserId, String userRole, UUID openShiftId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(openShiftId, "openShiftId no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(userRole) && !"ADMINISTRADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden consultar los postulantes a una oferta.");
        }

        // Validar que la oferta existe en la organización
        openShiftRepository.findById(organizationId, openShiftId)
                .orElseThrow(() -> new OpenShiftNotFoundException(openShiftId));

        return openShiftClaimRepository.findClaimsByOpenShift(organizationId, openShiftId);
    }
}
