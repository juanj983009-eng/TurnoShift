package com.turnoshift.availability.application;

import com.turnoshift.availability.domain.InvalidAvailabilityException;
import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlotCommand;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso para registrar o actualizar la disponibilidad habitual semanal de un colaborador.
 * Permite múltiples franjas por día (p. ej. turnos partidos) y rechaza franjas solapadas.
 */
public class UpdateWeeklyAvailabilityUseCase {

    private static final String[] DAY_NAMES = {
            "", "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"
    };

    private final WeeklyAvailabilityRepository repository;

    public UpdateWeeklyAvailabilityUseCase(WeeklyAvailabilityRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public List<WeeklyAvailabilitySlot> execute(UUID organizationId, UUID employeeId, List<WeeklyAvailabilitySlotCommand> slots) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(slots, "slots no puede ser nulo");

        // Agrupar franjas por día de la semana y verificar solapamientos
        Map<Integer, List<WeeklyAvailabilitySlotCommand>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(WeeklyAvailabilitySlotCommand::dayOfWeek));

        List<WeeklyAvailabilitySlotCommand> sortedAllSlots = new ArrayList<>();

        for (Map.Entry<Integer, List<WeeklyAvailabilitySlotCommand>> entry : slotsByDay.entrySet()) {
            int day = entry.getKey();
            List<WeeklyAvailabilitySlotCommand> daySlots = new ArrayList<>(entry.getValue());
            daySlots.sort(Comparator.comparing(WeeklyAvailabilitySlotCommand::startTime));

            for (int i = 0; i < daySlots.size() - 1; i++) {
                WeeklyAvailabilitySlotCommand current = daySlots.get(i);
                WeeklyAvailabilitySlotCommand next = daySlots.get(i + 1);

                // Solapamiento: el inicio de la siguiente es anterior al fin de la actual
                if (next.startTime().isBefore(current.endTime())) {
                    String dayName = (day >= 1 && day <= 7) ? DAY_NAMES[day] : ("Día " + day);
                    throw new InvalidAvailabilityException(String.format(
                            "Las franjas horarias del %s se solapan: %s-%s y %s-%s.",
                            dayName, current.startTime(), current.endTime(), next.startTime(), next.endTime()
                    ));
                }
            }

            sortedAllSlots.addAll(daySlots);
        }

        // Ordenar globalmente por día y hora de inicio
        sortedAllSlots.sort(Comparator.comparingInt(WeeklyAvailabilitySlotCommand::dayOfWeek)
                .thenComparing(WeeklyAvailabilitySlotCommand::startTime));

        repository.replaceSlots(organizationId, employeeId, sortedAllSlots);
        return repository.findByEmployee(organizationId, employeeId);
    }
}
