package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar un registro concreto de jornada de asistencia por su ID,
 * incluyendo sus pausas intrajornada y versiones de control de concurrencia optimista.
 *
 * <p>Permisos:
 * <ul>
 *   <li>ADMINISTRADOR y SUPERVISOR pueden consultar cualquier jornada de su organización.</li>
 *   <li>COLABORADOR solo puede consultar sus propias jornadas.</li>
 * </ul>
 */
@Service
public class GetAttendanceRecordByIdUseCase {

    private final AttendanceRecordRepository recordRepository;
    private final AttendanceRecordBreakRepository breakRepository;

    public GetAttendanceRecordByIdUseCase(
            AttendanceRecordRepository recordRepository,
            AttendanceRecordBreakRepository breakRepository
    ) {
        this.recordRepository = Objects.requireNonNull(recordRepository, "recordRepository no puede ser nulo");
        this.breakRepository = Objects.requireNonNull(breakRepository, "breakRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public AttendanceRecord execute(
            UUID organizationId,
            UUID attendanceRecordId,
            UUID callerEmployeeId,
            boolean isSupervisorOrAdmin
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");

        AttendanceRecord record = recordRepository.findById(organizationId, attendanceRecordId)
                .orElseThrow(() -> new AttendanceRecordNotFoundException("Registro de asistencia no encontrado con ID: " + attendanceRecordId));

        if (!isSupervisorOrAdmin) {
            if (callerEmployeeId == null || !record.employeeId().equals(callerEmployeeId)) {
                throw new AttendanceRecordNotOwnedException(
                        "No tienes permiso para consultar un registro de jornada que no te pertenece."
                );
            }
        }

        List<AttendanceRecordBreak> breaks = breakRepository.findByRecordId(organizationId, attendanceRecordId);

        return new AttendanceRecord(
                record.id(),
                record.organizationId(),
                record.employeeId(),
                record.clockInAt(),
                record.clockOutAt(),
                record.status(),
                record.createdAt(),
                record.updatedAt(),
                record.originalClockInAt(),
                record.originalClockOutAt(),
                record.isCorrected(),
                record.lockVersion(),
                breaks
        );
    }
}
