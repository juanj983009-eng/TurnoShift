package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: GetAttendanceHoursReportUseCase - Reglas operativas y cálculo de intersección temporal")
class GetAttendanceHoursReportUseCaseTest {

    @Mock
    private AttendanceRecordRepository recordRepository;

    @Mock
    private AttendanceRecordBreakRepository breakRepository;

    @Mock
    private EmployeeRepository employeeRepository;

    private GetAttendanceHoursReportUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final ZoneId zoneLima = ZoneId.of("America/Lima"); // UTC-5

    @BeforeEach
    void setUp() {
        useCase = new GetAttendanceHoursReportUseCase(recordRepository, breakRepository, employeeRepository);
    }

    @Test
    @DisplayName("Inversión de fechas: lanza IllegalArgumentException si startDate > endDate")
    void execute_invertedDates_throwsIllegalArgumentException() {
        LocalDate start = LocalDate.of(2026, 11, 8);
        LocalDate end = LocalDate.of(2026, 11, 2);

        assertThatThrownBy(() -> useCase.execute(orgId, start, end, null, zoneLima))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no puede ser posterior");
    }

    @Test
    @DisplayName("Jornada cerrada que cruza el inicio del rango: computa únicamente la intersección efectiva")
    void execute_shiftCrossingStartBoundary_countsOnlyIntersection() {
        // Rango: Lunes 2026-11-02 a Domingo 2026-11-08 (Lima UTC-5)
        // rangeStart: 2026-11-02 00:00:00 -05:00 = 2026-11-02T05:00:00Z
        // rangeEnd:   2026-11-09 00:00:00 -05:00 = 2026-11-09T05:00:00Z
        LocalDate startDate = LocalDate.of(2026, 11, 2);
        LocalDate endDate = LocalDate.of(2026, 11, 8);
        Instant rangeStartUtc = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-09T05:00:00Z");

        // Jornada: Domingo 2026-11-01 22:00 (-05:00) a Lunes 2026-11-02 06:00 (-05:00)
        // En UTC: 2026-11-02T03:00:00Z a 2026-11-02T11:00:00Z (Total 8h)
        // Intersección con rango [05:00Z, 05:00Z]: 05:00Z a 11:00Z = 6 horas (21,600 segundos)
        Instant clockIn = Instant.parse("2026-11-02T03:00:00Z");
        Instant clockOut = Instant.parse("2026-11-02T11:00:00Z");

        AttendanceRecordWithEmployee record = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                clockOut,
                AttendanceRecordStatus.CERRADA,
                Instant.now(),
                Instant.now(),
                null,
                null,
                false,
                1L
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(record));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        assertThat(report.startDate()).isEqualTo(startDate);
        assertThat(report.endDate()).isEqualTo(endDate);
        assertThat(report.timeZone()).isEqualTo("America/Lima");
        assertThat(report.summary().totalEmployees()).isEqualTo(1);
        assertThat(report.summary().totalClosedRecords()).isEqualTo(1);
        assertThat(report.summary().totalOpenRecords()).isEqualTo(0);
        assertThat(report.summary().totalDurationSeconds()).isEqualTo(21600L); // 6 hours
        assertThat(report.summary().totalDurationFormatted()).isEqualTo("6h");

        assertThat(report.items()).hasSize(1);
        var empSummary = report.items().get(0);
        assertThat(empSummary.employeeDisplayName()).isEqualTo("Carlos Mendoza");
        assertThat(empSummary.totalDurationSeconds()).isEqualTo(21600L);
        assertThat(empSummary.records()).hasSize(1);
        var detail = empSummary.records().get(0);
        assertThat(detail.effectiveDurationSeconds()).isEqualTo(21600L);
        assertThat(detail.effectiveDurationFormatted()).isEqualTo("6h");
        assertThat(detail.crossesBoundary()).isTrue();
    }

    @Test
    @DisplayName("Jornada cerrada que cruza el final del rango: computa únicamente la intersección efectiva")
    void execute_shiftCrossingEndBoundary_countsOnlyIntersection() {
        LocalDate startDate = LocalDate.of(2026, 11, 2);
        LocalDate endDate = LocalDate.of(2026, 11, 8);
        Instant rangeStartUtc = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-09T05:00:00Z");

        // Jornada: Domingo 2026-11-08 22:00 (-05:00) a Lunes 2026-11-09 06:00 (-05:00)
        // En UTC: 2026-11-09T03:00:00Z a 2026-11-09T11:00:00Z (Total 8h)
        // Intersección con rango terminando a las 05:00Z: 03:00Z a 05:00Z = 2 horas (7,200 segundos)
        Instant clockIn = Instant.parse("2026-11-09T03:00:00Z");
        Instant clockOut = Instant.parse("2026-11-09T11:00:00Z");

        AttendanceRecordWithEmployee record = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                clockOut,
                AttendanceRecordStatus.CERRADA,
                Instant.now(),
                Instant.now(),
                null,
                null,
                false,
                1L
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(record));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        assertThat(report.summary().totalDurationSeconds()).isEqualTo(7200L); // 2 hours
        assertThat(report.summary().totalDurationFormatted()).isEqualTo("2h");

        var detail = report.items().get(0).records().get(0);
        assertThat(detail.effectiveDurationSeconds()).isEqualTo(7200L);
        assertThat(detail.effectiveDurationFormatted()).isEqualTo("2h");
        assertThat(detail.crossesBoundary()).isTrue();
    }

    @Test
    @DisplayName("Jornadas abiertas: se listan por separado y NO acumulan tiempo registrado")
    void execute_openShifts_countedSeparatelyAndNotAddedToDuration() {
        LocalDate startDate = LocalDate.of(2026, 11, 2);
        LocalDate endDate = LocalDate.of(2026, 11, 8);
        Instant rangeStartUtc = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-09T05:00:00Z");

        // Jornada abierta
        Instant clockIn = Instant.parse("2026-11-04T13:00:00Z");

        AttendanceRecordWithEmployee openRecord = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                null,
                AttendanceRecordStatus.ABIERTA,
                Instant.now(),
                Instant.now(),
                null,
                null,
                false,
                1L
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(openRecord));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        assertThat(report.summary().totalClosedRecords()).isEqualTo(0);
        assertThat(report.summary().totalOpenRecords()).isEqualTo(1);
        assertThat(report.summary().totalDurationSeconds()).isEqualTo(0L);
        assertThat(report.summary().totalDurationFormatted()).isEqualTo("0m");

        var empSummary = report.items().get(0);
        assertThat(empSummary.openRecordsCount()).isEqualTo(1);
        assertThat(empSummary.closedRecordsCount()).isEqualTo(0);
        assertThat(empSummary.totalDurationSeconds()).isEqualTo(0L);

        var detail = empSummary.records().get(0);
        assertThat(detail.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(detail.effectiveDurationSeconds()).isNull();
        assertThat(detail.effectiveDurationFormatted()).isEqualTo("-");
    }

    @Test
    @DisplayName("Jornada corregida: contabiliza en totalCorrectedRecords y aplica duración efectiva")
    void execute_correctedShift_countedAndUsesEffectiveInstants() {
        LocalDate startDate = LocalDate.of(2026, 11, 2);
        LocalDate endDate = LocalDate.of(2026, 11, 8);
        Instant rangeStartUtc = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-09T05:00:00Z");

        Instant clockIn = Instant.parse("2026-11-03T14:00:00Z");
        Instant clockOut = Instant.parse("2026-11-03T22:30:00Z"); // 8h 30m = 30,600s

        AttendanceRecordWithEmployee correctedRecord = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                clockOut,
                AttendanceRecordStatus.CERRADA,
                Instant.now(),
                Instant.now(),
                Instant.parse("2026-11-03T15:00:00Z"), // original entrada anterior
                null,
                true, // isCorrected
                2L
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(correctedRecord));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        assertThat(report.summary().totalClosedRecords()).isEqualTo(1);
        assertThat(report.summary().totalCorrectedRecords()).isEqualTo(1);
        assertThat(report.summary().totalDurationSeconds()).isEqualTo(30600L);
        assertThat(report.summary().totalDurationFormatted()).isEqualTo("8h 30m");

        var empSummary = report.items().get(0);
        assertThat(empSummary.correctedRecordsCount()).isEqualTo(1);
        assertThat(empSummary.records().get(0).isCorrected()).isTrue();
    }

    @Test
    @DisplayName("Cambio de horario de verano (DST): cálculo exacto de límites institucionales sin asumir 24 horas fijas")
    void execute_dstTransitionSpringForward_computesAccurateUtcLimits() {
        // En America/New_York el 2026-03-08 hay transición de horario de verano (Spring Forward: 23 horas)
        ZoneId zoneNy = ZoneId.of("America/New_York");
        LocalDate dstDate = LocalDate.of(2026, 3, 8);

        Instant expectedStartUtc = dstDate.atStartOfDay(zoneNy).toInstant();
        Instant expectedEndUtc = dstDate.plusDays(1).atStartOfDay(zoneNy).toInstant();

        // 2026-03-08 00:00 EST (-05:00) = 05:00Z
        // 2026-03-09 00:00 EDT (-04:00) = 04:00Z (23 horas de diferencia total)
        assertThat(expectedStartUtc).isEqualTo(Instant.parse("2026-03-08T05:00:00Z"));
        assertThat(expectedEndUtc).isEqualTo(Instant.parse("2026-03-09T04:00:00Z"));

        when(recordRepository.findByOrganization(eq(orgId), eq(null), eq(expectedStartUtc), eq(expectedEndUtc), eq(null)))
                .thenReturn(List.of());

        AttendanceHoursReport report = useCase.execute(orgId, dstDate, dstDate, null, zoneNy);

        assertThat(report.rangeStart()).isEqualTo(expectedStartUtc);
        assertThat(report.rangeEnd()).isEqualTo(expectedEndUtc);
        assertThat(report.summary().totalDurationSeconds()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Desglose de pausas: tiempo bruto, pausas computables, pausas no computables y neto = bruto - no computables")
    void execute_withBreaksBreakdown_computesGrossComputableNonComputableAndNet() {
        LocalDate startDate = LocalDate.of(2026, 11, 2);
        LocalDate endDate = LocalDate.of(2026, 11, 2);
        Instant rangeStartUtc = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-03T05:00:00Z");

        // Jornada de 8 horas: 13:00Z a 21:00Z (28,800s)
        UUID recordId = UUID.randomUUID();
        Instant clockIn = Instant.parse("2026-11-02T13:00:00Z");
        Instant clockOut = Instant.parse("2026-11-02T21:00:00Z");

        AttendanceRecordWithEmployee record = new AttendanceRecordWithEmployee(
                recordId,
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                clockOut,
                AttendanceRecordStatus.CERRADA,
                Instant.now(),
                Instant.now(),
                null,
                null,
                false,
                1L
        );

        // Pausa 1: Computable 15 min (15:00Z a 15:15Z = 900s)
        AttendanceRecordBreak b1 = new AttendanceRecordBreak(
                UUID.randomUUID(), orgId, recordId, empId, "DESCANSO",
                Instant.parse("2026-11-02T15:00:00Z"),
                Instant.parse("2026-11-02T15:15:00Z"),
                true, false, null, null, null, null, null, false, 0L, Instant.now(), Instant.now()
        );

        // Pausa 2: No computable 60 min (17:00Z a 18:00Z = 3600s)
        AttendanceRecordBreak b2 = new AttendanceRecordBreak(
                UUID.randomUUID(), orgId, recordId, empId, "ALMUERZO",
                Instant.parse("2026-11-02T17:00:00Z"),
                Instant.parse("2026-11-02T18:00:00Z"),
                false, false, null, null, null, null, null, false, 0L, Instant.now(), Instant.now()
        );

        // Pausa 3: Anulada 30 min (debe ser ignorada en el cálculo)
        AttendanceRecordBreak b3 = new AttendanceRecordBreak(
                UUID.randomUUID(), orgId, recordId, empId, "ERROR",
                Instant.parse("2026-11-02T19:00:00Z"),
                Instant.parse("2026-11-02T19:30:00Z"),
                false, true, Instant.now(), UUID.randomUUID(), "Registrada por error", null, null, true, 1L, Instant.now(), Instant.now()
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(record));
        when(breakRepository.findByRecordIds(orgId, List.of(recordId)))
                .thenReturn(List.of(b1, b2, b3));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        var empSummary = report.items().get(0);
        var detail = empSummary.records().get(0);

        // Bruto = 8h (28,800s)
        assertThat(detail.grossDurationSeconds()).isEqualTo(28800L);
        assertThat(detail.grossDurationFormatted()).isEqualTo("8h");

        // Pausas computables = 15m (900s)
        assertThat(detail.computableBreakSeconds()).isEqualTo(900L);
        assertThat(detail.computableBreakFormatted()).isEqualTo("15m");

        // Pausas no computables = 60m (3,600s)
        assertThat(detail.nonComputableBreakSeconds()).isEqualTo(3600L);
        assertThat(detail.nonComputableBreakFormatted()).isEqualTo("1h");

        // Neto = Bruto - No computables = 28,800 - 3,600 = 25,200s (7h)
        assertThat(detail.effectiveDurationSeconds()).isEqualTo(25200L);
        assertThat(detail.effectiveDurationFormatted()).isEqualTo("7h");

        // Resumen del colaborador
        assertThat(empSummary.grossDurationSeconds()).isEqualTo(28800L);
        assertThat(empSummary.computableBreakSeconds()).isEqualTo(900L);
        assertThat(empSummary.nonComputableBreakSeconds()).isEqualTo(3600L);
        assertThat(empSummary.totalDurationSeconds()).isEqualTo(25200L);

        // Resumen global
        assertThat(report.summary().totalGrossDurationSeconds()).isEqualTo(28800L);
        assertThat(report.summary().totalComputableBreakSeconds()).isEqualTo(900L);
        assertThat(report.summary().totalNonComputableBreakSeconds()).isEqualTo(3600L);
        assertThat(report.summary().totalDurationSeconds()).isEqualTo(25200L);
    }

    @Test
    @DisplayName("Recorte temporal: Recorta la pausa en los límites UTC del rango consultado")
    void execute_rangeClipsBreak_computesAccurateClippedBreakSecondsAndNet() {
        LocalDate startDate = LocalDate.of(2026, 11, 3);
        LocalDate endDate = LocalDate.of(2026, 11, 3);
        Instant rangeStartUtc = Instant.parse("2026-11-03T05:00:00Z");
        Instant rangeEndUtc = Instant.parse("2026-11-04T05:00:00Z");

        UUID recordId = UUID.randomUUID();
        // Jornada de 03:00Z a 11:00Z (8h total; 2h caen antes de rangeStartUtc)
        Instant clockIn = Instant.parse("2026-11-03T03:00:00Z");
        Instant clockOut = Instant.parse("2026-11-03T11:00:00Z");

        AttendanceRecordWithEmployee record = new AttendanceRecordWithEmployee(
                recordId,
                orgId,
                empId,
                "EMP-001",
                "Carlos Mendoza",
                clockIn,
                clockOut,
                AttendanceRecordStatus.CERRADA,
                Instant.now(),
                Instant.now(),
                null,
                null,
                false,
                1L
        );

        // Pausa no computable de 04:30Z a 05:30Z (60 min total; 30 min caen fuera y 30 min dentro del rango)
        AttendanceRecordBreak clippedBreak = new AttendanceRecordBreak(
                UUID.randomUUID(), orgId, recordId, empId, "ALMUERZO",
                Instant.parse("2026-11-03T04:30:00Z"),
                Instant.parse("2026-11-03T05:30:00Z"),
                false, false, null, null, null, null, null, false, 0L, Instant.now(), Instant.now()
        );

        when(recordRepository.findByOrganization(orgId, null, rangeStartUtc, rangeEndUtc, null))
                .thenReturn(List.of(record));
        when(breakRepository.findByRecordIds(orgId, List.of(recordId)))
                .thenReturn(List.of(clippedBreak));

        AttendanceHoursReport report = useCase.execute(orgId, startDate, endDate, null, zoneLima);

        var detail = report.items().get(0).records().get(0);

        // Bruto recortado [05:00Z, 11:00Z] = 6h (21,600s)
        assertThat(detail.grossDurationSeconds()).isEqualTo(21600L);
        assertThat(detail.crossesBoundary()).isTrue();

        // Pausa no computable recortada [05:00Z, 05:30Z] = 30m (1,800s)
        assertThat(detail.nonComputableBreakSeconds()).isEqualTo(1800L);
        assertThat(detail.nonComputableBreakFormatted()).isEqualTo("30m");

        // Neto recortado = 21,600 - 1,800 = 19,800s (5h 30m)
        assertThat(detail.effectiveDurationSeconds()).isEqualTo(19800L);
        assertThat(detail.effectiveDurationFormatted()).isEqualTo("5h 30m");
    }
}

