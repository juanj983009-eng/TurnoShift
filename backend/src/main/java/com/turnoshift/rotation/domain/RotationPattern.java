package com.turnoshift.rotation.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio que representa un patrón cíclico de rotación de N días de duración.
 * Garantiza completitud e índices consecutivos estrictos (0 a N - 1).
 */
public record RotationPattern(
        UUID id,
        UUID organizationId,
        UUID siteId,
        String name,
        String description,
        int cycleLengthDays,
        boolean isActive,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        List<RotationPatternDay> days
) {
    public RotationPattern {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");
        if (name.isBlank()) {
            throw new InvalidRotationPatternException("El nombre del patrón no puede estar en blanco");
        }
        if (cycleLengthDays < 1 || cycleLengthDays > 365) {
            throw new InvalidRotationPatternException("cycleLengthDays debe estar entre 1 y 365 días. Recibido: " + cycleLengthDays);
        }
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        days = (days == null) ? List.of() : List.copyOf(days);

        if (days.size() != cycleLengthDays) {
            throw new InvalidRotationPatternException(
                    "El número de días configurados (" + days.size() + ") no coincide con la longitud del ciclo (" + cycleLengthDays + ")"
            );
        }

        List<RotationPatternDay> sorted = days.stream()
                .sorted(Comparator.comparingInt(RotationPatternDay::dayIndex))
                .toList();

        for (int i = 0; i < cycleLengthDays; i++) {
            if (sorted.get(i).dayIndex() != i) {
                throw new InvalidRotationPatternException(
                        "Los índices de los días deben ser estrictamente consecutivos de 0 a " + (cycleLengthDays - 1) +
                        ". Encontrado índice " + sorted.get(i).dayIndex() + " en la posición " + i
                );
            }
        }
    }

    public RotationPatternDay getDay(int dayIndex) {
        if (dayIndex < 0 || dayIndex >= cycleLengthDays) {
            throw new IndexOutOfBoundsException("dayIndex " + dayIndex + " fuera de rango [0, " + (cycleLengthDays - 1) + "]");
        }
        return days.stream()
                .filter(d -> d.dayIndex() == dayIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Día con índice " + dayIndex + " no encontrado"));
    }
}
