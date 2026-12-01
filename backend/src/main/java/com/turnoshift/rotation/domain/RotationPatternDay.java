package com.turnoshift.rotation.domain;

import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Representa la definición de un día dentro de la secuencia abstracta de un patrón de rotación.
 * Puede ser un día de trabajo (WORK) diurno o nocturno (endDayOffset = 1), o un día libre/descanso (REST).
 */
public record RotationPatternDay(
        UUID id,
        int dayIndex,
        boolean isWorkDay,
        LocalTime startTime,
        int endDayOffset,
        LocalTime endTime,
        int durationMinutes,
        UUID positionId,
        List<RotationPatternDayBreak> breaks
) {
    public RotationPatternDay {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (dayIndex < 0) {
            throw new InvalidRotationPatternException("dayIndex debe ser mayor o igual a 0. Recibido: " + dayIndex);
        }
        breaks = (breaks == null) ? List.of() : List.copyOf(breaks);

        if (!isWorkDay) {
            if (startTime != null || endTime != null) {
                throw new InvalidRotationPatternException("Un día de descanso (REST) no puede tener horas de inicio ni de fin");
            }
            if (durationMinutes != 0) {
                throw new InvalidRotationPatternException("Un día de descanso (REST) debe tener durationMinutes = 0");
            }
            if (endDayOffset != 0) {
                throw new InvalidRotationPatternException("Un día de descanso (REST) debe tener endDayOffset = 0");
            }
            if (positionId != null) {
                throw new InvalidRotationPatternException("Un día de descanso (REST) no puede tener un puesto asignado");
            }
            if (!breaks.isEmpty()) {
                throw new InvalidRotationPatternException("Un día de descanso (REST) no puede contener pausas intrajornada");
            }
        } else {
            Objects.requireNonNull(startTime, "startTime no puede ser nulo para un día laborable");
            Objects.requireNonNull(endTime, "endTime no puede ser nulo para un día laborable");
            if (endDayOffset != 0 && endDayOffset != 1) {
                throw new InvalidRotationPatternException("endDayOffset debe ser 0 (mismo día) o 1 (cruce de medianoche). Recibido: " + endDayOffset);
            }
            int calculatedDuration = (endDayOffset * 1440) + (endTime.toSecondOfDay() / 60) - (startTime.toSecondOfDay() / 60);
            if (calculatedDuration <= 0) {
                throw new InvalidRotationPatternException(
                        "El intervalo del turno [" + startTime + " -> +" + endDayOffset + "d " + endTime + "] produce una duración inválida: " + calculatedDuration + " minutos"
                );
            }
            if (durationMinutes <= 0) {
                durationMinutes = calculatedDuration;
            } else if (durationMinutes != calculatedDuration) {
                throw new InvalidRotationPatternException(
                        "durationMinutes (" + durationMinutes + ") no coincide con la duración calculada (" + calculatedDuration + ")"
                );
            }

            // Validar pausas contenidas en el turno
            for (RotationPatternDayBreak b : breaks) {
                if (b.endOffsetMinutes() > durationMinutes) {
                    throw new InvalidRotationPatternException(
                            "La pausa '" + b.breakType() + "' (fin +" + b.endOffsetMinutes() + "m) desborda la duración del turno (" + durationMinutes + "m)"
                    );
                }
            }

            // Validar no solapamiento entre pausas del mismo día
            for (int i = 0; i < breaks.size(); i++) {
                RotationPatternDayBreak b1 = breaks.get(i);
                for (int j = i + 1; j < breaks.size(); j++) {
                    RotationPatternDayBreak b2 = breaks.get(j);
                    if (b1.overlaps(b2)) {
                        throw new InvalidRotationPatternException(
                                "Las pausas planificadas '" + b1.breakType() + "' y '" + b2.breakType() + "' se solapan en el día " + dayIndex + " del patrón"
                        );
                    }
                }
            }
        }
    }

    public static RotationPatternDay work(
            int dayIndex,
            LocalTime startTime,
            int endDayOffset,
            LocalTime endTime,
            UUID positionId,
            List<RotationPatternDayBreak> breaks
    ) {
        int duration = (endDayOffset * 1440) + (endTime.toSecondOfDay() / 60) - (startTime.toSecondOfDay() / 60);
        return new RotationPatternDay(
                UUID.randomUUID(),
                dayIndex,
                true,
                startTime,
                endDayOffset,
                endTime,
                duration,
                positionId,
                breaks
        );
    }

    public static RotationPatternDay rest(int dayIndex) {
        return new RotationPatternDay(
                UUID.randomUUID(),
                dayIndex,
                false,
                null,
                0,
                null,
                0,
                null,
                List.of()
        );
    }
}
