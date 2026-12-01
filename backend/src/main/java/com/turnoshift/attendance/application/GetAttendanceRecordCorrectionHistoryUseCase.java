package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordCorrectionLogRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar el historial inmutable de correcciones aplicadas a una jornada.
 *
 * <p>Permisos:
 * <ul>
 *   <li>ADMINISTRADOR y SUPERVISOR pueden consultar cualquier jornada de su organización.</li>
 *   <li>COLABORADOR solo puede consultar el historial de sus propias jornadas.</li>
 * </ul>
 */
@Service
public class GetAttendanceRecordCorrectionHistoryUseCase {

    private final AttendanceRecordRepository recordRepository;
    private final AttendanceRecordCorrectionLogRepository logRepository;

    public GetAttendanceRecordCorrectionHistoryUseCase(
            AttendanceRecordRepository recordRepository,
            AttendanceRecordCorrectionLogRepository logRepository
    ) {
        this.recordRepository = Objects.requireNonNull(recordRepository, "recordRepository no puede ser nulo");
        this.logRepository = Objects.requireNonNull(logRepository, "logRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<AttendanceRecordCorrectionLog> execute(
            UUID organizationId,
            UUID attendanceRecordId,
            UUID callerEmployeeId,
            boolean isSupervisorOrAdmin
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");

        AttendanceRecord record = recordRepository.findById(organizationId, attendanceRecordId)
                .orElseThrow(() -> new AttendanceRecordNotFoundException("Registro de asistencia no encontrado."));

        if (!isSupervisorOrAdmin) {
            if (callerEmployeeId == null || !record.employeeId().equals(callerEmployeeId)) {
                throw new AttendanceRecordNotOwnedException(
                        "No tienes permiso para consultar el historial de correcciones de una jornada que no te pertenece."
                );
            }
        }

        return logRepository.findByRecordId(organizationId, attendanceRecordId);
    }
}
