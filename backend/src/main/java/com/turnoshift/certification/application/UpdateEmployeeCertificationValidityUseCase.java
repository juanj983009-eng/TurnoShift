package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.certification.domain.EmployeeCertification;
import com.turnoshift.certification.domain.EmployeeCertificationNotFoundException;
import com.turnoshift.certification.domain.EmployeeCertificationOptimisticLockException;
import com.turnoshift.certification.domain.EmployeeCertificationOverlapException;
import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.certification.domain.EmployeeCertificationRevokedException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para modificar las fechas de vigencia de una acreditación existente.
 *
 * <p>Exige control de concurrencia optimista (expectedLockVersion), candado operacional de planificación
 * y previene reactivar acreditaciones revocadas o solapar periodos activos.
 */
@Service
public class UpdateEmployeeCertificationValidityUseCase {

    private final EmployeeRepository employeeRepository;
    private final CertificationRepository certificationRepository;
    private final EmployeeCertificationRepository employeeCertificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    public UpdateEmployeeCertificationValidityUseCase(
            EmployeeRepository employeeRepository,
            CertificationRepository certificationRepository,
            EmployeeCertificationRepository employeeCertificationRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
        this.employeeCertificationRepository = Objects.requireNonNull(employeeCertificationRepository, "employeeCertificationRepository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public EmployeeCertificationView execute(
            UUID organizationId,
            UUID employeeId,
            UUID accreditationId,
            LocalDate newValidFrom,
            LocalDate newValidUntil,
            long expectedLockVersion,
            UUID adminUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(accreditationId, "accreditationId no puede ser nulo");
        Objects.requireNonNull(newValidFrom, "newValidFrom no puede ser nulo");
        Objects.requireNonNull(adminUserId, "adminUserId no puede ser nulo");

        // 1. Candado operacional de planificación
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        // 2. Verificar existencia del colaborador
        employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        // 3. Obtener acreditación existente
        EmployeeCertification current = employeeCertificationRepository.findById(organizationId, accreditationId)
                .filter(ec -> ec.employeeId().equals(employeeId))
                .orElseThrow(() -> new EmployeeCertificationNotFoundException(accreditationId));

        // 4. Si ya está revocada, no se puede modificar su vigencia
        if (current.isRevoked()) {
            throw new EmployeeCertificationRevokedException(accreditationId);
        }

        // 5. Verificar que no se solape con otra acreditación activa del mismo colaborador y certificación
        List<EmployeeCertification> activeAccreditations =
                employeeCertificationRepository.findActiveByEmployeeAndCertification(organizationId, employeeId, current.certificationId());

        for (EmployeeCertification existing : activeAccreditations) {
            if (!existing.id().equals(accreditationId)) {
                if (CertificationValidityCalculator.doDatesOverlap(newValidFrom, newValidUntil, existing.validFrom(), existing.validUntil())) {
                    throw new EmployeeCertificationOverlapException(newValidFrom, newValidUntil);
                }
            }
        }

        // 6. Aplicar mutación inmutable y actualizar en persistencia
        Instant now = clock.instant();
        EmployeeCertification updated = current.updateValidity(newValidFrom, newValidUntil, now);

        EmployeeCertification persisted = employeeCertificationRepository.update(updated, expectedLockVersion)
                .orElseThrow(() -> new EmployeeCertificationOptimisticLockException(accreditationId, expectedLockVersion));

        Certification cert = certificationRepository.findById(organizationId, persisted.certificationId())
                .orElseThrow(() -> new CertificationNotFoundException(persisted.certificationId()));

        return new EmployeeCertificationView(
                persisted.id(),
                persisted.organizationId(),
                persisted.employeeId(),
                persisted.certificationId(),
                cert.code(),
                cert.name(),
                persisted.validFrom(),
                persisted.validUntil(),
                persisted.status(),
                persisted.revokedAt(),
                persisted.revokedByUserId(),
                persisted.revocationReason(),
                persisted.lockVersion(),
                persisted.createdAt(),
                persisted.updatedAt()
        );
    }
}
