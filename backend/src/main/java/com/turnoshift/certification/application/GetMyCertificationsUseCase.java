package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para que el usuario autenticado consulte sus propias acreditaciones.
 */
@Service
public class GetMyCertificationsUseCase {

    private final EmployeeCertificationRepository employeeCertificationRepository;

    public GetMyCertificationsUseCase(EmployeeCertificationRepository employeeCertificationRepository) {
        this.employeeCertificationRepository = Objects.requireNonNull(employeeCertificationRepository, "employeeCertificationRepository no puede ser nulo");
    }

    public List<EmployeeCertificationView> execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return employeeCertificationRepository.findViewsByEmployeeId(organizationId, employeeId);
    }
}
