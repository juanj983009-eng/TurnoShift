package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationCodeAlreadyExistsException;
import com.turnoshift.certification.domain.CertificationRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class CreateCertificationUseCase {

    private final CertificationRepository certificationRepository;
    private final Clock clock;

    public CreateCertificationUseCase(CertificationRepository certificationRepository, Clock clock) {
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public Certification execute(
            UUID organizationId,
            String rawCode,
            String rawName,
            String rawDescription
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        Instant now = clock.instant();
        Certification certification = Certification.create(
                organizationId,
                rawCode,
                rawName,
                rawDescription,
                now
        );

        if (certificationRepository.findByCode(organizationId, certification.code()).isPresent()) {
            throw new CertificationCodeAlreadyExistsException(certification.code());
        }

        certificationRepository.insert(certification);
        return certification;
    }
}
