package com.turnoshift.schedule.domain.template;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio que representa una plantilla de planificación semanal.
 * Almacena la estructura de turnos de una semana para ser proyectada en semanas futuras.
 */
public record PlanningTemplate(
        UUID id,
        UUID organizationId,
        UUID siteId,
        String name,
        String description,
        UUID sourcePublicationId,
        int shiftCount,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        List<PlanningTemplateShift> shifts
) {
    public PlanningTemplate {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");
        if (name.isBlank()) {
            throw new IllegalArgumentException("El nombre de la plantilla no puede estar en blanco");
        }
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        shifts = shifts == null ? List.of() : List.copyOf(shifts);
    }

    public static PlanningTemplate create(
            UUID organizationId,
            UUID siteId,
            String name,
            String description,
            UUID sourcePublicationId,
            UUID createdByUserId,
            Instant now,
            List<PlanningTemplateShift> shifts
    ) {
        UUID templateId = UUID.randomUUID();
        List<PlanningTemplateShift> boundShifts = shifts.stream()
                .map(s -> new PlanningTemplateShift(
                        s.id() != null ? s.id() : UUID.randomUUID(),
                        organizationId,
                        templateId,
                        s.startDayOffset(),
                        s.startTime(),
                        s.endDayOffset(),
                        s.endTime(),
                        s.durationMinutes(),
                        s.employeeId(),
                        s.positionId(),
                        now,
                        s.breaks()
                ))
                .toList();

        return new PlanningTemplate(
                templateId,
                organizationId,
                siteId,
                name.trim(),
                description != null && !description.isBlank() ? description.trim() : null,
                sourcePublicationId,
                boundShifts.size(),
                createdByUserId,
                now,
                now,
                boundShifts
        );
    }
}
