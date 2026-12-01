package com.turnoshift.rotation.domain;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.ShiftInterval;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas Unitarias: PreviewFingerprintCalculator (Huella Canónica Determinista)")
class PreviewFingerprintCalculatorTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final UUID schedId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 16);

    @Test
    @DisplayName("La huella es idéntica independientemente del orden de inserción de turnos y pausas")
    void testCanonicalSortingIndependence() {
        Instant t1Start = Instant.parse("2026-11-16T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-16T16:00:00Z");
        Instant t2Start = Instant.parse("2026-11-17T08:00:00Z");
        Instant t2End = Instant.parse("2026-11-17T16:00:00Z");

        PlannedBreak b1 = new PlannedBreak(UUID.randomUUID(), "ALMUERZO", Instant.parse("2026-11-16T12:00:00Z"), Instant.parse("2026-11-16T13:00:00Z"), false, true);
        PlannedBreak b2 = new PlannedBreak(UUID.randomUUID(), "DESCANSO_CORTO", Instant.parse("2026-11-16T10:00:00Z"), Instant.parse("2026-11-16T10:15:00Z"), false, true);

        DraftAssignment a1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(b1, b2), "ROTATION"
        );

        DraftAssignment a2 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp2, pos2,
                ShiftInterval.of(t2Start, t2End), Instant.now(), Instant.now(), List.of(), "ROTATION"
        );

        // Invertir orden de pausas en a1_rev
        DraftAssignment a1ReversedBreaks = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now().minusSeconds(100), Instant.now().minusSeconds(50), List.of(b2, b1), "ROTATION"
        );

        String hashForward = PreviewFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 1L, List.of(a1, a2), 0, 2
        );

        String hashReversed = PreviewFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 1L, List.of(a2, a1ReversedBreaks), 0, 2
        );

        assertThat(hashForward)
                .as("La huella canónica debe ser estrictamente idéntica sin importar el orden")
                .isEqualTo(hashReversed)
                .hasSize(64);
    }

    @Test
    @DisplayName("La huella es invariante ante UUIDs aleatorios de asignación y timestamps efímeros")
    void testInvarianceToGeneratedUuidsAndTimestamps() {
        Instant t1Start = Instant.parse("2026-11-16T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-16T16:00:00Z");

        DraftAssignment aRun1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(), "ROTATION"
        );

        DraftAssignment aRun2 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.parse("2020-01-01T00:00:00Z"), Instant.parse("2020-01-01T01:00:00Z"), List.of(), "ROTATION"
        );

        String hash1 = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aRun1), 0, 1);
        String hash2 = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aRun2), 0, 1);

        assertThat(hash1)
                .as("Generar nuevos UUIDs aleatorios o timestamps no debe alterar la huella")
                .isEqualTo(hash2);
    }

    @Test
    @DisplayName("Cualquier alteración en el borrador, versión o turnos produce una huella distinta")
    void testSensitivityToOperationalChanges() {
        Instant t1Start = Instant.parse("2026-11-16T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-16T16:00:00Z");

        DraftAssignment a1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(), "ROTATION"
        );

        String baseHash = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(a1), 0, 1);

        // 1. Cambio de draftLockVersion
        String hashVer2 = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 2L, List.of(a1), 0, 1);
        assertThat(hashVer2).isNotEqualTo(baseHash);

        // 2. Cambio de hora de inicio
        DraftAssignment aShifted = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start.plusSeconds(3600), t1End), Instant.now(), Instant.now(), List.of(), "ROTATION"
        );
        String hashShifted = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aShifted), 0, 1);
        assertThat(hashShifted).isNotEqualTo(baseHash);

        // 3. Cambio de contador preservados/proyectados
        String hashCounts = PreviewFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(a1), 1, 0);
        assertThat(hashCounts).isNotEqualTo(baseHash);
    }
}
