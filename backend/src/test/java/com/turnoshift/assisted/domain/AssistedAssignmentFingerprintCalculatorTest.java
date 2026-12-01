package com.turnoshift.assisted.domain;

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

@DisplayName("Unit: AssistedAssignmentFingerprintCalculator — Huella Canónica SHA-256")
class AssistedAssignmentFingerprintCalculatorTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID schedId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 23);

    @Test
    @DisplayName("La huella es idéntica independientemente del orden de turnos y pausas")
    void testCanonicalSortingIndependence() {
        Instant t1Start = Instant.parse("2026-11-23T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-23T16:00:00Z");
        Instant t2Start = Instant.parse("2026-11-24T08:00:00Z");
        Instant t2End = Instant.parse("2026-11-24T16:00:00Z");

        PlannedBreak b1 = new PlannedBreak(UUID.randomUUID(), "ALMUERZO", Instant.parse("2026-11-23T12:00:00Z"), Instant.parse("2026-11-23T13:00:00Z"), false, true);
        PlannedBreak b2 = new PlannedBreak(UUID.randomUUID(), "DESCANSO_CORTO", Instant.parse("2026-11-23T10:00:00Z"), Instant.parse("2026-11-23T10:15:00Z"), false, false);

        DraftAssignment a1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(b1, b2), "ASSISTED"
        );

        DraftAssignment a2 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp2, pos2,
                ShiftInterval.of(t2Start, t2End), Instant.now(), Instant.now(), List.of(), "ASSISTED"
        );

        // Turno a1 con orden inverso de pausas y timestamps diferentes
        DraftAssignment a1ReversedBreaks = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now().minusSeconds(500), Instant.now().minusSeconds(200), List.of(b2, b1), "ASSISTED"
        );

        String hash1 = AssistedAssignmentFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 2L, List.of(a1, a2), 5, 2
        );

        String hash2 = AssistedAssignmentFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 2L, List.of(a2, a1ReversedBreaks), 5, 2
        );

        assertThat(hash1)
                .as("La huella canónica debe ser estrictamente idéntica sin importar el orden")
                .isEqualTo(hash2)
                .hasSize(64);
    }

    @Test
    @DisplayName("La huella es invariante ante UUIDs aleatorios de asignación y timestamps efímeros")
    void testInvarianceToEphemeralIdsAndTimestamps() {
        Instant t1Start = Instant.parse("2026-11-23T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-23T16:00:00Z");

        DraftAssignment aRun1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(), "ASSISTED"
        );

        DraftAssignment aRun2 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.parse("2020-01-01T00:00:00Z"), Instant.parse("2020-01-01T01:00:00Z"), List.of(), "ASSISTED"
        );

        String hash1 = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aRun1), 0, 1);
        String hash2 = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aRun2), 0, 1);

        assertThat(hash1)
                .as("Cambiar el ID efímero o los timestamps no debe cambiar la huella canónica")
                .isEqualTo(hash2);
    }

    @Test
    @DisplayName("Cualquier alteración en versión, conteo, puestos o intervalos produce una huella distinta")
    void testSensitivityToOperationalChanges() {
        Instant t1Start = Instant.parse("2026-11-23T08:00:00Z");
        Instant t1End = Instant.parse("2026-11-23T16:00:00Z");

        DraftAssignment a1 = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(), "ASSISTED"
        );

        String baseHash = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(a1), 2, 1);

        // 1. Cambio en lock version
        String diffVer = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 2L, List.of(a1), 2, 1);
        assertThat(diffVer).isNotEqualTo(baseHash);

        // 2. Cambio en conteo preservado
        String diffPreserved = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(a1), 3, 1);
        assertThat(diffPreserved).isNotEqualTo(baseHash);

        // 3. Cambio en colaborador
        DraftAssignment aDiffEmp = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp2, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(), "ASSISTED"
        );
        String diffEmpHash = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aDiffEmp), 2, 1);
        assertThat(diffEmpHash).isNotEqualTo(baseHash);

        // 4. Cambio en pausa
        PlannedBreak brk = new PlannedBreak(UUID.randomUUID(), "ALMUERZO", Instant.parse("2026-11-23T12:00:00Z"), Instant.parse("2026-11-23T13:00:00Z"), false, true);
        DraftAssignment aWithBreak = new DraftAssignment(
                UUID.randomUUID(), orgId, schedId, draftId, null, null, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), Instant.now(), Instant.now(), List.of(brk), "ASSISTED"
        );
        String withBreakHash = AssistedAssignmentFingerprintCalculator.calculateHex(orgId, siteId, weekStart, 1L, List.of(aWithBreak), 2, 1);
        assertThat(withBreakHash).isNotEqualTo(baseHash);
    }
}
