package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary;
import com.turnoshift.attendance.domain.AttendanceHoursGlobalSummary;
import com.turnoshift.attendance.domain.AttendanceHoursRecordDetail;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Generar reporte operativo de horas de asistencia por colaborador.
 *
 * <p>Reglas y criterios:
 * <ul>
 *   <li>Define el rango según días locales de la organización [inicio del primer día, inicio exclusivo del siguiente al último),
 *       proyectados a instantes UTC exactos sin suponer que todos los días duran 24 horas.</li>
 *   <li>Para jornadas cerradas que crucen límites del rango, contabiliza únicamente la intersección temporal efectiva.</li>
 *   <li>Las jornadas abiertas se muestran por separado y no se computan en el tiempo registrado.</li>
 *   <li>Calcula según valores efectivos de asistencia (incluyendo correcciones formalmente aplicadas, sin sumar historial).</li>
 *   <li>Identifica el resultado como tiempo registrado según entrada y salida; no constituye liquidación ni cálculo de nómina.</li>
 * </ul>
 */
@Service
public class GetAttendanceHoursReportUseCase {

    private final AttendanceRecordRepository recordRepository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final EmployeeRepository employeeRepository;

    public GetAttendanceHoursReportUseCase(AttendanceRecordRepository recordRepository) {
        this(recordRepository, null, null);
    }

    public GetAttendanceHoursReportUseCase(
            AttendanceRecordRepository recordRepository,
            EmployeeRepository employeeRepository
    ) {
        this(recordRepository, null, employeeRepository);
    }

    @Autowired
    public GetAttendanceHoursReportUseCase(
            AttendanceRecordRepository recordRepository,
            AttendanceRecordBreakRepository breakRepository,
            EmployeeRepository employeeRepository
    ) {
        this.recordRepository = Objects.requireNonNull(recordRepository, "recordRepository no puede ser nulo");
        this.breakRepository = breakRepository;
        this.employeeRepository = employeeRepository;
    }

    @Transactional(readOnly = true)
    public AttendanceHoursReport execute(
            UUID organizationId,
            LocalDate startDate,
            LocalDate endDate,
            UUID employeeIdFilter,
            ZoneId zoneId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(startDate, "startDate no puede ser nulo");
        Objects.requireNonNull(endDate, "endDate no puede ser nulo");
        Objects.requireNonNull(zoneId, "zoneId no puede ser nulo");

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException(
                    "La fecha inicial (" + startDate + ") no puede ser posterior a la fecha final (" + endDate + ")."
            );
        }

        // 1. Límites exactos del rango en UTC respetando la zona horaria institucional
        Instant rangeStart = startDate.atStartOfDay(zoneId).toInstant();
        Instant rangeEnd = endDate.plusDays(1).atStartOfDay(zoneId).toInstant();

        // 2. Consulta de jornadas que intersectan el rango temporal [rangeStart, rangeEnd)
        List<AttendanceRecordWithEmployee> records = recordRepository.findByOrganization(
                organizationId,
                employeeIdFilter,
                rangeStart,
                rangeEnd,
                null
        );

        // Consulta de pausas intrajornada para las jornadas recuperadas
        List<UUID> recordIds = records.stream().map(AttendanceRecordWithEmployee::id).toList();
        Map<UUID, List<AttendanceRecordBreak>> breaksByRecordId = new LinkedHashMap<>();
        if (breakRepository != null && !recordIds.isEmpty()) {
            List<AttendanceRecordBreak> allBreaks = breakRepository.findByRecordIds(organizationId, recordIds);
            for (AttendanceRecordBreak b : allBreaks) {
                breaksByRecordId.computeIfAbsent(b.attendanceRecordId(), k -> new ArrayList<>()).add(b);
            }
        }

        // 3. Agrupación por colaborador
        Map<UUID, List<AttendanceRecordWithEmployee>> grouped = new LinkedHashMap<>();
        Map<UUID, String> employeeCodes = new LinkedHashMap<>();
        Map<UUID, String> employeeNames = new LinkedHashMap<>();

        for (AttendanceRecordWithEmployee r : records) {
            grouped.computeIfAbsent(r.employeeId(), k -> new ArrayList<>()).add(r);
            employeeCodes.putIfAbsent(r.employeeId(), r.employeeCode());
            employeeNames.putIfAbsent(r.employeeId(), r.employeeDisplayName());
        }

        // Si se filtró por un colaborador específico y no tiene jornadas en el rango, incluirlo con ceros si existe
        if (employeeIdFilter != null && grouped.isEmpty() && employeeRepository != null) {
            Optional<Employee> empOpt = employeeRepository.findById(organizationId, employeeIdFilter);
            if (empOpt.isPresent()) {
                Employee emp = empOpt.get();
                grouped.put(emp.id(), Collections.emptyList());
                employeeCodes.put(emp.id(), emp.code());
                employeeNames.put(emp.id(), emp.displayName());
            }
        }

        // 4. Consolidación de resúmenes por colaborador
        List<AttendanceHoursEmployeeSummary> employeeSummaries = new ArrayList<>();
        int globalClosed = 0;
        int globalOpen = 0;
        int globalCorrected = 0;
        long globalNetSeconds = 0;
        long globalGrossSeconds = 0;
        long globalComputableBreakSeconds = 0;
        long globalNonComputableBreakSeconds = 0;

        for (Map.Entry<UUID, List<AttendanceRecordWithEmployee>> entry : grouped.entrySet()) {
            UUID empId = entry.getKey();
            List<AttendanceRecordWithEmployee> empRecords = entry.getValue();
            String code = employeeCodes.getOrDefault(empId, "N/A");
            String name = employeeNames.getOrDefault(empId, "Colaborador");

            int closedCount = 0;
            int openCount = 0;
            int correctedCount = 0;
            long empNetSeconds = 0;
            long empGrossSeconds = 0;
            long empComputableBreakSeconds = 0;
            long empNonComputableBreakSeconds = 0;
            List<AttendanceHoursRecordDetail> detailList = new ArrayList<>();

            for (AttendanceRecordWithEmployee r : empRecords) {
                boolean isCorrected = r.isCorrected();
                if (isCorrected) {
                    correctedCount++;
                }

                boolean crossesBoundary = r.clockInAt().isBefore(rangeStart)
                        || (r.clockOutAt() != null && r.clockOutAt().isAfter(rangeEnd));

                List<AttendanceRecordBreak> recordBreaks = breaksByRecordId.getOrDefault(r.id(), Collections.emptyList());

                if (r.status() == AttendanceRecordStatus.ABIERTA || r.clockOutAt() == null) {
                    openCount++;
                    detailList.add(new AttendanceHoursRecordDetail(
                            r.id(),
                            r.clockInAt(),
                            null,
                            AttendanceRecordStatus.ABIERTA,
                            isCorrected,
                            null,
                            "-",
                            crossesBoundary,
                            null,
                            "-",
                            null,
                            "-",
                            null,
                            "-"
                    ));
                } else {
                    closedCount++;
                    Instant effStart = r.clockInAt().isBefore(rangeStart) ? rangeStart : r.clockInAt();
                    Instant effEnd = r.clockOutAt().isAfter(rangeEnd) ? rangeEnd : r.clockOutAt();
                    long grossSeconds = effEnd.isAfter(effStart) ? Duration.between(effStart, effEnd).getSeconds() : 0L;

                    long computableBreakSeconds = 0L;
                    long nonComputableBreakSeconds = 0L;

                    for (AttendanceRecordBreak b : recordBreaks) {
                        if (b.isCancelled()) {
                            continue;
                        }
                        Instant bIn = b.breakInAt();
                        Instant bOut = b.breakOutAt();
                        if (bOut == null) {
                            continue;
                        }
                        Instant effBreakIn = bIn.isBefore(effStart) ? effStart : bIn;
                        Instant effBreakOut = bOut.isAfter(effEnd) ? effEnd : bOut;

                        if (effBreakOut.isAfter(effBreakIn)) {
                            long breakDuration = Duration.between(effBreakIn, effBreakOut).getSeconds();
                            if (b.isComputable()) {
                                computableBreakSeconds += breakDuration;
                            } else {
                                nonComputableBreakSeconds += breakDuration;
                            }
                        }
                    }

                    // Neto = bruto menos pausas reales no computables (computables ya pertenecen al bruto)
                    long netSeconds = Math.max(0L, grossSeconds - nonComputableBreakSeconds);

                    empGrossSeconds += grossSeconds;
                    empComputableBreakSeconds += computableBreakSeconds;
                    empNonComputableBreakSeconds += nonComputableBreakSeconds;
                    empNetSeconds += netSeconds;

                    detailList.add(new AttendanceHoursRecordDetail(
                            r.id(),
                            r.clockInAt(),
                            r.clockOutAt(),
                            AttendanceRecordStatus.CERRADA,
                            isCorrected,
                            netSeconds,
                            formatDuration(netSeconds),
                            crossesBoundary,
                            grossSeconds,
                            formatDuration(grossSeconds),
                            computableBreakSeconds,
                            formatDuration(computableBreakSeconds),
                            nonComputableBreakSeconds,
                            formatDuration(nonComputableBreakSeconds)
                    ));
                }
            }

            employeeSummaries.add(new AttendanceHoursEmployeeSummary(
                    empId,
                    code,
                    name,
                    closedCount,
                    openCount,
                    correctedCount,
                    empNetSeconds,
                    formatDuration(empNetSeconds),
                    detailList,
                    empGrossSeconds,
                    formatDuration(empGrossSeconds),
                    empComputableBreakSeconds,
                    formatDuration(empComputableBreakSeconds),
                    empNonComputableBreakSeconds,
                    formatDuration(empNonComputableBreakSeconds)
            ));

            globalClosed += closedCount;
            globalOpen += openCount;
            globalCorrected += correctedCount;
            globalNetSeconds += empNetSeconds;
            globalGrossSeconds += empGrossSeconds;
            globalComputableBreakSeconds += empComputableBreakSeconds;
            globalNonComputableBreakSeconds += empNonComputableBreakSeconds;
        }

        AttendanceHoursGlobalSummary globalSummary = new AttendanceHoursGlobalSummary(
                employeeSummaries.size(),
                globalClosed,
                globalOpen,
                globalCorrected,
                globalNetSeconds,
                formatDuration(globalNetSeconds),
                globalGrossSeconds,
                formatDuration(globalGrossSeconds),
                globalComputableBreakSeconds,
                formatDuration(globalComputableBreakSeconds),
                globalNonComputableBreakSeconds,
                formatDuration(globalNonComputableBreakSeconds)
        );

        return new AttendanceHoursReport(
                startDate,
                endDate,
                rangeStart,
                rangeEnd,
                zoneId.getId(),
                employeeSummaries,
                globalSummary
        );
    }

    /**
     * Calcula los segundos de intersección efectiva entre la jornada laboral y el rango temporal [rangeStart, rangeEnd).
     */
    public static long calculateIntersectionSeconds(Instant clockInAt, Instant clockOutAt, Instant rangeStart, Instant rangeEnd) {
        if (clockOutAt == null) {
            return 0L;
        }
        Instant effStart = clockInAt.isBefore(rangeStart) ? rangeStart : clockInAt;
        Instant effEnd = clockOutAt.isAfter(rangeEnd) ? rangeEnd : clockOutAt;
        if (effEnd.isBefore(effStart)) {
            return 0L;
        }
        return Duration.between(effStart, effEnd).getSeconds();
    }

    /**
     * Formatea una duración en segundos en un texto legible "Xh Ym", "Xh" o "Ym".
     */
    public static String formatDuration(long totalSeconds) {
        if (totalSeconds <= 0) {
            return "0m";
        }
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0 && minutes > 0) {
            return hours + "h " + minutes + "m";
        } else if (hours > 0) {
            return hours + "h";
        } else {
            return minutes + "m";
        }
    }
}
