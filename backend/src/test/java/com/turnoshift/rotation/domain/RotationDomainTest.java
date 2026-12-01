package com.turnoshift.rotation.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: Invariantes de Dominio de Rotaciones (Patrones, Días, Pausas y Suscripciones)")
class RotationDomainTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();

    @Test
    @DisplayName("1. Rechaza patrón con días no consecutivos o cantidad de días discrepante")
    void testPatternValidationConsecutiveDays() {
        LocalTime start = LocalTime.of(8, 0);
        LocalTime end = LocalTime.of(16, 0);

        // Caso A: Cantidad de días != cycleLengthDays (3 días para cycleLengthDays = 4)
        List<RotationPatternDay> daysIncomplete = List.of(
                RotationPatternDay.work(0, start, 0, end, posId, List.of()),
                RotationPatternDay.work(1, start, 0, end, posId, List.of()),
                RotationPatternDay.rest(2)
        );
        assertThatThrownBy(() -> new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Incompleto", null, 4, true, userId, null, null, daysIncomplete
        )).isInstanceOf(InvalidRotationPatternException.class)
                .hasMessageContaining("no coincide con la longitud del ciclo");

        // Caso B: Índices no consecutivos (0, 1, 3 en ciclo de 3 días)
        List<RotationPatternDay> daysGaps = List.of(
                RotationPatternDay.work(0, start, 0, end, posId, List.of()),
                RotationPatternDay.work(1, start, 0, end, posId, List.of()),
                RotationPatternDay.rest(3)
        );
        assertThatThrownBy(() -> new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Huecos", null, 3, true, userId, null, null, daysGaps
        )).isInstanceOf(InvalidRotationPatternException.class)
                .hasMessageContaining("estrictamente consecutivos de 0 a");
    }

    @Test
    @DisplayName("2. Rechaza pausas que desbordan la duración del turno o que se solapan entre sí")
    void testPatternDayBreaksValidation() {
        LocalTime start = LocalTime.of(8, 0);
        LocalTime end = LocalTime.of(12, 0); // Duración: 240 minutos

        // Caso A: Pausa que desborda (inicio +200m, duración 60m -> 260m > 240m)
        List<RotationPatternDayBreak> overflowingBreaks = List.of(
                new RotationPatternDayBreak(UUID.randomUUID(), "ALMUERZO", 200, 60, false, true)
        );
        assertThatThrownBy(() -> RotationPatternDay.work(0, start, 0, end, posId, overflowingBreaks))
                .isInstanceOf(InvalidRotationPatternException.class)
                .hasMessageContaining("desborda la duración del turno");

        // Caso B: Pausas solapadas (Pausa 1: 60-120m, Pausa 2: 100-140m)
        List<RotationPatternDayBreak> overlappingBreaks = List.of(
                new RotationPatternDayBreak(UUID.randomUUID(), "PAUSA_1", 60, 60, false, true),
                new RotationPatternDayBreak(UUID.randomUUID(), "PAUSA_2", 100, 40, false, true)
        );
        assertThatThrownBy(() -> RotationPatternDay.work(0, start, 0, end, posId, overlappingBreaks))
                .isInstanceOf(InvalidRotationPatternException.class)
                .hasMessageContaining("se solapan en el día");
    }

    @Test
    @DisplayName("3. Rechaza suscripción con desfase >= longitud del ciclo o sede discrepante")
    void testSubscriptionValidationAgainstPattern() {
        // Patrón de 7 días exclusivo de siteId
        RotationPattern patternSiteScoped = new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Patrón Sede A", null, 7, true, userId, null, null,
                List.of(
                        RotationPatternDay.work(0, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), posId, List.of()),
                        RotationPatternDay.rest(1),
                        RotationPatternDay.rest(2),
                        RotationPatternDay.rest(3),
                        RotationPatternDay.rest(4),
                        RotationPatternDay.rest(5),
                        RotationPatternDay.rest(6)
                )
        );

        // Caso A: phaseOffsetDays >= 7
        EmployeeRotationSubscription subOffsetOverflow = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, patternSiteScoped.id(),
                LocalDate.of(2026, 11, 2), 7, LocalDate.of(2026, 11, 1), null, null, true, userId, null, null
        );
        assertThatThrownBy(() -> subOffsetOverflow.validateAgainstPattern(patternSiteScoped))
                .isInstanceOf(InvalidRotationSubscriptionException.class)
                .hasMessageContaining("debe ser estrictamente menor que la longitud del ciclo");

        // Caso B: Sede discrepante (sub en otra sede siteBId)
        UUID otherSiteId = UUID.randomUUID();
        EmployeeRotationSubscription subOtherSite = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, otherSiteId, empId, patternSiteScoped.id(),
                LocalDate.of(2026, 11, 2), 0, LocalDate.of(2026, 11, 1), null, null, true, userId, null, null
        );
        assertThatThrownBy(() -> subOtherSite.validateAgainstPattern(patternSiteScoped))
                .isInstanceOf(PatternSiteMismatchException.class)
                .hasMessageContaining("está restringido a la sede");
    }

    @Test
    @DisplayName("4. RotationSubscriptionValidator detecta suscripciones activas con vigencias superpuestas")
    void testOverlappingActiveSubscriptionsDetection() {
        UUID patternId = UUID.randomUUID();

        // Suscripción existente: del 1 de noviembre al 30 de noviembre de 2026
        EmployeeRotationSubscription existingSub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, patternId,
                LocalDate.of(2026, 11, 2), 0,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                null, true, userId, null, null
        );

        // Caso A: Nueva suscripción activa del 15 de noviembre al 15 de diciembre (se solapa)
        EmployeeRotationSubscription overlappingSub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, patternId,
                LocalDate.of(2026, 11, 16), 2,
                LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 15),
                null, true, userId, null, null
        );

        assertThatThrownBy(() -> RotationSubscriptionValidator.validateNoOverlappingActiveSubscriptions(
                List.of(existingSub), overlappingSub
        )).isInstanceOf(OverlappingRotationSubscriptionException.class)
                .hasMessageContaining("ya cuenta con una suscripción activa")
                .hasMessageContaining("se solapa con la nueva suscripción");

        // Caso B: Nueva suscripción posterior y no solapada (a partir del 1 de diciembre) -> Válida
        EmployeeRotationSubscription nonOverlappingSub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empId, patternId,
                LocalDate.of(2026, 12, 1), 0,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                null, true, userId, null, null
        );

        // No debe lanzar excepción
        RotationSubscriptionValidator.validateNoOverlappingActiveSubscriptions(
                List.of(existingSub), nonOverlappingSub
        );
    }
}
