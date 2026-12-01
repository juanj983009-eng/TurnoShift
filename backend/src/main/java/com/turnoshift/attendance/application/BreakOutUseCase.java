package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.NoOpenBreakException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Registrar fin de pausa intrajornada (Break-Out).
 *
 * <p>Finaliza una pausa activa vinculada a una jornada abierta propia del colaborador.
 * Exige identificar de forma unívoca la jornada y la pausa concretas junto con su versión
 * de control de concurrencia, garantizando que solicitudes tardías no afecten otras pausas.
 * Desactivar el tipo de pausa con posterioridad al inicio no impide finalizarla.
 */
@Service
public class BreakOutUseCase {

    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final Clock clock;

    public BreakOutUseCase(
            AttendanceRecordRepository attendanceRecordRepository,
            AttendanceRecordBreakRepository breakRepository,
            Clock clock
    ) {
        this.attendanceRecordRepository = Objects.requireNonNull(attendanceRecordRepository, "attendanceRecordRepository no puede ser nulo");
        this.breakRepository = Objects.requireNonNull(breakRepository, "breakRepository no puede ser nulo");
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public AttendanceRecordBreak execute(
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            UUID attendanceBreakId,
            Long expectedBreakLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(attendanceBreakId, "attendanceBreakId no puede ser nulo");

        Optional<AttendanceRecord> recordOpt = attendanceRecordRepository.findByIdWithLock(organizationId, attendanceRecordId);
        if (recordOpt.isEmpty()) {
            throw new AttendanceRecordNotFoundException("No se encontró el registro de jornada con ID: " + attendanceRecordId);
        }

        AttendanceRecord targetRecord = recordOpt.get();
        if (!targetRecord.employeeId().equals(employeeId)) {
            throw new AttendanceRecordNotFoundException("No se encontró el registro de jornada con ID: " + attendanceRecordId);
        }

        if (targetRecord.status() != AttendanceRecordStatus.ABIERTA || targetRecord.clockOutAt() != null) {
            throw new NoOpenAttendanceRecordException("La jornada con ID " + attendanceRecordId + " ya fue cerrada previamente o no se encuentra abierta.");
        }

        Optional<AttendanceRecordBreak> breakOpt = breakRepository.findByIdWithLock(organizationId, attendanceBreakId);
        if (breakOpt.isEmpty()) {
            throw new AttendanceBreakNotFoundException("No se encontró la pausa con ID: " + attendanceBreakId);
        }

        AttendanceRecordBreak targetBreak = breakOpt.get();
        if (!targetBreak.attendanceRecordId().equals(attendanceRecordId) || !targetBreak.employeeId().equals(employeeId)) {
            throw new AttendanceBreakNotFoundException("La pausa con ID " + attendanceBreakId + " no pertenece a la jornada indicada.");
        }

        if (!targetBreak.isOpen()) {
            throw new NoOpenBreakException("La pausa con ID " + attendanceBreakId + " ya se encuentra finalizada o anulada.");
        }

        Instant now = Instant.now(clock);
        if (now.isBefore(targetBreak.breakInAt())) {
            throw new AttendanceRecordChronologyException(
                    "La hora de fin de pausa (" + now + ") no puede ser anterior al inicio (" + targetBreak.breakInAt() + ")."
            );
        }

        boolean updated = breakRepository.closeBreakIfOpen(
                organizationId,
                attendanceBreakId,
                now,
                now,
                expectedBreakLockVersion
        );

        if (!updated) {
            throw new AttendanceBreakConflictException(
                    "No se pudo finalizar la pausa con ID " + attendanceBreakId + " debido a una modificación concurrente o cambio de estado."
            );
        }

        return targetBreak.withBreakOut(now, now);
    }
}
