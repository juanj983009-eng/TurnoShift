package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetCertificationsUseCase {

    private final CertificationRepository certificationRepository;

    public GetCertificationsUseCase(CertificationRepository certificationRepository) {
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
    }

    public List<Certification> execute(UUID organizationId, Boolean activeFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return certificationRepository.findAll(organizationId, activeFilter);
    }
}
