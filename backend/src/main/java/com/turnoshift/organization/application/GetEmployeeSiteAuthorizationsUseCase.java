package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SiteNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetEmployeeSiteAuthorizationsUseCase {

    private final SiteManagementRepository repository;

    public record EmployeeAuthorizationsResult(
            UUID employeeId,
            UUID homeSiteId,
            List<EmployeeSiteAuthorizationItem> authorizations
    ) {}

    public GetEmployeeSiteAuthorizationsUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public EmployeeAuthorizationsResult execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        UUID homeSiteId = repository.getEmployeeHomeSiteId(organizationId, employeeId)
                .orElseThrow(() -> new SiteNotFoundException(employeeId));

        List<EmployeeSiteAuthorizationItem> list = repository.getEmployeeAuthorizations(organizationId, employeeId);
        return new EmployeeAuthorizationsResult(employeeId, homeSiteId, list);
    }
}
