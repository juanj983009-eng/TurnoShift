package com.turnoshift.schedule.domain.validation;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ShiftInterval;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Unit: ScheduleValidationEngine — validación determinista de certificaciones obligatorias por puesto")
class ScheduleValidationEngineCertificationTest {

    private UUID orgId;
    private UUID siteId;
    private UUID scheduleId;
    private LocalDate weekStart;
    private ZoneId orgZone;
    private PolicyVersionSnapshot policy;
    private UUID employeeId;
    private UUID positionId;
    private UUID certId;
    private Instant now;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        siteId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        weekStart = LocalDate.of(2026, 11, 2); // Lunes
        orgZone = ZoneId.of("America/Bogota");
        policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2400); // 11h descanso, 40h límite semanal
        employeeId = UUID.randomUUID();
        positionId = UUID.randomUUID();
        certId = UUID.randomUUID();
        now = weekStart.atStartOfDay(orgZone).toInstant().minus(Duration.ofDays(1)); // Domingo previo
    }

    private ValidationContext createContext(
            Map<UUID, Set<UUID>> positionRequiredCertifications,
            Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications,
            Map<UUID, String> certificationCodes
    ) {
        return new ValidationContext(
                orgId,
                siteId,
                scheduleId,
                weekStart,
                orgZone,
                policy,
                null,
                Map.of(employeeId, new EmployeeSnapshot(employeeId, "Juan Pérez", positionId, true)),
                Map.of(positionId, new PositionSnapshot(positionId, "Operador Clínico", true)),
                List.of(),
                new FrontierShiftsSnapshot(List.of(), List.of()),
                now,
                0L,
                List.of(),
                Set.of(siteId),
                true,
                positionRequiredCertifications != null ? positionRequiredCertifications : Map.of(),
                employeeCertifications != null ? employeeCertifications : Map.of(),
                certificationCodes != null ? certificationCodes : Map.of(certId, "CERT-BLS")
        );
    }

    private DraftAssignment createAssignment(Instant startsAt, Instant endsAt) {
        return new DraftAssignment(
                UUID.randomUUID(),
                orgId,
                scheduleId,
                UUID.randomUUID(),
                null,
                null,
                employeeId,
                positionId,
                ShiftInterval.of(startsAt, endsAt),
                Instant.now(),
                Instant.now()
        );
    }

    @Test
    @DisplayName("Puesto sin requisitos obligatorios: pasa validación sin errores de certificación (compatibilidad hacia atrás)")
    void puestoSinRequisitos_pasaValidacionSinErrores() {
        Instant shiftStart = weekStart.atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        ValidationContext ctx = createContext(Map.of(), Map.of(), Map.of());
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("Colaborador sin acreditación para puesto con requisito: emite error bloqueante CERTIFICATION_MISSING")
    void colaboradorSinAcreditacion_emiteErrorCertificationMissing() {
        Instant shiftStart = weekStart.atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).hasSize(1);
        ValidationBlockingError error = result.blockingErrors().get(0);
        assertThat(error.code()).isEqualTo(BlockingErrorCode.CERTIFICATION_MISSING);
        assertThat(error.details().get("certificationCode")).isEqualTo("CERT-BLS");
        assertThat(error.employeeId()).isEqualTo(employeeId);
    }

    @Test
    @DisplayName("Acreditación inicia después del inicio del turno: emite error bloqueante CERTIFICATION_NOT_YET_VALID")
    void acreditacionIniciaDespuesDelInicioTurno_emiteErrorCertificationNotYetValid() {
        // Turno el lunes 2 de nov
        Instant shiftStart = weekStart.atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        // Acreditación inicia el martes 3 de nov
        LocalDate validFrom = weekStart.plusDays(1);
        CertificationValidityCalculator.UtcInterval utcInterval =
                CertificationValidityCalculator.toUtcInterval(validFrom, null, orgZone);

        EmployeeCertificationSnapshot snapshot = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS",
                utcInterval.start(), utcInterval.endExclusive(), true
        );

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(snapshot)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).hasSize(1);
        ValidationBlockingError error = result.blockingErrors().get(0);
        assertThat(error.code()).isEqualTo(BlockingErrorCode.CERTIFICATION_NOT_YET_VALID);
    }

    @Test
    @DisplayName("Acreditación vence antes del fin del turno: emite error bloqueante CERTIFICATION_EXPIRED")
    void acreditacionVenceAntesDelFinDelTurno_emiteErrorCertificationExpired() {
        // Turno el martes 3 de nov
        Instant shiftStart = weekStart.plusDays(1).atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.plusDays(1).atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        // Acreditación venció el lunes 2 de nov
        LocalDate validFrom = weekStart.minusMonths(1);
        LocalDate validUntil = weekStart; // Lunes
        CertificationValidityCalculator.UtcInterval utcInterval =
                CertificationValidityCalculator.toUtcInterval(validFrom, validUntil, orgZone);

        EmployeeCertificationSnapshot snapshot = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS",
                utcInterval.start(), utcInterval.endExclusive(), true
        );

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(snapshot)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).hasSize(1);
        ValidationBlockingError error = result.blockingErrors().get(0);
        assertThat(error.code()).isEqualTo(BlockingErrorCode.CERTIFICATION_EXPIRED);
    }

    @Test
    @DisplayName("Turno nocturno con renovación consecutiva sin huecos: cubre turno completo y aprueba validación")
    void turnoNocturno_coberturaContinuaConRenovacionSinHueco_pasaValidacion() {
        // Turno nocturno: Domingo 22:00 a Lunes 06:00
        LocalDate sunday = weekStart.minusDays(1);
        Instant shiftStart = sunday.atTime(22, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(6, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        // Acreditación 1: hasta el Domingo inclusive (termina 23:59:59.999...)
        CertificationValidityCalculator.UtcInterval interval1 =
                CertificationValidityCalculator.toUtcInterval(sunday.minusMonths(6), sunday, orgZone);
        // Acreditación 2 (renovación): desde el Lunes inclusive
        CertificationValidityCalculator.UtcInterval interval2 =
                CertificationValidityCalculator.toUtcInterval(weekStart, weekStart.plusMonths(6), orgZone);

        EmployeeCertificationSnapshot snap1 = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", interval1.start(), interval1.endExclusive(), true
        );
        EmployeeCertificationSnapshot snap2 = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", interval2.start(), interval2.endExclusive(), true
        );

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(snap1, snap2)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("Turno nocturno vence a medianoche sin renovación: emite error bloqueante CERTIFICATION_EXPIRED")
    void turnoNocturno_venceAMedianocheSinRenovacion_emiteErrorCertificationExpired() {
        // Turno nocturno: Domingo 22:00 a Lunes 06:00
        LocalDate sunday = weekStart.minusDays(1);
        Instant shiftStart = sunday.atTime(22, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(6, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        // Acreditación vence el Domingo a medianoche y no hay renovación
        CertificationValidityCalculator.UtcInterval interval1 =
                CertificationValidityCalculator.toUtcInterval(sunday.minusMonths(6), sunday, orgZone);

        EmployeeCertificationSnapshot snap1 = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", interval1.start(), interval1.endExclusive(), true
        );

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(snap1)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).hasSize(1);
        ValidationBlockingError error = result.blockingErrors().get(0);
        assertThat(error.code()).isEqualTo(BlockingErrorCode.CERTIFICATION_EXPIRED);
    }

    @Test
    @DisplayName("Acreditación revocada: es ignorada por el motor determinista y emite CERTIFICATION_MISSING")
    void acreditacionRevocada_esIgnoradaYEmiteErrorCertificationMissing() {
        Instant shiftStart = weekStart.atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        // Acreditación cubre las fechas pero isActive = false (revocada)
        CertificationValidityCalculator.UtcInterval interval =
                CertificationValidityCalculator.toUtcInterval(weekStart.minusMonths(1), weekStart.plusMonths(1), orgZone);

        EmployeeCertificationSnapshot revokedSnapshot = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", interval.start(), interval.endExclusive(), false
        );

        ValidationContext ctx = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(revokedSnapshot)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));

        assertThat(result.blockingErrors()).hasSize(1);
        assertThat(result.blockingErrors().get(0).code()).isEqualTo(BlockingErrorCode.CERTIFICATION_MISSING);
    }

    @Test
    @DisplayName("ValidationFingerprintCalculator: la presencia y mutación de requisitos o acreditaciones altera la huella")
    void mutacionDeRequisitosOAcreditaciones_alteraValidationFingerprint() {
        Instant shiftStart = weekStart.atTime(8, 0).atZone(orgZone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(orgZone).toInstant();
        DraftAssignment assignment = createAssignment(shiftStart, shiftEnd);

        ValidationContext ctxSinRequisitos = createContext(Map.of(), Map.of(), Map.of());
        ScheduleValidationResult res1 = ScheduleValidationEngine.validate(ctxSinRequisitos, List.of(assignment));

        ValidationContext ctxConRequisito = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult res2 = ScheduleValidationEngine.validate(ctxConRequisito, List.of(assignment));

        assertThat(res1.validationFingerprint()).isNotEqualTo(res2.validationFingerprint());

        // Ahora agregar acreditación
        CertificationValidityCalculator.UtcInterval interval =
                CertificationValidityCalculator.toUtcInterval(weekStart.minusMonths(1), weekStart.plusMonths(1), orgZone);
        EmployeeCertificationSnapshot snap = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", interval.start(), interval.endExclusive(), true
        );

        ValidationContext ctxConAcreditacion = createContext(
                Map.of(positionId, Set.of(certId)),
                Map.of(employeeId, List.of(snap)),
                Map.of(certId, "CERT-BLS")
        );
        ScheduleValidationResult res3 = ScheduleValidationEngine.validate(ctxConAcreditacion, List.of(assignment));

        assertThat(res2.validationFingerprint()).isNotEqualTo(res3.validationFingerprint());
    }

    @Test
    @DisplayName("Alineación RN-031: turno iniciado e inmutable en basePublication con acreditación revocada no bloquea nueva revisión")
    void turnoIniciadoInmutableConRevocacion_noBloqueaNuevaRevision_yModificaTurnoFuturoValido() {
        Instant mondayStart = weekStart.atStartOfDay(orgZone).toInstant();
        Instant currentNow = mondayStart.plus(Duration.ofHours(10)); // Lunes 10:00 (el turno de 08:00 ya inició)

        UUID empIdA = employeeId;
        UUID empIdB = UUID.randomUUID();

        UUID assignIdA = UUID.randomUUID();
        UUID revIdA = UUID.randomUUID();
        Instant shiftAStart = mondayStart.plus(Duration.ofHours(8));
        Instant shiftAEnd = mondayStart.plus(Duration.ofHours(16));

        UUID assignIdB = UUID.randomUUID();
        UUID revIdB = UUID.randomUUID();
        Instant shiftBStart = mondayStart.plus(Duration.ofDays(2)).plus(Duration.ofHours(8)); // Miércoles 08:00 (futuro)
        Instant shiftBEnd = mondayStart.plus(Duration.ofDays(2)).plus(Duration.ofHours(16));

        // Publicación base con Turno A (lunes) y Turno B (miércoles)
        PublishedShiftRecord baseRecordA = new PublishedShiftRecord(
                assignIdA, revIdA, empIdA, positionId, shiftAStart, shiftAEnd,
                "Juan Pérez", "Operador Clínico", scheduleId, weekStart
        );
        PublishedShiftRecord baseRecordB = new PublishedShiftRecord(
                assignIdB, revIdB, empIdB, positionId, shiftBStart, shiftBEnd,
                "Beatriz Gómez", "Operador Clínico", scheduleId, weekStart
        );
        BasePublicationSnapshot basePub = new BasePublicationSnapshot(UUID.randomUUID(), List.of(baseRecordA, baseRecordB));

        // Emp A: revocada (sin snapshots activos)
        // Emp B: activa cubriendo miércoles
        CertificationValidityCalculator.UtcInterval intervalB =
                CertificationValidityCalculator.toUtcInterval(weekStart.minusMonths(1), weekStart.plusMonths(1), orgZone);
        EmployeeCertificationSnapshot snapB = new EmployeeCertificationSnapshot(
                certId, "CERT-BLS", intervalB.start(), intervalB.endExclusive(), true
        );

        Map<UUID, EmployeeSnapshot> employeeSnapshots = Map.of(
                empIdA, new EmployeeSnapshot(empIdA, "Juan Pérez", positionId, true),
                empIdB, new EmployeeSnapshot(empIdB, "Beatriz Gómez", positionId, true)
        );

        ValidationContext ctx = new ValidationContext(
                orgId, siteId, scheduleId, weekStart, orgZone, policy, basePub,
                employeeSnapshots,
                Map.of(positionId, new PositionSnapshot(positionId, "Operador Clínico", true)),
                List.of(), new FrontierShiftsSnapshot(List.of(), List.of()),
                currentNow, 0L, List.of(), Set.of(siteId), true,
                Map.of(positionId, Set.of(certId)),
                Map.of(empIdB, List.of(snapB)), // Emp A no tiene acreditaciones activas
                Map.of(certId, "CERT-BLS")
        );

        // Borrador de revisión: conserva Turno A estrictamente idéntico (inmutable)
        // y modifica Turno B en el futuro (pasa a 10:00 - 18:00)
        DraftAssignment draftShiftA = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, UUID.randomUUID(),
                assignIdA, revIdA, empIdA, positionId,
                ShiftInterval.of(shiftAStart, shiftAEnd), Instant.now(), Instant.now()
        );

        Instant shiftBModifiedStart = mondayStart.plus(Duration.ofDays(2)).plus(Duration.ofHours(10));
        Instant shiftBModifiedEnd = mondayStart.plus(Duration.ofDays(2)).plus(Duration.ofHours(18));
        DraftAssignment draftShiftBModified = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, UUID.randomUUID(),
                assignIdB, revIdB, empIdB, positionId,
                ShiftInterval.of(shiftBModifiedStart, shiftBModifiedEnd), Instant.now(), Instant.now()
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(draftShiftA, draftShiftBModified));

        // Turno A ya inició y es inmutable: no bloquea la nueva revisión
        // Turno B futuro tiene acreditación válida: pasa
        assertThat(result.canPublish()).isTrue();
        assertThat(result.blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("Alineación RN-031: turno futuro sin acreditación en la misma revisión sigue estrictamente bloqueado")
    void turnoFuturoSinAcreditacion_enMismaRevision_sigueBloqueado() {
        Instant mondayStart = weekStart.atStartOfDay(orgZone).toInstant();
        Instant currentNow = mondayStart.plus(Duration.ofHours(10)); // Lunes 10:00

        UUID empIdA = employeeId;
        UUID empIdB = UUID.randomUUID();

        UUID assignIdA = UUID.randomUUID();
        UUID revIdA = UUID.randomUUID();
        Instant shiftAStart = mondayStart.plus(Duration.ofHours(8));
        Instant shiftAEnd = mondayStart.plus(Duration.ofHours(16));

        PublishedShiftRecord baseRecordA = new PublishedShiftRecord(
                assignIdA, revIdA, empIdA, positionId, shiftAStart, shiftAEnd,
                "Juan Pérez", "Operador Clínico", scheduleId, weekStart
        );
        BasePublicationSnapshot basePub = new BasePublicationSnapshot(UUID.randomUUID(), List.of(baseRecordA));

        Map<UUID, EmployeeSnapshot> employeeSnapshots = Map.of(
                empIdA, new EmployeeSnapshot(empIdA, "Juan Pérez", positionId, true),
                empIdB, new EmployeeSnapshot(empIdB, "Beatriz Gómez", positionId, true)
        );

        ValidationContext ctx = new ValidationContext(
                orgId, siteId, scheduleId, weekStart, orgZone, policy, basePub,
                employeeSnapshots,
                Map.of(positionId, new PositionSnapshot(positionId, "Operador Clínico", true)),
                List.of(), new FrontierShiftsSnapshot(List.of(), List.of()),
                currentNow, 0L, List.of(), Set.of(siteId), true,
                Map.of(positionId, Set.of(certId)),
                Map.of(), // Ninguno tiene acreditaciones activas
                Map.of(certId, "CERT-BLS")
        );

        // Turno A (iniciado e idéntico)
        DraftAssignment draftShiftA = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, UUID.randomUUID(),
                assignIdA, revIdA, empIdA, positionId,
                ShiftInterval.of(shiftAStart, shiftAEnd), Instant.now(), Instant.now()
        );

        // Turno C: turno nuevo en el futuro (Viernes 08:00 - 16:00) asignado a empIdB sin acreditación
        Instant shiftCFutureStart = mondayStart.plus(Duration.ofDays(4)).plus(Duration.ofHours(8));
        Instant shiftCFutureEnd = mondayStart.plus(Duration.ofDays(4)).plus(Duration.ofHours(16));
        DraftAssignment draftShiftCFuture = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, UUID.randomUUID(),
                null, null, empIdB, positionId,
                ShiftInterval.of(shiftCFutureStart, shiftCFutureEnd), Instant.now(), Instant.now()
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(draftShiftA, draftShiftCFuture));

        // Debe estar bloqueado por el turno futuro sin acreditación
        assertThat(result.canPublish()).isFalse();
        assertThat(result.blockingErrors()).hasSize(1);
        assertThat(result.blockingErrors().get(0).code()).isEqualTo(BlockingErrorCode.CERTIFICATION_MISSING);
        assertThat(result.blockingErrors().get(0).employeeId()).isEqualTo(empIdB);
    }

    @Test
    @DisplayName("Alineación RN-031: turno iniciado que fue modificado sí evalúa certificaciones y es bloqueado")
    void turnoIniciadoModificado_conAcreditacionRevocada_sigueBloqueado() {
        Instant mondayStart = weekStart.atStartOfDay(orgZone).toInstant();
        Instant currentNow = mondayStart.plus(Duration.ofHours(10)); // Lunes 10:00

        UUID assignIdA = UUID.randomUUID();
        UUID revIdA = UUID.randomUUID();
        Instant shiftAStart = mondayStart.plus(Duration.ofHours(8));
        Instant shiftAEnd = mondayStart.plus(Duration.ofHours(16));

        PublishedShiftRecord baseRecordA = new PublishedShiftRecord(
                assignIdA, revIdA, employeeId, positionId, shiftAStart, shiftAEnd,
                "Juan Pérez", "Operador Clínico", scheduleId, weekStart
        );
        BasePublicationSnapshot basePub = new BasePublicationSnapshot(UUID.randomUUID(), List.of(baseRecordA));

        ValidationContext ctx = new ValidationContext(
                orgId, siteId, scheduleId, weekStart, orgZone, policy, basePub,
                Map.of(employeeId, new EmployeeSnapshot(employeeId, "Juan Pérez", positionId, true)),
                Map.of(positionId, new PositionSnapshot(positionId, "Operador Clínico", true)),
                List.of(), new FrontierShiftsSnapshot(List.of(), List.of()),
                currentNow, 0L, List.of(), Set.of(siteId), true,
                Map.of(positionId, Set.of(certId)),
                Map.of(), // Sin acreditación
                Map.of(certId, "CERT-BLS")
        );

        // Turno A modificado (cambió hora de inicio de 08:00 a 07:00)
        DraftAssignment modifiedPastShift = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, UUID.randomUUID(),
                assignIdA, revIdA, employeeId, positionId,
                ShiftInterval.of(shiftAStart.minus(Duration.ofHours(1)), shiftAEnd), Instant.now(), Instant.now()
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(modifiedPastShift));

        // Debe estar bloqueado tanto por RN-031 como por certificación al no ser idéntico inmutable
        assertThat(result.canPublish()).isFalse();
        assertThat(result.blockingErrors()).anyMatch(e -> e.code() == BlockingErrorCode.PAST_SHIFT_MODIFICATION);
        assertThat(result.blockingErrors()).anyMatch(e -> e.code() == BlockingErrorCode.CERTIFICATION_MISSING);
    }
}
