package com.turnoshift.vacation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Resultado de la partición de un período de vacaciones por año calendario.
 */
public record VacationPeriodSplitResult(
        LocalDate startDate,
        LocalDate endDate,
        Instant planningStartsAt,
        Instant planningEndsAt,
        BigDecimal totalDays,
        Map<Integer, BigDecimal> daysByYear
) {
    public VacationPeriodSplitResult {
        Objects.requireNonNull(startDate, "startDate no puede ser nulo");
        Objects.requireNonNull(endDate, "endDate no puede ser nulo");
        Objects.requireNonNull(planningStartsAt, "planningStartsAt no puede ser nulo");
        Objects.requireNonNull(planningEndsAt, "planningEndsAt no puede ser nulo");
        Objects.requireNonNull(totalDays, "totalDays no puede ser nulo");
        Objects.requireNonNull(daysByYear, "daysByYear no puede ser nulo");
        daysByYear = Collections.unmodifiableMap(daysByYear);
    }

    public List<Integer> yearsAscending() {
        return daysByYear.keySet().stream().sorted().toList();
    }

    public boolean crossesPeriod() {
        return daysByYear.size() > 1;
    }
}
