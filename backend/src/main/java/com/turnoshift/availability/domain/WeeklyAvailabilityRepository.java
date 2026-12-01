package com.turnoshift.availability.domain;

import java.util.List;
import java.util.UUID;

/**
 * Puerto de persistencia para la disponibilidad recurrente semanal de los colaboradores.
 */
public interface WeeklyAvailabilityRepository {

    /**
     * Obtiene las franjas de disponibilidad semanal de un colaborador dentro de su organización.
     */
    List<WeeklyAvailabilitySlot> findByEmployee(UUID organizationId, UUID employeeId);

    /**
     * Reemplaza atómicamente el conjunto completo de franjas semanales de un colaborador.
     */
    void replaceSlots(UUID organizationId, UUID employeeId, List<WeeklyAvailabilitySlotCommand> slots);
}
