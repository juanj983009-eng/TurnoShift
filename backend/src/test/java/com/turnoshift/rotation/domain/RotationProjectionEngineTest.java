package com.turnoshift.rotation.domain;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.validation.BlockingErrorCode;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit & Integration: RotationProjectionEngine — Proyección temporal, DST, PRESERVE_EXISTING y Validación")
class RotationProjectionEngineTest {

    private UUID orgId;
    private UUID siteId;
    private UUID scheduleId;
    private UUID draftId;
    private UUID empAId;
    private UUID empBId;
    private UUID posId;
    private UUID userId;
    private UUID certId;
    private ZoneId orgZone;
    private LocalDate weekStart;
    private Instant now;
    private PolicyVersionSnapshot policy;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        siteId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        draftId = UUID.randomUUID();
        empAId = UUID.randomUUID();
        empBId = UUID.randomUUID();
        posId = UUID.randomUUID();
        userId = UUID.randomUUID();
        certId = UUID.randomUUID();
        orgZone = ZoneId.of("America/Bogota");
        weekStart = LocalDate.of(2026, 11, 2); // Lunes
        now = weekStart.atStartOfDay(orgZone).toInstant().minus(Duration.ofDays(1));
        policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 720, 2400); // 12h descanso, 40h semanal
    }

    private ValidationContext buildValidationContext(
            List<UnavailabilitySnapshot> unavailabilities,
            Map<UUID, Set<UUID>> positionRequiredCertifications,
            Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications
    ) {
        return new ValidationContext(
                orgId,
                siteId,
                scheduleId,
                weekStart,
                orgZone,
                policy,
                null,
                Map.of(
                        empAId, new EmployeeSnapshot(empAId, "Ana López", posId, true),
                        empBId, new EmployeeSnapshot(empBId, "Carlos Ruiz", posId, true)
                ),
                Map.of(posId, new PositionSnapshot(posId, "Cajero", true)),
                unavailabilities != null ? unavailabilities : List.of(),
                new FrontierShiftsSnapshot(List.of(), List.of()),
                now,
                0L,
                List.of(),
                Set.of(siteId),
                true,
                positionRequiredCertifications != null ? positionRequiredCertifications : Map.of(),
                employeeCertifications != null ? employeeCertifications : Map.of(),
                Map.of(certId, "CERT-SEGURIDAD")
        );
    }

    @Test
    @DisplayName("1. Proyección de turno nocturno con cruce de medianoche (endDayOffset = 1) y pausa confinada")
    void testProjectNightShiftWithMidnightCrossingAndBreak() {
        LocalDate targetDate = LocalDate.of(2026, 11, 6); // Viernes

        // Turno nocturno: 22:00 a 06:00 del día siguiente, con pausa a las 02:00 (+240m) de 45m
        RotationPatternDayBreak nightBreak = new RotationPatternDayBreak(
                UUID.randomUUID(), "PAUSA_NOCTURNA", 240, 45, false, true
        );
        RotationPatternDay nightDay = RotationPatternDay.work(
                0, LocalTime.of(22, 0), 1, LocalTime.of(6, 0), posId, List.of(nightBreak)
        );

        RotationPattern pattern = new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Noche", null, 1, true, userId, null, null,
                List.of(nightDay)
        );

        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, pattern.id(),
                targetDate, 0, targetDate, targetDate.plusDays(7), null, true, userId, null, null
        );

        Optional<DraftAssignment> projectedOpt = RotationProjectionEngine.projectSingleDay(
                draftId, scheduleId, sub, pattern, targetDate, orgZone, now, posId
        );

        assertThat(projectedOpt).isPresent();
        DraftAssignment assignment = projectedOpt.get();

        // Intervalo del turno
        Instant expectedStart = targetDate.atTime(22, 0).atZone(orgZone).toInstant();
        Instant expectedEnd = targetDate.plusDays(1).atTime(6, 0).atZone(orgZone).toInstant();

        assertThat(assignment.startsAt()).isEqualTo(expectedStart);
        assertThat(assignment.endsAt()).isEqualTo(expectedEnd);
        assertThat(assignment.durationMinutes()).isEqualTo(480);

        // Pausa reconstruida
        assertThat(assignment.plannedBreaks()).hasSize(1);
        PlannedBreak b = assignment.plannedBreaks().get(0);
        assertThat(b.breakType()).isEqualTo("PAUSA_NOCTURNA");
        Instant expectedBreakStart = expectedStart.plus(Duration.ofMinutes(240));
        Instant expectedBreakEnd = expectedBreakStart.plus(Duration.ofMinutes(45));
        assertThat(b.breakStart()).isEqualTo(expectedBreakStart);
        assertThat(b.breakEnd()).isEqualTo(expectedBreakEnd);
        assertThat(b.isComputable()).isFalse();
    }

    @Test
    @DisplayName("2. Transición horaria DST: detecta horas inexistentes (adelanto) o ambiguas (retraso)")
    void testTimezoneTransitionConflictDetection() {
        ZoneId dstZone = ZoneId.of("Europe/Madrid");
        // En Madrid, el 29 de marzo de 2026 a las 02:00 el reloj se adelanta a las 03:00 (02:00 a 02:59 no existe)
        LocalDate springForwardDate = LocalDate.of(2026, 3, 29);

        // Turno que inicia a las 02:30 (hora inexistente)
        RotationPatternDay nonExistentDay = RotationPatternDay.work(
                0, LocalTime.of(2, 30), 0, LocalTime.of(10, 0), posId, List.of()
        );
        RotationPattern patternGap = new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "DST Gap", null, 1, true, userId, null, null,
                List.of(nonExistentDay)
        );
        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, patternGap.id(),
                springForwardDate, 0, springForwardDate, null, null, true, userId, null, null
        );

        assertThatThrownBy(() -> RotationProjectionEngine.projectSingleDay(
                draftId, scheduleId, sub, patternGap, springForwardDate, dstZone, now, posId
        )).isInstanceOf(TimezoneTransitionConflictException.class)
                .hasMessageContaining("no existe en la zona horaria")
                .hasMessageContaining("adelanto de hora");

        // En Madrid, el 25 de octubre de 2026 a las 03:00 el reloj se atrasa a las 02:00 (02:00 a 02:59 es ambigua)
        LocalDate autumnBackwardDate = LocalDate.of(2026, 10, 25);
        RotationPatternDay ambiguousDay = RotationPatternDay.work(
                0, LocalTime.of(2, 30), 0, LocalTime.of(10, 0), posId, List.of()
        );
        RotationPattern patternOverlap = new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "DST Overlap", null, 1, true, userId, null, null,
                List.of(ambiguousDay)
        );
        EmployeeRotationSubscription subOverlap = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, patternOverlap.id(),
                autumnBackwardDate, 0, autumnBackwardDate, null, null, true, userId, null, null
        );

        assertThatThrownBy(() -> RotationProjectionEngine.projectSingleDay(
                draftId, scheduleId, subOverlap, patternOverlap, autumnBackwardDate, dstZone, now, posId
        )).isInstanceOf(TimezoneTransitionConflictException.class)
                .hasMessageContaining("es ambigua en la zona horaria")
                .hasMessageContaining("retraso de hora");
    }

    @Test
    @DisplayName("3. PRESERVE_EXISTING: Conserva turnos manuales existentes y puebla únicamente celdas desiertas")
    void testPreserveExistingPolicy() {
        // Patrón 5x2 (Lunes a Viernes laborables, Sábado y Domingo libres)
        RotationPattern pattern5x2 = createStandard5x2Pattern();
        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, pattern5x2.id(),
                weekStart, 0, weekStart, null, null, true, userId, null, null
        );

        // Turno manual preexistente en el borrador: Martes 3 de noviembre de 10:00 a 18:00 (horario especial)
        LocalDate tuesday = weekStart.plusDays(1);
        Instant manualStart = tuesday.atTime(10, 0).atZone(orgZone).toInstant();
        Instant manualEnd = tuesday.atTime(18, 0).atZone(orgZone).toInstant();
        DraftAssignment manualShift = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empAId, posId, ShiftInterval.of(manualStart, manualEnd), now, now
        );

        ValidationContext ctx = buildValidationContext(null, null, null);

        // Generar propuesta
        RotationProposal proposal = RotationProjectionEngine.generateProposal(
                siteId, scheduleId, draftId, weekStart, orgZone,
                List.of(sub), Map.of(pattern5x2.id(), pattern5x2),
                List.of(manualShift), ctx, now
        );

        // Verificaciones
        assertThat(proposal.preservedExistingCount()).isEqualTo(1);
        // De los 5 días laborables del patrón, el martes ya tenía turno, por lo que se proyectaron 4 (L, X, J, V)
        assertThat(proposal.newlyProjectedCount()).isEqualTo(4);
        assertThat(proposal.combinedAssignments()).hasSize(5);

        // El turno del martes en la lista combinada debe ser exactamente el manual original
        DraftAssignment tuesdayShift = proposal.combinedAssignments().stream()
                .filter(a -> a.startsAt().atZone(orgZone).toLocalDate().equals(tuesday))
                .findFirst().orElseThrow();
        assertThat(tuesdayShift.id()).isEqualTo(manualShift.id());
        assertThat(tuesdayShift.startsAt()).isEqualTo(manualStart);
        assertThat(tuesdayShift.endsAt()).isEqualTo(manualEnd);

        // La validación no debe tener errores bloqueantes
        assertThat(proposal.validationResult().blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("4. Integración con ScheduleValidationEngine: detecta certificaciones faltantes o vencidas")
    void testIntegrationReportsCertificationMissing() {
        RotationPattern pattern = createStandard5x2Pattern();
        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, pattern.id(),
                weekStart, 0, weekStart, null, null, true, userId, null, null
        );

        // Puesto exige certificación certId, pero el colaborador no la tiene
        Map<UUID, Set<UUID>> reqCerts = Map.of(posId, Set.of(certId));
        Map<UUID, List<EmployeeCertificationSnapshot>> empCerts = Map.of(empAId, List.of()); // Sin certs

        ValidationContext ctx = buildValidationContext(null, reqCerts, empCerts);

        RotationProposal proposal = RotationProjectionEngine.generateProposal(
                siteId, scheduleId, draftId, weekStart, orgZone,
                List.of(sub), Map.of(pattern.id(), pattern),
                List.of(), ctx, now
        );

        assertThat(proposal.validationResult().canPublish()).isFalse();
        assertThat(proposal.validationResult().blockingErrors())
                .anyMatch(err -> err.code() == BlockingErrorCode.CERTIFICATION_MISSING);
    }

    @Test
    @DisplayName("5. Integración con ScheduleValidationEngine: detecta indisponibilidades y vacaciones activas")
    void testIntegrationReportsEmployeeUnavailable() {
        RotationPattern pattern = createStandard5x2Pattern();
        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, pattern.id(),
                weekStart, 0, weekStart, null, null, true, userId, null, null
        );

        // Colaborador tiene vacaciones/indisponibilidad aprobada el Miércoles 4 de noviembre
        LocalDate wednesday = weekStart.plusDays(2);
        Instant unavStart = wednesday.atStartOfDay(orgZone).toInstant();
        Instant unavEnd = wednesday.plusDays(1).atStartOfDay(orgZone).toInstant();
        UnavailabilitySnapshot vacation = new UnavailabilitySnapshot(
                UUID.randomUUID(), empAId, unavStart, unavEnd, false
        );

        ValidationContext ctx = buildValidationContext(List.of(vacation), null, null);

        RotationProposal proposal = RotationProjectionEngine.generateProposal(
                siteId, scheduleId, draftId, weekStart, orgZone,
                List.of(sub), Map.of(pattern.id(), pattern),
                List.of(), ctx, now
        );

        assertThat(proposal.validationResult().canPublish()).isFalse();
        assertThat(proposal.validationResult().blockingErrors())
                .anyMatch(err -> err.code() == BlockingErrorCode.EMPLOYEE_UNAVAILABLE);
    }

    @Test
    @DisplayName("6. Integración con ScheduleValidationEngine: detecta violación de descanso mínimo entre turnos")
    void testIntegrationReportsMinimumRestViolation() {
        // Patrón con salida a las 23:00 el día 0 (Lunes) y entrada a las 06:00 el día 1 (Martes)
        // Descanso: 7 horas = 420 minutos < 720 minutos requeridos por la política
        RotationPatternDay day0 = RotationPatternDay.work(
                0, LocalTime.of(15, 0), 0, LocalTime.of(23, 0), posId, List.of()
        );
        RotationPatternDay day1 = RotationPatternDay.work(
                1, LocalTime.of(6, 0), 0, LocalTime.of(14, 0), posId, List.of()
        );

        RotationPattern pattern = new RotationPattern(
                UUID.randomUUID(), orgId, siteId, "Turnos Cortos", null, 2, true, userId, null, null,
                List.of(day0, day1)
        );

        EmployeeRotationSubscription sub = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteId, empAId, pattern.id(),
                weekStart, 0, weekStart, null, null, true, userId, null, null
        );

        ValidationContext ctx = buildValidationContext(null, null, null);

        RotationProposal proposal = RotationProjectionEngine.generateProposal(
                siteId, scheduleId, draftId, weekStart, orgZone,
                List.of(sub), Map.of(pattern.id(), pattern),
                List.of(), ctx, now
        );

        assertThat(proposal.validationResult().canPublish()).isFalse();
        assertThat(proposal.validationResult().blockingErrors())
                .anyMatch(err -> err.code() == BlockingErrorCode.MINIMUM_REST_VIOLATION);
    }

    private RotationPattern createStandard5x2Pattern() {
        LocalTime start = LocalTime.of(8, 0);
        LocalTime end = LocalTime.of(16, 0);
        List<RotationPatternDayBreak> breaks = List.of(
                new RotationPatternDayBreak(UUID.randomUUID(), "ALMUERZO", 240, 30, false, true)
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
                UUID.randomUUID(), orgId, siteId, "5x2 Estándar", null, 7, true, userId, null, null, days
        );
    }
}
