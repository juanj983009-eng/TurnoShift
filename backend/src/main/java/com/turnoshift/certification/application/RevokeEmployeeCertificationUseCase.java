package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.EmployeeCertification;
import com.turnoshift.certification.domain.EmployeeCertificationNotFoundException;
import com.turnoshift.certification.domain.EmployeeCertificationOptimisticLockException;
import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.certification.domain.EmployeeCertificationRevokedException;
import com.turnoshift.certification.domain.InvalidEmployeeCertificationDataException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para revocar administrativamente una acreditación.
 *
 * <p>Exige motivo obligatorio de revocación, control de concurrencia optimista y candado
 * operacional de planificación.
 *
 * <p><b>Política de compromisos publicados:</b> Refleja de inmediato el estado administrativo
 * real (REVOKED) sin alterar ni borrar turnos publicados históricos ni vigentes. La evaluación de
 * compromisos que requieren regularización operativa queda identificada como dependencia de la Entrega 2.4.
 */
@Service
public class RevokeEmployeeCertificationUseCase {

    private final EmployeeRepository employeeRepository;
    private final CertificationRepository certificationRepository;
    private final EmployeeCertificationRepository employeeCertificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    public RevokeEmployeeCertificationUseCase(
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
            String reason,
            long expectedLockVersion,
            UUID adminUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(accreditationId, "accreditationId no puede ser nulo");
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

        // 4. Si ya está revocada, rechazar
        if (current.isRevoked()) {
            throw new EmployeeCertificationRevokedException(accreditationId);
        }

        // 5. Validar motivo obligatorio
        if (reason == null || reason.trim().isEmpty()) {
            throw new InvalidEmployeeCertificationDataException("El motivo de revocación es obligatorio.");
        }

        // 6. Aplicar revocación inmutable y actualizar en persistencia
        Instant now = clock.instant();
        EmployeeCertification revoked = current.revoke(adminUserId, reason, now);

        EmployeeCertification persisted = employeeCertificationRepository.update(revoked, expectedLockVersion)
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
