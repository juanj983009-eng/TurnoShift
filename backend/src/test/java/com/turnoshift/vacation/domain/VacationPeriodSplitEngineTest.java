package com.turnoshift.vacation.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas unitarias de VacationPeriodSplitEngine")
class VacationPeriodSplitEngineTest {

    private final VacationPeriodSplitEngine engine = new VacationPeriodSplitEngine();
    private final ZoneId bogotaZone = ZoneId.of("America/Bogota");

    @Test
    @DisplayName("Período dentro del mismo año calcula días calendario completos e intervalo de planificación correcto")
    void split_sameYear_calculatesCorrectDaysAndPlanningInterval() {
        // Del 10 de julio al 14 de julio (5 días: 10, 11, 12, 13, 14)
        Instant start = LocalDate.of(2026, 7, 10).atStartOfDay(bogotaZone).toInstant();
        Instant end = LocalDate.of(2026, 7, 15).atStartOfDay(bogotaZone).toInstant(); // Medianoche del 15

        VacationPeriodSplitResult result = engine.split(start, end, bogotaZone);

        assertThat(result.startDate()).isEqualTo(LocalDate.of(2026, 7, 10));
        assertThat(result.endDate()).isEqualTo(LocalDate.of(2026, 7, 14));
        assertThat(result.totalDays()).isEqualByComparingTo("5.00");
        assertThat(result.crossesPeriod()).isFalse();

        Map<Integer, BigDecimal> byYear = result.daysByYear();
        assertThat(byYear).hasSize(1);
        assertThat(byYear.get(2026)).isEqualByComparingTo("5.00");

        // El intervalo de planificación termina al inicio del día local siguiente (2026-07-15T00:00:00)
        assertThat(result.planningStartsAt()).isEqualTo(start);
        assertThat(result.planningEndsAt()).isEqualTo(end);
    }

    @Test
    @DisplayName("Período que cruza de año desglosa días deterministamente por año calendario")
    void split_crossesYear_partitionsCorrectlyBetweenYears() {
        // Del 28 de diciembre de 2026 al 5 de enero de 2027 inclusive (total 9 días: 4 en 2026, 5 en 2027)
        Instant start = LocalDate.of(2026, 12, 28).atTime(8, 0).atZone(bogotaZone).toInstant();
        Instant end = LocalDate.of(2027, 1, 5).atTime(17, 0).atZone(bogotaZone).toInstant();

        VacationPeriodSplitResult result = engine.split(start, end, bogotaZone);

        assertThat(result.startDate()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(result.endDate()).isEqualTo(LocalDate.of(2027, 1, 5));
        assertThat(result.totalDays()).isEqualByComparingTo("9.00");
        assertThat(result.crossesPeriod()).isTrue();

        Map<Integer, BigDecimal> byYear = result.daysByYear();
        assertThat(byYear).containsEntry(2026, BigDecimal.valueOf(4).setScale(2));
        assertThat(byYear).containsEntry(2027, BigDecimal.valueOf(5).setScale(2));

        assertThat(result.yearsAscending()).containsExactly(2026, 2027);

        // Intervalo de planificación: inicia 2026-12-28 00:00 y termina 2027-01-06 00:00
        Instant expectedPlanStart = LocalDate.of(2026, 12, 28).atStartOfDay(bogotaZone).toInstant();
        Instant expectedPlanEnd = LocalDate.of(2027, 1, 6).atStartOfDay(bogotaZone).toInstant();

        assertThat(result.planningStartsAt()).isEqualTo(expectedPlanStart);
        assertThat(result.planningEndsAt()).isEqualTo(expectedPlanEnd);
    }

    @Test
    @DisplayName("Solicitud de un único día de vacaciones")
    void split_singleDay_calculatesOneDay() {
        Instant start = LocalDate.of(2026, 8, 15).atTime(9, 0).atZone(bogotaZone).toInstant();
        Instant end = LocalDate.of(2026, 8, 15).atTime(18, 0).atZone(bogotaZone).toInstant();

        VacationPeriodSplitResult result = engine.split(start, end, bogotaZone);

        assertThat(result.startDate()).isEqualTo(LocalDate.of(2026, 8, 15));
        assertThat(result.endDate()).isEqualTo(LocalDate.of(2026, 8, 15));
        assertThat(result.totalDays()).isEqualByComparingTo("1.00");

        Instant expectedPlanStart = LocalDate.of(2026, 8, 15).atStartOfDay(bogotaZone).toInstant();
        Instant expectedPlanEnd = LocalDate.of(2026, 8, 16).atStartOfDay(bogotaZone).toInstant();

        assertThat(result.planningStartsAt()).isEqualTo(expectedPlanStart);
        assertThat(result.planningEndsAt()).isEqualTo(expectedPlanEnd);
    }
}
