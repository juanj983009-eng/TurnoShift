package com.turnoshift.schedule.application.breaktype;

import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class CreateOrganizationBreakTypeUseCase {

    private final OrganizationBreakTypeRepository repository;

    public CreateOrganizationBreakTypeUseCase(OrganizationBreakTypeRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public OrganizationBreakType execute(
            UUID organizationId,
            String code,
            String name,
            boolean isComputable,
            boolean reducesCoverageDefault
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        OrganizationBreakType newBreakType = OrganizationBreakType.create(
                organizationId,
                code,
                name,
                isComputable,
                reducesCoverageDefault
        );
        return repository.create(newBreakType);
    }
}
