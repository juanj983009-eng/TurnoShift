package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationRepository;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;

@Service
public class GetCertificationByIdUseCase {

    private final CertificationRepository certificationRepository;

    public GetCertificationByIdUseCase(CertificationRepository certificationRepository) {
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
    }

    public Certification execute(UUID organizationId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        return certificationRepository.findById(organizationId, certificationId)
                .orElseThrow(() -> new CertificationNotFoundException(certificationId));
    }
}
