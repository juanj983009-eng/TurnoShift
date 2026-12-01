package com.turnoshift.organization.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * DTO que describe una sede accesible para el usuario autenticado (ADMINISTRADOR o SUPERVISOR),
 * indicando si es sede principal y si su planificación se encuentra temporalmente bloqueada (Entrega 1.4).
 */
public record AccessibleSiteDto(
        UUID id,
        String code,
        String name,
        boolean isActive,
        boolean isPrimary,
        boolean isPlanningLocked
) {
    public AccessibleSiteDto {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");
    }
}
