package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class CancelOpenShiftClaimUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;
    private final OpenShiftRepository openShiftRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    public CancelOpenShiftClaimUseCase(
            OpenShiftClaimRepository openShiftClaimRepository,
            OpenShiftRepository openShiftRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public OpenShiftClaimView execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID claimId,
            String cancellationReason
    ) {
        return execute(organizationId, userId, userRole, employeeId, claimId, cancellationReason, null);
    }

    @Transactional
    public OpenShiftClaimView execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID claimId,
            String cancellationReason,
            Long expectedVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        // 0. Candado operativo exclusivo por organización
        operationalLockPort.acquirePlanningLock(organizationId);

        // 1. Autorización de rol
        if (!"COLABORADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo los colaboradores pueden retirar sus postulaciones.");
        }

        // 2. Colaborador vinculado
        if (employeeId == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para gestionar postulaciones.");
        }

        // 3. Consulta de la postulación
        OpenShiftClaim claim = openShiftClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new OpenShiftClaimNotFoundException(claimId));

        if (!claim.organizationId().equals(organizationId) || !claim.employeeId().equals(employeeId)) {
            throw new OpenShiftClaimNotFoundException(claimId);
        }

        // 4. Verificación de versión esperada si fue provista explícitamente
        long versionToExpect = expectedVersion != null ? expectedVersion : claim.lockVersion();
        if (claim.lockVersion() != versionToExpect) {
            throw new OpenShiftClaimConflictException("La versión de la postulación (" + claim.lockVersion() + ") no coincide con la versión esperada (" + versionToExpect + ").");
        }

        // 5. Verificación de estado previo
        if (!claim.isPending()) {
            throw new OpenShiftClaimConflictException("Solo se pueden retirar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ").");
        }

        // 6. Verificación de tiempo sobre el turno asociado
        OpenShift shift = openShiftRepository.findById(organizationId, claim.openShiftId())
                .orElseThrow(() -> new OpenShiftNotFoundException(claim.openShiftId()));

        Instant now = Instant.now(clock);
        if (!shift.startsAt().isAfter(now)) {
            throw new OpenShiftValidationException("No es posible retirar una postulación desde el inicio del turno inclusive.");
        }

        // 7. Transición atómica con verificación de estado PENDIENTE y bloqueo optimista en base de datos
        boolean updated = openShiftClaimRepository.updateStatusWithOptimisticLock(
                organizationId,
                claimId,
                OpenShiftClaimStatus.PENDIENTE,
                OpenShiftClaimStatus.CANCELADA,
                cancellationReason,
                null,
                null,
                versionToExpect,
                now
        );

        if (!updated) {
            throw new OpenShiftClaimConflictException("La postulación ya no se encuentra en estado PENDIENTE o fue modificada concurrentemente.");
        }

        return openShiftClaimRepository.findViewById(organizationId, claimId)
                .orElseThrow(() -> new IllegalStateException("Error al recuperar la postulación cancelada"));
    }
}
