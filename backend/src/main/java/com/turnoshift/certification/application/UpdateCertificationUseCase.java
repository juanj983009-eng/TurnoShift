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

@Service
public class UpdateCertificationUseCase {

    private final CertificationRepository certificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    @Autowired
    public UpdateCertificationUseCase(
            CertificationRepository certificationRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
        this.planningOperationalLockPort = planningOperationalLockPort;
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public UpdateCertificationUseCase(CertificationRepository certificationRepository, Clock clock) {
        this(certificationRepository, null, clock);
    }

    public Certification execute(
            UUID organizationId,
            UUID certificationId,
            String newName,
            String newDescription,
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
        Certification updated = existing.update(newName, newDescription, now);

        return certificationRepository.update(updated, expectedLockVersion)
                .orElseThrow(() -> new CertificationOptimisticLockException(certificationId, expectedLockVersion));
    }
}
