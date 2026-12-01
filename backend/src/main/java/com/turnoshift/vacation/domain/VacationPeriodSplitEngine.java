package com.turnoshift.vacation.domain;

import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Motor determinista de cálculo de días de vacaciones y partición multi-período.
 *
 * <p>Reglas operativas del Documento 40:
 * <ul>
 *   <li>Días calendario completos en la zona horaria oficial de la organización.</li>
 *   <li>Cuenta desde la fecha inicial hasta la final inclusive.</li>
 *   <li>Para planificación, el intervalo termina al inicio del día local siguiente.</li>
 *   <li>Partición de días por año calendario.</li>
 * </ul>
 */
@Component
public class VacationPeriodSplitEngine {

    public VacationPeriodSplitResult split(Instant startsAt, Instant endsAt, ZoneId zoneId) {
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(zoneId, "zoneId no puede ser nulo");

        if (!endsAt.isAfter(startsAt)) {
            throw new InvalidVacationBalanceException("La fecha de fin debe ser posterior a la fecha de inicio.");
        }

        ZonedDateTime startZoned = startsAt.atZone(zoneId);
        ZonedDateTime endZoned = endsAt.atZone(zoneId);

        LocalDate startDate = startZoned.toLocalDate();
        LocalDate endDate;

        // Si endsAt cae exactamente a medianoche (inicio de día) y abarca más de un instante,
        // el último día completo de vacaciones es el día anterior.
        if (endZoned.toLocalTime().equals(LocalTime.MIDNIGHT) && endZoned.isAfter(startZoned)) {
            endDate = endZoned.toLocalDate().minusDays(1);
        } else {
            endDate = endZoned.toLocalDate();
        }

        if (endDate.isBefore(startDate)) {
            endDate = startDate;
        }

        // Generar la lista de días calendario inclusivos [startDate, endDate]
        List<LocalDate> days = startDate.datesUntil(endDate.plusDays(1)).toList();

        Map<Integer, BigDecimal> daysByYear = new LinkedHashMap<>();
        for (LocalDate day : days) {
            daysByYear.merge(
                    day.getYear(),
                    BigDecimal.ONE.setScale(EmployeeVacationBalance.DECIMAL_SCALE, RoundingMode.HALF_UP),
                    BigDecimal::add
            );
        }

        BigDecimal totalDays = BigDecimal.valueOf(days.size())
                .setScale(EmployeeVacationBalance.DECIMAL_SCALE, RoundingMode.HALF_UP);

        // Para planificación, el intervalo termina al inicio del día local siguiente
        Instant planningStartsAt = startDate.atStartOfDay(zoneId).toInstant();
        Instant planningEndsAt = endDate.plusDays(1).atStartOfDay(zoneId).toInstant();

        return new VacationPeriodSplitResult(
                startDate,
                endDate,
                planningStartsAt,
                planningEndsAt,
                totalDays,
                daysByYear
        );
    }
}
