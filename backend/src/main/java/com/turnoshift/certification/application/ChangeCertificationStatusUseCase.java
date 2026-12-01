package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationOptimisticLockException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para alternar el estado activo/inactivo de una certificación.
 *
 * <p><b>Coordinación con Candado Operativo:</b> Adquiere el candado de planificación de la organización
 * para serializar cambios de catálogo con publicaciones y modificaciones de requisitos.
 *
 * <p><b>Invariante de integridad relacional:</b> Desactivar una certificación no elimina
 * sus asociaciones en {@code position_certification_requirements} ni altera publicaciones históricas.
 * La certificación permanece asociada al puesto para preservar la definición del perfil, pero
 * no podrá ser asignada como nuevo requisito en ningún puesto mientras permanezca inactiva.
 */
@Service
public class ChangeCertificationStatusUseCase {

    private final CertificationRepository certificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    @Autowired
    public ChangeCertificationStatusUseCase(
            CertificationRepository certificationRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
        this.planningOperationalLockPort = planningOperationalLockPort;
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public ChangeCertificationStatusUseCase(CertificationRepository certificationRepository, Clock clock) {
        this(certificationRepository, null, clock);
    }

    public Certification execute(
            UUID organizationId,
            UUID certificationId,
            boolean desiredActive,
            long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        if (planningOperationalLockPort != null) {
            planningOperationalLockPort.acquirePlanningLock(organizationId);
        }

        Certification existing = certificationRepository.findById(organizationId, certificationId)
                .orElseThrow(() -> new CertificationNotFoundException(certificationId));

        Instant now = clock.instant();
        Certification updated = existing.changeStatus(desiredActive, now);

        return certificationRepository.update(updated, expectedLockVersion)
                .orElseThrow(() -> new CertificationOptimisticLockException(certificationId, expectedLockVersion));
    }
}
