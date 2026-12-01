package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationInactiveException;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.certification.domain.EmployeeCertification;
import com.turnoshift.certification.domain.EmployeeCertificationOverlapException;
import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.team.domain.Employee;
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
 * Caso de uso para otorgar una acreditación a un colaborador.
 *
 * <p>Coordina con el candado operacional de planificación para proteger cuadrantes publicados
 * y verifica que no existan periodos activos solapados para la misma certificación.
 */
@Service
public class GrantEmployeeCertificationUseCase {

    private final EmployeeRepository employeeRepository;
    private final CertificationRepository certificationRepository;
    private final EmployeeCertificationRepository employeeCertificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    public GrantEmployeeCertificationUseCase(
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
            UUID certificationId,
            LocalDate validFrom,
            LocalDate validUntil,
            UUID adminUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(adminUserId, "adminUserId no puede ser nulo");

        // 1. Candado operacional de planificación
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        // 2. Verificar existencia de colaborador en la organización
        Employee employee = employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        // 3. Verificar existencia de certificación en la organización
        Certification cert = certificationRepository.findById(organizationId, certificationId)
                .orElseThrow(() -> new CertificationNotFoundException(certificationId));

        // 4. Verificar que la certificación esté activa en el catálogo
        if (!cert.isActive()) {
            throw new CertificationInactiveException(cert.id(), cert.code());
        }

        // 5. Verificar que no exista solapamiento con otra acreditación activa de la misma certificación
        List<EmployeeCertification> activeAccreditations =
                employeeCertificationRepository.findActiveByEmployeeAndCertification(organizationId, employeeId, certificationId);

        for (EmployeeCertification existing : activeAccreditations) {
            if (CertificationValidityCalculator.doDatesOverlap(validFrom, validUntil, existing.validFrom(), existing.validUntil())) {
                throw new EmployeeCertificationOverlapException(validFrom, validUntil);
            }
        }

        // 6. Crear y persistir acreditación
        Instant now = clock.instant();
        EmployeeCertification ec = EmployeeCertification.grant(
                organizationId,
                employeeId,
                certificationId,
                validFrom,
                validUntil,
                now
        );
        employeeCertificationRepository.insert(ec);

        return new EmployeeCertificationView(
                ec.id(),
                ec.organizationId(),
                ec.employeeId(),
                ec.certificationId(),
                cert.code(),
                cert.name(),
                ec.validFrom(),
                ec.validUntil(),
                ec.status(),
                ec.revokedAt(),
                ec.revokedByUserId(),
                ec.revocationReason(),
                ec.lockVersion(),
                ec.createdAt(),
                ec.updatedAt()
        );
    }
}
