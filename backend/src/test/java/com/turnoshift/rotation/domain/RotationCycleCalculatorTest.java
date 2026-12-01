package com.turnoshift.rotation.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: RotationCycleCalculator — Módulo euclidiano y vigencia de suscripciones")
class RotationCycleCalculatorTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();

    @Test
    @DisplayName("1. Ciclo 5x2 con desfase 0, 2 y 5 sobre semana futura")
    void testCycle5x2WithPhaseOffsets() {
        // Patrón 5x2 (5 WORK, 2 REST) de 7 días
        RotationPattern pattern = create5x2Pattern(orgId, siteId, userId, posId);
        LocalDate anchor = LocalDate.of(2026, 11, 2); // Lunes
        LocalDate weekStartFuture = LocalDate.of(2026, 11, 23); // Lunes 3 semanas después (delta = 21, 21 % 7 = 0)

        // Colaborador A: Desfase 0 (Trabaja L-V, libra S-D)
        EmployeeRotationSubscription subA = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, pattern.id(),
                anchor, 0, LocalDate.of(2026, 10, 1), null, null, true, userId, null, null
        );

        for (int i = 0; i < 5; i++) {
            Optional<RotationPatternDay> day = RotationCycleCalculator.calculateDay(subA, pattern, weekStartFuture.plusDays(i));
            assertThat(day).isPresent();
            assertThat(day.get().isWorkDay()).as("Día %d debe ser laboral para desfase 0", i).isTrue();
        }
        for (int i = 5; i < 7; i++) {
            Optional<RotationPatternDay> day = RotationCycleCalculator.calculateDay(subA, pattern, weekStartFuture.plusDays(i));
            assertThat(day).isPresent();
            assertThat(day.get().isWorkDay()).as("Día %d debe ser descanso para desfase 0", i).isFalse();
        }

        // Colaborador B: Desfase 2 (Trabaja L-X, libra J-V, trabaja S-D)
        EmployeeRotationSubscription subB = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, pattern.id(),
                anchor, 2, LocalDate.of(2026, 10, 1), null, null, true, userId, null, null
        );
        // Lun(2), Mar(3), Mie(4) -> WORK
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(0)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(1)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(2)).get().isWorkDay()).isTrue();
        // Jue(5), Vie(6) -> REST
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(3)).get().isWorkDay()).isFalse();
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(4)).get().isWorkDay()).isFalse();
        // Sab(0), Dom(1) -> WORK
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(5)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subB, pattern, weekStartFuture.plusDays(6)).get().isWorkDay()).isTrue();

        // Colaborador C: Desfase 5 (Libra L-M, trabaja X-D)
        EmployeeRotationSubscription subC = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, pattern.id(),
                anchor, 5, LocalDate.of(2026, 10, 1), null, null, true, userId, null, null
        );
        // Lun(5), Mar(6) -> REST
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(0)).get().isWorkDay()).isFalse();
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(1)).get().isWorkDay()).isFalse();
        // Mie(0), Jue(1), Vie(2), Sab(3), Dom(4) -> WORK
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(2)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(3)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(4)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(5)).get().isWorkDay()).isTrue();
        assertThat(RotationCycleCalculator.calculateDay(subC, pattern, weekStartFuture.plusDays(6)).get().isWorkDay()).isTrue();
    }

    @Test
    @DisplayName("2. Módulo euclidiano con fechas anteriores a la fecha de anclaje (delta negativo)")
    void testEuclideanModuloWithNegativeDelta() {
        LocalDate anchor = LocalDate.of(2026, 11, 2); // Lunes (Día 0)

        // 1 día antes del anclaje: Domingo 2026-11-01 (delta = -1)
        // En ciclo de 7 con desfase 0: (-1 % 7) = 6 (último día del ciclo)
        int dayIndexMinus1 = RotationCycleCalculator.calculateDayIndex(anchor, 0, 7, LocalDate.of(2026, 11, 1));
        assertThat(dayIndexMinus1).isEqualTo(6);

        // 2 días antes: Sábado 2026-10-31 (delta = -2) -> 5
        int dayIndexMinus2 = RotationCycleCalculator.calculateDayIndex(anchor, 0, 7, LocalDate.of(2026, 10, 31));
        assertThat(dayIndexMinus2).isEqualTo(5);

        // 7 días antes: Lunes anterior 2026-10-26 (delta = -7) -> 0
        int dayIndexMinus7 = RotationCycleCalculator.calculateDayIndex(anchor, 0, 7, LocalDate.of(2026, 10, 26));
        assertThat(dayIndexMinus7).isEqualTo(0);

        // 8 días antes: Domingo 2026-10-25 (delta = -8) -> 6
        int dayIndexMinus8 = RotationCycleCalculator.calculateDayIndex(anchor, 0, 7, LocalDate.of(2026, 10, 25));
        assertThat(dayIndexMinus8).isEqualTo(6);

        // Con desfase 2 y delta -1: (-1 + 2) = 1
        int dayIndexWithOffset = RotationCycleCalculator.calculateDayIndex(anchor, 2, 7, LocalDate.of(2026, 11, 1));
        assertThat(dayIndexWithOffset).isEqualTo(1);
    }

    @Test
    @DisplayName("3. Proyecta únicamente las fechas cubiertas por la vigencia de la suscripción")
    void testValidityBoundsCoverage() {
        RotationPattern pattern = create5x2Pattern(orgId, siteId, userId, posId);
        LocalDate anchor = LocalDate.of(2026, 11, 2);
        LocalDate validFrom = LocalDate.of(2026, 11, 10); // Martes
        LocalDate validUntil = LocalDate.of(2026, 11, 20); // Viernes

        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, pattern.id(),
                anchor, 0, validFrom, validUntil, null, true, userId, null, null
        );

        // Fecha previa a validFrom (Lunes 9 de nov) -> Vacío
        assertThat(RotationCycleCalculator.calculateDay(sub, pattern, LocalDate.of(2026, 11, 9))).isEmpty();

        // Fechas dentro de vigencia (10 a 20 de nov) -> Presente
        assertThat(RotationCycleCalculator.calculateDay(sub, pattern, LocalDate.of(2026, 11, 10))).isPresent();
        assertThat(RotationCycleCalculator.calculateDay(sub, pattern, LocalDate.of(2026, 11, 15))).isPresent();
        assertThat(RotationCycleCalculator.calculateDay(sub, pattern, LocalDate.of(2026, 11, 20))).isPresent();

        // Fecha posterior a validUntil (Sábado 21 de nov) -> Vacío
        assertThat(RotationCycleCalculator.calculateDay(sub, pattern, LocalDate.of(2026, 11, 21))).isEmpty();
    }

    private RotationPattern create5x2Pattern(UUID orgId, UUID siteId, UUID userId, UUID posId) {
        LocalTime start = LocalTime.of(8, 0);
        LocalTime end = LocalTime.of(16, 30);
        List<RotationPatternDayBreak> breaks = List.of(
                new RotationPatternDayBreak(UUID.randomUUID(), "DESCANSO_PRINCIPAL", 240, 30, false, true)
        );

        List<RotationPatternDay> days = List.of(
                RotationPatternDay.work(0, start, 0, end, posId, breaks),
                RotationPatternDay.work(1, start, 0, end, posId, breaks),
                RotationPatternDay.work(2, start, 0, end, posId, breaks),
                RotationPatternDay.work(3, start, 0, end, posId, breaks),
                RotationPatternDay.work(4, start, 0, end, posId, breaks),
                RotationPatternDay.rest(5),
                RotationPatternDay.rest(6)
        );

        return new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Patrón 5x2 Test", "Descripción",
                7, true, userId, null, null, days
        );
    }
}
