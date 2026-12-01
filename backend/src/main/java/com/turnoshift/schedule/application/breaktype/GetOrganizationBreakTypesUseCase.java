package com.turnoshift.schedule.application.breaktype;

import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetOrganizationBreakTypesUseCase {

    private final OrganizationBreakTypeRepository repository;

    public GetOrganizationBreakTypesUseCase(OrganizationBreakTypeRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public List<OrganizationBreakType> execute(UUID organizationId, Boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return repository.findAll(organizationId, activeOnly);
    }
}
