package com.turnoshift.schedule.application.breaktype;

import com.turnoshift.schedule.domain.breaktype.InvalidOrganizationBreakTypeDataException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeNotFoundException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class UpdateOrganizationBreakTypeUseCase {

    private final OrganizationBreakTypeRepository repository;

    public UpdateOrganizationBreakTypeUseCase(OrganizationBreakTypeRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public OrganizationBreakType execute(
            UUID organizationId,
            UUID id,
            String name,
            boolean isComputable,
            boolean reducesCoverageDefault,
            long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");

        String trimmedName = name.trim();
        if (trimmedName.length() < 2 || trimmedName.length() > 100) {
            throw new InvalidOrganizationBreakTypeDataException(
                    "El nombre del tipo de pausa debe tener entre 2 y 100 caracteres."
            );
        }

        OrganizationBreakType existing = repository.findById(organizationId, id)
                .orElseThrow(() -> new OrganizationBreakTypeNotFoundException("Tipo de pausa no encontrado: " + id));

        OrganizationBreakType updated = new OrganizationBreakType(
                existing.id(),
                existing.organizationId(),
                existing.code(),
                trimmedName,
                isComputable,
                reducesCoverageDefault,
                existing.isActive(),
                existing.lockVersion(),
                existing.createdAt(),
                existing.updatedAt()
        );

        return repository.update(updated, expectedLockVersion);
    }
}
