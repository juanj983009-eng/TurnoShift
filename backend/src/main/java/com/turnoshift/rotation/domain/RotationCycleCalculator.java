package com.turnoshift.rotation.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;

/**
 * Calculador determinista y puro de ciclos de rotación.
 * Resuelve la correspondencia entre fechas civiles del calendario y el índice del patrón
 * mediante aritmética modular euclidiana (Math.floorMod), garantizando soporte uniforme
 * tanto para fechas posteriores como anteriores a la fecha de anclaje.
 */
public final class RotationCycleCalculator {

    private RotationCycleCalculator() {
    }

    /**
     * Calcula el índice de día en el ciclo (de 0 a cycleLengthDays - 1) para una fecha objetivo.
     * Utiliza módulo euclidiano para producir siempre un residuo no negativo, incluso cuando
     * targetDate es anterior a anchorDate.
     *
     * @param anchorDate      Fecha civil de anclaje (día 0 del ciclo si phaseOffsetDays = 0).
     * @param phaseOffsetDays Desfase de días asignado al colaborador (>= 0).
     * @param cycleLengthDays Longitud total del ciclo en días (> 0).
     * @param targetDate      Fecha civil objetivo a evaluar.
     * @return Índice de día en el patrón [0, cycleLengthDays - 1].
     */
    public static int calculateDayIndex(LocalDate anchorDate, int phaseOffsetDays, int cycleLengthDays, LocalDate targetDate) {
        Objects.requireNonNull(anchorDate, "anchorDate no puede ser nulo");
        Objects.requireNonNull(targetDate, "targetDate no puede ser nulo");
        if (cycleLengthDays <= 0) {
            throw new IllegalArgumentException("cycleLengthDays debe ser mayor a 0");
        }
        if (phaseOffsetDays < 0) {
            throw new IllegalArgumentException("phaseOffsetDays debe ser mayor o igual a 0");
        }

        long deltaDays = ChronoUnit.DAYS.between(anchorDate, targetDate);
        return Math.floorMod(deltaDays + phaseOffsetDays, cycleLengthDays);
    }

    /**
     * Resuelve el día del patrón correspondiente a una fecha civil objetivo para una suscripción.
     * Proyecta ÚNICAMENTE las fechas cubiertas por el período de vigencia de la suscripción.
     * Si la fecha no está cubierta (anterior a validFrom o posterior a validUntil), retorna Optional.empty().
     *
     * @param subscription Suscripción activa del colaborador.
     * @param pattern      Patrón de rotación asociado.
     * @param targetDate   Fecha civil a proyectar.
     * @return Optional con el RotationPatternDay si la fecha está cubierta; Optional.empty() si no está cubierta.
     */
    public static Optional<RotationPatternDay> calculateDay(
            EmployeeRotationSubscription subscription,
            RotationPattern pattern,
            LocalDate targetDate
    ) {
        Objects.requireNonNull(subscription, "subscription no puede ser nulo");
        Objects.requireNonNull(pattern, "pattern no puede ser nulo");
        Objects.requireNonNull(targetDate, "targetDate no puede ser nulo");

        if (!subscription.isCovered(targetDate)) {
            return Optional.empty();
        }

        int dayIndex = calculateDayIndex(
                subscription.anchorDate(),
                subscription.phaseOffsetDays(),
                pattern.cycleLengthDays(),
                targetDate
        );

        return Optional.of(pattern.getDay(dayIndex));
    }
}
