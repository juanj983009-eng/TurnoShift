package com.turnoshift.schedule.domain.breaktype;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Entidad de dominio que representa un tipo de pausa operativa dentro de una organización.
 */
public record OrganizationBreakType(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        boolean isComputable,
        boolean reducesCoverageDefault,
        boolean isActive,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9-_]{2,32}$");

    public OrganizationBreakType {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");

        String trimmedCode = code.trim();
        if (!CODE_PATTERN.matcher(trimmedCode).matches()) {
            throw new InvalidOrganizationBreakTypeDataException(
                    "El código del tipo de pausa debe tener entre 2 y 32 caracteres alfanuméricos en mayúsculas, guiones o guiones bajos."
            );
        }

        String trimmedName = name.trim();
        if (trimmedName.length() < 2 || trimmedName.length() > 100) {
            throw new InvalidOrganizationBreakTypeDataException(
                    "El nombre del tipo de pausa debe tener entre 2 y 100 caracteres."
            );
        }
    }

    public static OrganizationBreakType create(
            UUID organizationId,
            String code,
            String name,
            boolean isComputable,
            boolean reducesCoverageDefault
    ) {
        Instant now = Instant.now();
        return new OrganizationBreakType(
                UUID.randomUUID(),
                organizationId,
                code.trim().toUpperCase(),
                name.trim(),
                isComputable,
                reducesCoverageDefault,
                true,
                0L,
                now,
                now
        );
    }
}
