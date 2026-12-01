package com.turnoshift.absence.application;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class GetAbsenceRequestsUseCase {

    private final AbsenceRequestRepository repository;

    public GetAbsenceRequestsUseCase(AbsenceRequestRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public Optional<AbsenceRequest> getById(UUID organizationId, UUID requestId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requestId, "requestId no puede ser nulo");
        return repository.findById(organizationId, requestId);
    }

    public List<AbsenceRequest> listByEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        return repository.findByEmployee(organizationId, employeeId);
    }

    public List<AbsenceRequest> listByOrganization(UUID organizationId, AbsenceRequestStatus status, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return repository.findByOrganization(organizationId, status, employeeId);
    }
}
