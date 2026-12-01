package com.turnoshift.assisted.domain;

import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.WarningCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Unit: AssistedScheduleAssignmentEngine — motor determinista puro de asignación asistida (7.2)")
class AssistedScheduleAssignmentEngineTest {

    private UUID orgId;
    private UUID siteA;
    private UUID siteB;
    private UUID scheduleId;
    private UUID draftId;
    private LocalDate weekStart;
    private ZoneId orgZone;
    private Instant now;
    private UUID positionCookId;
    private UUID positionCashierId;
    private PolicyVersionSnapshot policy;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        siteA = UUID.randomUUID();
        siteB = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        draftId = UUID.randomUUID();
        weekStart = LocalDate.of(2026, 11, 23); // Lunes
        orgZone = ZoneId.of("America/Bogota");
        now = ZonedDateTime.of(weekStart, LocalTime.of(0, 0), orgZone).toInstant();
        positionCookId = UUID.randomUUID();
        positionCashierId = UUID.randomUUID();
        // Política estándar: 11 horas (660 min) de descanso mínimo continuo, 40 horas (2400 min) umbral aviso semanal
        policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2400);
    }

    private Instant toInstant(LocalDate date, LocalTime time) {
        return ZonedDateTime.of(date, time, orgZone).toInstant();
    }

    private StaffingRequirementWithPosition createRequirement(
            UUID positionId,
            String positionName,
            LocalDate date,
            LocalTime start,
            LocalTime end,
            int minEmployees
    ) {
        StaffingRequirement req = new StaffingRequirement(
                UUID.randomUUID(),
                orgId,
                siteA,
                weekStart,
                date,
                positionId,
                start,
                end,
                minEmployees,
                0L,
                UUID.randomUUID(),
                now,
                now
        );
        return new StaffingRequirementWithPosition(req, positionName, "CODE_" + positionName);
    }

    private ValidationContext buildContext(
            Map<UUID, EmployeeSnapshot> employees,
            Map<UUID, PositionSnapshot> positions,
            List<PublishedShiftRecord> externalCommitments,
            List<UnavailabilitySnapshot> unavailabilities,
            Map<UUID, Set<UUID>> positionRequiredCertifications,
            Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications,
            Set<UUID> actorAuthorizedSiteIds,
            boolean actorHasGlobalAccess
    ) {
        return new ValidationContext(
                orgId,
                siteA,
                scheduleId,
                weekStart,
                orgZone,
                policy,
                null,
                employees != null ? employees : Map.of(),
                positions != null ? positions : Map.of(
                        positionCookId, new PositionSnapshot(positionCookId, "Cocinero", true),
                        positionCashierId, new PositionSnapshot(positionCashierId, "Cajero", true)
                ),
                unavailabilities != null ? unavailabilities : List.of(),
                new FrontierShiftsSnapshot(List.of(), List.of()),
                now,
                0L,
                externalCommitments != null ? externalCommitments : List.of(),
                actorAuthorizedSiteIds != null ? actorAuthorizedSiteIds : Set.of(siteA),
                actorHasGlobalAccess,
                positionRequiredCertifications != null ? positionRequiredCertifications : Map.of(),
                employeeCertifications != null ? employeeCertifications : Map.of(),
                Map.of()
        );
    }

    // =========================================================================
    // 1. DETERMINISMO CON ENTRADAS REORDENADAS
    // =========================================================================
    @Test
    @DisplayName("Determinismo: Reordenar la lista de requisitos y de colaboradores produce propuestas y métricas idénticas")
    void determinismWithReorderedInputs() {
        StaffingRequirementWithPosition req1 = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );
        StaffingRequirementWithPosition req2 = createRequirement(
                positionCookId, "Cocinero", weekStart.plusDays(1), LocalTime.of(10, 0), LocalTime.of(18, 0), 1
        );
        StaffingRequirementWithPosition req3 = createRequirement(
                positionCashierId, "Cajero", weekStart, LocalTime.of(9, 0), LocalTime.of(17, 0), 1
        );

        UUID emp1Id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID emp2Id = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID emp3Id = UUID.fromString("00000000-0000-0000-0000-000000000003");

        Map<UUID, EmployeeSnapshot> employees1 = Map.of(
                emp1Id, new EmployeeSnapshot(emp1Id, "Carlos Mendoza", positionCookId, true, Set.of(siteA)),
                emp2Id, new EmployeeSnapshot(emp2Id, "Beatriz Silva", positionCookId, true, Set.of(siteA)),
                emp3Id, new EmployeeSnapshot(emp3Id, "Ana Morales", positionCashierId, true, Set.of(siteA))
        );

        List<StaffingRequirementWithPosition> reqs1 = List.of(req1, req2, req3);
        List<StaffingRequirementWithPosition> reqs2 = List.of(req3, req1, req2); // Orden diferente

        ValidationContext ctx1 = buildContext(employees1, null, null, null, null, null, Set.of(siteA), false);

        AssistedAssignmentProposal prop1 = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone, reqs1, List.of(), ctx1, Map.of(), now
        );

        AssistedAssignmentProposal prop2 = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone, reqs2, List.of(), ctx1, Map.of(), now
        );

        assertThat(prop1.proposedAssignments()).hasSize(3);
        assertThat(prop2.proposedAssignments()).hasSize(3);

        // Mismos turnos generados, independientemente del orden de inserción de los requisitos,
        // con identidad temporal estable determinista (no UUID aleatorio)
        for (int i = 0; i < prop1.proposedAssignments().size(); i++) {
            DraftAssignment a1 = prop1.proposedAssignments().get(i);
            DraftAssignment a2 = prop2.proposedAssignments().get(i);
            assertThat(a1.id()).isNotNull();
            assertThat(a1.id()).isEqualTo(a2.id());
            assertThat(a1.employeeId()).isEqualTo(a2.employeeId());
            assertThat(a1.positionId()).isEqualTo(a2.positionId());
            assertThat(a1.startsAt()).isEqualTo(a2.startsAt());
            assertThat(a1.endsAt()).isEqualTo(a2.endsAt());
            assertThat(a1.origin()).isEqualTo("ASSISTED");
        }

        // Resúmenes y reportes idénticos
        assertThat(prop1.report().summary()).isEqualTo(prop2.report().summary());
        assertThat(prop1.validationResult().blockingErrors()).isEmpty();
        assertThat(prop2.validationResult().blockingErrors()).isEmpty();
    }

    // =========================================================================
    // 2. DÉFICIT RESIDUAL CON PAUSAS (reducesCoverage true vs false)
    // =========================================================================
    @Test
    @DisplayName("Pausas: Pausa con reducesCoverage=true crea déficit residual cubierto por motor; reducesCoverage=false no crea déficit")
    void residualDeficitWithPauses() {
        StaffingRequirementWithPosition req = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );

        UUID empManualId = UUID.randomUUID();
        UUID empAssistedId = UUID.randomUUID();

        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empManualId, new EmployeeSnapshot(empManualId, "Elena Rivas", positionCookId, true, Set.of(siteA)),
                empAssistedId, new EmployeeSnapshot(empAssistedId, "David Peña", positionCookId, true, Set.of(siteA))
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        // Caso A: Pausa para almuerzo 12:00-13:00 con reducesCoverage = true
        PlannedBreak breakReducing = new PlannedBreak(
                UUID.randomUUID(), "ALMUERZO", toInstant(weekStart, LocalTime.of(12, 0)), toInstant(weekStart, LocalTime.of(13, 0)), true, true
        );
        DraftAssignment existingWithCoverageBreak = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empManualId, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                now, now, List.of(breakReducing), "MANUAL"
        );

        AssistedAssignmentProposal propA = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(existingWithCoverageBreak), ctx, Map.of(), now
        );

        // Debe generar exactamente 1 turno de 60 minutos para cubrir el bache de 12:00 a 13:00
        assertThat(propA.proposedAssignments()).hasSize(1);
        DraftAssignment assistedShift = propA.proposedAssignments().get(0);
        assertThat(assistedShift.employeeId()).isEqualTo(empAssistedId);
        assertThat(assistedShift.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(12, 0)));
        assertThat(assistedShift.endsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(13, 0)));
        assertThat(assistedShift.durationMinutes()).isEqualTo(60);
        assertThat(assistedShift.origin()).isEqualTo("ASSISTED");

        // El turno manual existente se conserva intacto
        assertThat(propA.combinedAssignments()).hasSize(2);
        assertThat(propA.combinedAssignments().get(0).origin()).isEqualTo("MANUAL");

        StaffingSegmentReport segReportA = propA.report().segments().get(0);
        assertThat(segReportA.status()).isEqualTo(SegmentCoverageStatus.TOTALMENTE_CUBIERTO);
        assertThat(segReportA.remainingDeficit()).isEqualTo(0);
        assertThat(segReportA.assignedCount()).isEqualTo(1);

        // Caso B: Pausa con reducesCoverage = false (descanso ergonómico donde el colaborador no descuenta cobertura)
        PlannedBreak breakNotReducing = new PlannedBreak(
                UUID.randomUUID(), "DESCANSO_CORTO", toInstant(weekStart, LocalTime.of(12, 0)), toInstant(weekStart, LocalTime.of(13, 0)), true, false
        );
        DraftAssignment existingNonReducingBreak = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empManualId, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                now, now, List.of(breakNotReducing), "MANUAL"
        );

        AssistedAssignmentProposal propB = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(existingNonReducingBreak), ctx, Map.of(), now
        );

        // No hay déficit: el motor no genera turnos
        assertThat(propB.proposedAssignments()).isEmpty();
        StaffingSegmentReport segReportB = propB.report().segments().get(0);
        assertThat(segReportB.status()).isEqualTo(SegmentCoverageStatus.TOTALMENTE_CUBIERTO);
        assertThat(segReportB.remainingDeficit()).isEqualTo(0);
        assertThat(segReportB.initiallyCoveredCount()).isEqualTo(1);
    }

    // =========================================================================
    // 3. TURNOS NOCTURNOS (Cruce de medianoche y descanso interjornada)
    // =========================================================================
    @Test
    @DisplayName("Turnos nocturnos: Maneja cruce de medianoche en turnos existentes y evalúa descanso mínimo obligatorio")
    void overnightShiftWithMidnightCrossingAndRestCheck() {
        UUID empOvernight = UUID.randomUUID();
        UUID empFree = UUID.randomUUID();

        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empOvernight, new EmployeeSnapshot(empOvernight, "Andrés Nocturno", positionCookId, true, Set.of(siteA)),
                empFree, new EmployeeSnapshot(empFree, "Felipe Despejado", positionCookId, true, Set.of(siteA))
        );

        // Andrés trabajó en turno nocturno que cruza medianoche: Lunes 22:00 a Martes 06:00
        // con una pausa que reduce cobertura de 02:00 a 03:00 de la madrugada del martes
        PlannedBreak nightBreak = new PlannedBreak(
                UUID.randomUUID(), "PAUSA_NOCTURNA",
                toInstant(weekStart.plusDays(1), LocalTime.of(2, 0)),
                toInstant(weekStart.plusDays(1), LocalTime.of(3, 0)),
                true, true
        );
        DraftAssignment overnightShift = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empOvernight, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(22, 0)), toInstant(weekStart.plusDays(1), LocalTime.of(6, 0))),
                now, now, List.of(nightBreak), "MANUAL"
        );

        // Requisito 1: Martes de 02:00 a 03:00 (cubre el déficit residual de la pausa nocturna)
        StaffingRequirementWithPosition reqNightPause = createRequirement(
                positionCookId, "Cocinero", weekStart.plusDays(1), LocalTime.of(2, 0), LocalTime.of(3, 0), 1
        );

        // Requisito 2: Martes de 15:00 a 22:00:
        // - Andrés terminó a las 06:00 -> descanso hasta las 15:00 es 9h (540 min < 660 min) -> descartado por descanso mínimo
        // - Felipe terminó su turno de cobertura de pausa a las 03:00 -> descanso hasta las 15:00 es 12h (720 min >= 660 min) -> apto
        StaffingRequirementWithPosition reqTuesdayDay = createRequirement(
                positionCookId, "Cocinero", weekStart.plusDays(1), LocalTime.of(15, 0), LocalTime.of(22, 0), 1
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        AssistedAssignmentProposal prop = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(reqNightPause, reqTuesdayDay), List.of(overnightShift), ctx, Map.of(), now
        );

        // Felipe debe ser asignado a ambos tramos
        assertThat(prop.proposedAssignments()).hasSize(2);
        DraftAssignment pauseCoverage = prop.proposedAssignments().stream()
                .filter(a -> a.startsAt().equals(toInstant(weekStart.plusDays(1), LocalTime.of(2, 0))))
                .findFirst().orElseThrow();
        DraftAssignment dayShift = prop.proposedAssignments().stream()
                .filter(a -> a.startsAt().equals(toInstant(weekStart.plusDays(1), LocalTime.of(15, 0))))
                .findFirst().orElseThrow();

        assertThat(pauseCoverage.employeeId()).isEqualTo(empFree);
        assertThat(pauseCoverage.durationMinutes()).isEqualTo(60);

        assertThat(dayShift.employeeId()).isEqualTo(empFree);
        assertThat(dayShift.durationMinutes()).isEqualTo(420);

        // Sin errores de bloqueo en la propuesta combinada
        assertThat(prop.validationResult().blockingErrors()).isEmpty();
    }

    // =========================================================================
    // 4. LÍMITES DE DURACIÓN SHIFTINTERVAL (45 min válido, < 15 min reportado pendiente)
    // =========================================================================
    @Test
    @DisplayName("Límites de duración: Turno de 45 min es válido; microdéficit < 15 min queda pendiente sin inventar demanda")
    void durationLimits_45MinValid_microDeficitPending() {
        // Sub-caso A: Requisito de 45 minutos (11:15 a 12:00)
        StaffingRequirementWithPosition req45Min = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(11, 15), LocalTime.of(12, 0), 1
        );

        UUID empId = UUID.randomUUID();
        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empId, new EmployeeSnapshot(empId, "Gabriel Vega", positionCookId, true, Set.of(siteA))
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        AssistedAssignmentProposal propA = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req45Min), List.of(), ctx, Map.of(), now
        );

        assertThat(propA.proposedAssignments()).hasSize(1);
        DraftAssignment shift45 = propA.proposedAssignments().get(0);
        assertThat(shift45.durationMinutes()).isEqualTo(45);
        assertThat(shift45.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(11, 15)));
        assertThat(shift45.endsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(12, 0)));

        // Sub-caso B: Turno existente de 8 horas con pausa de 10 minutos (12:00 a 12:10) que reduce cobertura
        StaffingRequirementWithPosition reqFull = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );

        PlannedBreak microBreak = new PlannedBreak(
                UUID.randomUUID(), "PAUSA_CORTA", toInstant(weekStart, LocalTime.of(12, 0)), toInstant(weekStart, LocalTime.of(12, 10)), true, true
        );
        DraftAssignment existingWithMicroBreak = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empId, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                now, now, List.of(microBreak), "MANUAL"
        );

        AssistedAssignmentProposal propB = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(reqFull), List.of(existingWithMicroBreak), ctx, Map.of(), now
        );

        // El motor NO debe sintetizar un turno de 10 minutos (< 15 min) ni extenderlo artificialmente
        assertThat(propB.proposedAssignments()).isEmpty();

        // El informe debe reflejar el tramo deficitario como pendiente sin cubrir
        StaffingSegmentReport segReportB = propB.report().segments().get(0);
        assertThat(segReportB.remainingDeficit()).isEqualTo(1);
        assertThat(segReportB.status()).isEqualTo(SegmentCoverageStatus.PARCIALMENTE_CUBIERTO);
    }

    // =========================================================================
    // 5. CONFLICTO CROSS-SITE CON PRESERVACIÓN DE PRIVACIDAD
    // =========================================================================
    @Test
    @DisplayName("Privacidad cross-site: Descarte enmascarado cuando el supervisor no tiene acceso a la otra sede")
    void crossSiteConflict_privacyMaskingWhenUnauthorized() {
        StaffingRequirementWithPosition req = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );

        UUID empCross = UUID.randomUUID();
        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empCross, new EmployeeSnapshot(empCross, "Héctor Osorio", positionCookId, true, Set.of(siteA, siteB))
        );

        // Héctor tiene un turno publicado en Sede B (ajena) durante el mismo horario
        PublishedShiftRecord crossSiteCommitment = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), weekStart,
                empCross, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                "Héctor Osorio", "Cocinero", siteB, "Sede B Secreta", List.of()
        );

        // El supervisor solo está autorizado en Sede A y no tiene acceso global
        ValidationContext ctx = buildContext(
                employees, null, List.of(crossSiteCommitment), null, null, null, Set.of(siteA), false
        );

        AssistedAssignmentProposal prop = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(), ctx, Map.of(), now
        );

        // No se asigna a Héctor
        assertThat(prop.proposedAssignments()).isEmpty();

        StaffingSegmentReport segReport = prop.report().segments().get(0);
        assertThat(segReport.remainingDeficit()).isEqualTo(1);
        assertThat(segReport.discardedCandidates()).hasSize(1);

        DiscardedCandidate discarded = segReport.discardedCandidates().get(0);
        assertThat(discarded.employeeId()).isEqualTo(empCross);
        assertThat(discarded.reason()).isEqualTo(DiscardReason.CROSS_SITE_SCHEDULE_CONFLICT);
        // Mensaje genérico de confidencialidad que no menciona ni filtra la sede B
        assertThat(discarded.detail()).isEqualTo(
                "El colaborador presenta un compromiso oficial o descanso obligatorio con otra sede de la organización."
        );
        assertThat(discarded.detail()).doesNotContain("Sede B");
        assertThat(discarded.detail()).doesNotContain(siteB.toString());
    }

    // =========================================================================
    // 6. PROPAGACIÓN DINÁMICA EN LA MISMA CORRIDA (Evitar auto-solapamientos)
    // =========================================================================
    @Test
    @DisplayName("Propagación dinámica: Un colaborador seleccionado para un turno no puede ser propuesto en otro turno solapado")
    void inRunDynamicPropagation_preventsDoubleAssignmentAndOverlaps() {
        // Un requerimiento que exige 2 colaboradores simultáneos de 08:00 a 12:00
        StaffingRequirementWithPosition reqMulti = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(12, 0), 2
        );

        UUID emp1Id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID emp2Id = UUID.fromString("00000000-0000-0000-0000-000000000002");

        // Emp1 ("Alberto") y Emp2 ("Bernardo"). Alberto ganaría por orden alfabético si ambos compitieran
        Map<UUID, EmployeeSnapshot> employees = Map.of(
                emp1Id, new EmployeeSnapshot(emp1Id, "Alberto Ramos", positionCookId, true, Set.of(siteA)),
                emp2Id, new EmployeeSnapshot(emp2Id, "Bernardo Cruz", positionCookId, true, Set.of(siteA))
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        AssistedAssignmentProposal prop = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(reqMulti), List.of(), ctx, Map.of(), now
        );

        assertThat(prop.proposedAssignments()).hasSize(2);

        // Alberto toma la primera vacante; en la segunda iteración de la misma corrida, Alberto se descarta por SHIFT_OVERLAP
        // con la propuesta recién generada, asignándose la segunda vacante a Bernardo
        DraftAssignment a1 = prop.proposedAssignments().get(0);
        DraftAssignment a2 = prop.proposedAssignments().get(1);

        assertThat(a1.employeeId()).isEqualTo(emp1Id);
        assertThat(a2.employeeId()).isEqualTo(emp2Id);
        assertThat(a1.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(8, 0)));
        assertThat(a2.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(8, 0)));

        StaffingSegmentReport report = prop.report().segments().get(0);
        assertThat(report.status()).isEqualTo(SegmentCoverageStatus.TOTALMENTE_CUBIERTO);
        assertThat(report.remainingDeficit()).isEqualTo(0);
        assertThat(report.assignedCount()).isEqualTo(2);

        // Sin errores de solapamiento en la validación
        assertThat(prop.validationResult().blockingErrors()).isEmpty();
    }

    // =========================================================================
    // 7. SCORING MULTINIVEL Y ADVERTENCIA SEMANAL
    // =========================================================================
    @Test
    @DisplayName("Scoring y advertencia semanal: Prioriza disponibilidad habitual y carga semanal; exceso emite advertencia sin bloquear")
    void scoringAndWeeklyWarningThreshold() {
        StaffingRequirementWithPosition req = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1 // 480 min
        );

        UUID empPref = UUID.randomUUID();
        UUID empBusy = UUID.randomUUID();

        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empPref, new EmployeeSnapshot(empPref, "Javier Preferente", positionCookId, true, Set.of(siteA)),
                empBusy, new EmployeeSnapshot(empBusy, "Marcos Ocupado", positionCookId, true, Set.of(siteA))
        );

        // Javier tiene configurada franja habitual para el Lunes (1 = Lunes) de 08:00 a 16:00
        WeeklyAvailabilitySlot slotJavier = new WeeklyAvailabilitySlot(
                UUID.randomUUID(), orgId, empPref, 1, LocalTime.of(8, 0), LocalTime.of(16, 0)
        );
        Map<UUID, List<WeeklyAvailabilitySlot>> availabilities = Map.of(
                empPref, List.of(slotJavier)
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        // Ambos con 0 horas: Javier debe ganar por P1 (preferencia habitual declarada)
        AssistedAssignmentProposal propA = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(), ctx, availabilities, now
        );

        assertThat(propA.proposedAssignments()).hasSize(1);
        DraftAssignment winnerA = propA.proposedAssignments().get(0);
        assertThat(winnerA.employeeId()).isEqualTo(empPref);
        assertThat(propA.report().segments().get(0).assignedEmployees().get(0).preferenceMatched()).isTrue();

        // Sub-caso B: Advertencia semanal RN-023
        // Marcos tiene ya 2100 minutos en turnos existentes en la misma semana de planificación
        // (4 turnos de 8h = 1920 min de lunes a jueves + 1 turno de 3h = 180 min el viernes = 2100 min).
        // El nuevo turno del sábado de 480 min lleva su total a 2580 min (> 2400 min de política).
        List<DraftAssignment> previousShiftsMarcos = List.of(
                new DraftAssignment(
                        UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                        empBusy, positionCookId,
                        ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                        now, now, List.of(), "MANUAL"
                ),
                new DraftAssignment(
                        UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                        empBusy, positionCookId,
                        ShiftInterval.of(toInstant(weekStart.plusDays(1), LocalTime.of(8, 0)), toInstant(weekStart.plusDays(1), LocalTime.of(16, 0))),
                        now, now, List.of(), "MANUAL"
                ),
                new DraftAssignment(
                        UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                        empBusy, positionCookId,
                        ShiftInterval.of(toInstant(weekStart.plusDays(2), LocalTime.of(8, 0)), toInstant(weekStart.plusDays(2), LocalTime.of(16, 0))),
                        now, now, List.of(), "MANUAL"
                ),
                new DraftAssignment(
                        UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                        empBusy, positionCookId,
                        ShiftInterval.of(toInstant(weekStart.plusDays(3), LocalTime.of(8, 0)), toInstant(weekStart.plusDays(3), LocalTime.of(16, 0))),
                        now, now, List.of(), "MANUAL"
                ),
                new DraftAssignment(
                        UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                        empBusy, positionCookId,
                        ShiftInterval.of(toInstant(weekStart.plusDays(4), LocalTime.of(8, 0)), toInstant(weekStart.plusDays(4), LocalTime.of(11, 0))),
                        now, now, List.of(), "MANUAL"
                )
        );

        // Solo Marcos está en la plantilla
        Map<UUID, EmployeeSnapshot> onlyBusy = Map.of(
                empBusy, new EmployeeSnapshot(empBusy, "Marcos Ocupado", positionCookId, true, Set.of(siteA))
        );
        ValidationContext ctxBusy = buildContext(onlyBusy, null, null, null, null, null, Set.of(siteA), false);

        // Requisito para el sábado para evitar solapamiento con los turnos previos
        StaffingRequirementWithPosition reqSaturday = createRequirement(
                positionCookId, "Cocinero", weekStart.plusDays(5), LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );

        AssistedAssignmentProposal propB = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(reqSaturday), previousShiftsMarcos, ctxBusy, Map.of(), now
        );

        // Marcos es asignado (la advertencia no bloquea)
        assertThat(propB.proposedAssignments()).hasSize(1);
        DraftAssignment winnerB = propB.proposedAssignments().get(0);
        assertThat(winnerB.employeeId()).isEqualTo(empBusy);

        // Se registra la advertencia operativa en validationResult
        assertThat(propB.validationResult().blockingErrors()).isEmpty();
        assertThat(propB.validationResult().warnings()).isNotEmpty();
        assertThat(propB.validationResult().warnings().stream()
                .anyMatch(w -> w.code() == WarningCode.WEEKLY_PLANNED_MINUTES_EXCEEDED && w.employeeId().equals(empBusy))).isTrue();
    }

    // =========================================================================
    // 8. REGLAS DURAS: Puesto, Certificación Vencida e Indisponibilidad
    // =========================================================================
    @Test
    @DisplayName("Reglas duras: Descarta correctamente por discordancia de puesto, certificación vencida e indisponibilidad")
    void hardEligibility_discardsProperly() {
        StaffingRequirementWithPosition req = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 1
        );

        UUID empWrongPos = UUID.randomUUID();
        UUID empExpiredCert = UUID.randomUUID();
        UUID empSick = UUID.randomUUID();
        UUID empValid = UUID.randomUUID();

        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empWrongPos, new EmployeeSnapshot(empWrongPos, "Pedro Cajero", positionCashierId, true, Set.of(siteA)),
                empExpiredCert, new EmployeeSnapshot(empExpiredCert, "Rosa Vencida", positionCookId, true, Set.of(siteA)),
                empSick, new EmployeeSnapshot(empSick, "Sara Médica", positionCookId, true, Set.of(siteA)),
                empValid, new EmployeeSnapshot(empValid, "Tomás Válido", positionCookId, true, Set.of(siteA))
        );

        // Certificación obligatoria de cocina
        UUID certFoodId = UUID.randomUUID();
        Map<UUID, Set<UUID>> reqCerts = Map.of(positionCookId, Set.of(certFoodId));

        // Rosa tiene certificación pero venció antes de la semana
        EmployeeCertificationSnapshot expiredCert = new EmployeeCertificationSnapshot(
                certFoodId, "CERT_MANIPULADOR",
                toInstant(weekStart.minusDays(60), LocalTime.of(0, 0)),
                toInstant(weekStart.minusDays(1), LocalTime.of(0, 0)),
                true
        );
        // Tomás tiene certificación vigente
        EmployeeCertificationSnapshot validCert = new EmployeeCertificationSnapshot(
                certFoodId, "CERT_MANIPULADOR",
                toInstant(weekStart.minusDays(60), LocalTime.of(0, 0)),
                toInstant(weekStart.plusDays(60), LocalTime.of(0, 0)),
                true
        );
        Map<UUID, List<EmployeeCertificationSnapshot>> empCerts = Map.of(
                empExpiredCert, List.of(expiredCert),
                empValid, List.of(validCert)
        );

        // Sara tiene indisponibilidad médica el lunes de 07:00 a 17:00
        UnavailabilitySnapshot sickUnavailability = new UnavailabilitySnapshot(
                UUID.randomUUID(), empSick,
                toInstant(weekStart, LocalTime.of(7, 0)),
                toInstant(weekStart, LocalTime.of(17, 0)),
                false
        );

        ValidationContext ctx = buildContext(
                employees, null, null, List.of(sickUnavailability), reqCerts, empCerts, Set.of(siteA), false
        );

        AssistedAssignmentProposal prop = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(), ctx, Map.of(), now
        );

        // Solo Tomás debe ser asignado
        assertThat(prop.proposedAssignments()).hasSize(1);
        DraftAssignment winner = prop.proposedAssignments().get(0);
        assertThat(winner.employeeId()).isEqualTo(empValid);

        StaffingSegmentReport segReport = prop.report().segments().get(0);
        assertThat(segReport.status()).isEqualTo(SegmentCoverageStatus.TOTALMENTE_CUBIERTO);
        assertThat(prop.validationResult().blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("Reporte de cobertura: Dos turnos consecutivos cubren una sola plaza durante toda la franja")
    void twoConsecutiveShiftsCoverSingleSlotAcrossEntireWindow_reportsTwoShiftsAndOneCoveredSlot() {
        // Requerimiento de 2 plazas de 08:00 a 16:00
        StaffingRequirementWithPosition req = createRequirement(
                positionCookId, "Cocinero", weekStart, LocalTime.of(8, 0), LocalTime.of(16, 0), 2
        );

        UUID empInitial1 = UUID.randomUUID();
        UUID empInitial2 = UUID.randomUUID();
        UUID empCandidate1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID empCandidate2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

        Map<UUID, EmployeeSnapshot> employees = Map.of(
                empInitial1, new EmployeeSnapshot(empInitial1, "Elena Previa", positionCookId, true, Set.of(siteA)),
                empInitial2, new EmployeeSnapshot(empInitial2, "Mario Previo", positionCookId, true, Set.of(siteA)),
                empCandidate1, new EmployeeSnapshot(empCandidate1, "Alberto Candidato", positionCookId, true, Set.of(siteA)),
                empCandidate2, new EmployeeSnapshot(empCandidate2, "Bernardo Candidato", positionCookId, true, Set.of(siteA))
        );

        // Turnos previos: Elena (08:00-12:00) y Mario (12:00-16:00) cubren de forma continua la 1ª plaza
        DraftAssignment shiftElena = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empInitial1, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(8, 0)), toInstant(weekStart, LocalTime.of(12, 0))),
                now, now, List.of(), "MANUAL"
        );
        DraftAssignment shiftMario = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empInitial2, positionCookId,
                ShiftInterval.of(toInstant(weekStart, LocalTime.of(12, 0)), toInstant(weekStart, LocalTime.of(16, 0))),
                now, now, List.of(), "MANUAL"
        );

        ValidationContext ctx = buildContext(employees, null, null, null, null, null, Set.of(siteA), false);

        AssistedAssignmentProposal prop = AssistedScheduleAssignmentEngine.generateProposal(
                siteA, scheduleId, draftId, weekStart, orgZone,
                List.of(req), List.of(shiftElena, shiftMario), ctx, Map.of(), now
        );

        // 1. Debe reportar dos turnos propuestos por el motor
        assertThat(prop.proposedAssignments()).hasSize(2);
        DraftAssignment prop1 = prop.proposedAssignments().get(0);
        DraftAssignment prop2 = prop.proposedAssignments().get(1);

        assertThat(prop1.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(8, 0)));
        assertThat(prop1.endsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(12, 0)));
        assertThat(prop2.startsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(12, 0)));
        assertThat(prop2.endsAt()).isEqualTo(toInstant(weekStart, LocalTime.of(16, 0)));

        // 2. Reporte por tramo: la cobertura final real es 2 plazas (1 inicial + 1 incremental cubierta por dos turnos)
        StaffingSegmentReport segReport = prop.report().segments().get(0);
        assertThat(segReport.requiredCount()).isEqualTo(2);
        assertThat(segReport.initiallyCoveredCount()).isEqualTo(1);
        assertThat(segReport.assignedCount()).isEqualTo(2); // Dos turnos sugeridos en assignedEmployees
        assertThat(segReport.finalCoveredCount()).isEqualTo(2); // Cobertura efectiva real (no 3)
        assertThat(segReport.remainingDeficit()).isEqualTo(0);
        assertThat(segReport.status()).isEqualTo(SegmentCoverageStatus.TOTALMENTE_CUBIERTO);

        // 3. Resumen global: Una sola plaza cubierta por el motor, 100 % de cobertura y déficit cero
        AssistedAssignmentSummary summary = prop.report().summary();
        assertThat(summary.totalRequiredSlots()).isEqualTo(2);
        assertThat(summary.initiallyCoveredSlots()).isEqualTo(1);
        assertThat(summary.assignedByEngineSlots()).isEqualTo(1); // Incremento de cobertura = 1 plaza cubierta
        assertThat(summary.finalCoveredSlots()).isEqualTo(2);
        assertThat(summary.remainingDeficitSlots()).isEqualTo(0); // Déficit cero
        assertThat(summary.coveragePercentage()).isEqualTo(100.0); // 100 % de cobertura
    }
}
