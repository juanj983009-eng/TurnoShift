package com.turnoshift.schedule.application.breaktype;

import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class ChangeOrganizationBreakTypeStatusUseCase {

    private final OrganizationBreakTypeRepository repository;

    public ChangeOrganizationBreakTypeStatusUseCase(OrganizationBreakTypeRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public OrganizationBreakType execute(
            UUID organizationId,
            UUID id,
            boolean isActive,
            long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        return repository.changeStatus(organizationId, id, isActive, expectedLockVersion);
    }
}
