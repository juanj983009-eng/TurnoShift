package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.NoOpenBreakException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Registrar salida de jornada (Clock-out).
 *
 * <p>Cierra la jornada identificada explícitamente por {@code attendanceRecordId} generando
 * la hora oficial en UTC. Valida que pertenezca al colaborador y a su organización y que siga abierta,
 * impidiendo que una petición tardía pueda cerrar una jornada posterior distinta.
 *
 * <p>Si existe una pausa abierta y no se ha solicitado explícitamente su cierre conjunto,
 * rechaza la salida con {@link OpenBreakExistsException}. Si se confirma la acción
 * "Finalizar pausa y marcar salida ahora", exige todos los identificadores y versiones de concurrencia,
 * valida que la pausa pertenezca a la jornada y siga abierta, y cierra atómicamente la pausa y la jornada
 * con el mismo instante UTC del servidor en una sola transacción.
 */
@Service
public class ClockOutUseCase {

    private final AttendanceRecordRepository repository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final Clock clock;

    @Autowired
    public ClockOutUseCase(
            AttendanceRecordRepository repository,
            AttendanceRecordBreakRepository breakRepository,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.breakRepository = Objects.requireNonNull(breakRepository, "breakRepository no puede ser nulo");
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public ClockOutUseCase(AttendanceRecordRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.breakRepository = null;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public AttendanceRecord execute(UUID organizationId, UUID employeeId, UUID attendanceRecordId) {
        return execute(organizationId, employeeId, attendanceRecordId, null, false, null, null);
    }

    @Transactional
    public AttendanceRecord execute(
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            Long expectedRecordLockVersion,
            Boolean closeOpenBreak,
            UUID attendanceBreakId,
            Long expectedBreakLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");

        if (Boolean.TRUE.equals(closeOpenBreak)) {
            if (attendanceBreakId == null) {
                throw new IllegalArgumentException("El cierre conjunto exige un identificador de pausa (attendanceBreakId) no nulo.");
            }
            if (expectedRecordLockVersion == null) {
                throw new IllegalArgumentException("El cierre conjunto exige la versión esperada de la jornada (expectedRecordLockVersion) no nula.");
            }
            if (expectedBreakLockVersion == null) {
                throw new IllegalArgumentException("El cierre conjunto exige la versión esperada de la pausa (expectedBreakLockVersion) no nula.");
            }
        }

        Optional<AttendanceRecord> recordOpt = repository.findByIdWithLock(organizationId, attendanceRecordId);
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

        if (expectedRecordLockVersion != null && !expectedRecordLockVersion.equals(targetRecord.lockVersion())) {
            throw new AttendanceRecordConflictException(
                    "La versión de la jornada (" + targetRecord.lockVersion() + ") no coincide con la versión esperada (" + expectedRecordLockVersion + ")."
            );
        }

        if (Boolean.TRUE.equals(closeOpenBreak)) {
            if (breakRepository == null) {
                throw new IllegalStateException("El repositorio de pausas no se encuentra configurado para el cierre conjunto.");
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

            if (!expectedBreakLockVersion.equals(targetBreak.lockVersion())) {
                throw new AttendanceBreakConflictException(
                        "La versión de la pausa (" + targetBreak.lockVersion() + ") no coincide con la versión esperada (" + expectedBreakLockVersion + ")."
                );
            }

            Instant now = Instant.now(clock);

            if (now.isBefore(targetBreak.breakInAt())) {
                throw new AttendanceRecordChronologyException(
                        "La hora de salida (" + now + ") no puede ser anterior al inicio de la pausa abierta (" + targetBreak.breakInAt() + ")."
                );
            }

            if (now.isBefore(targetRecord.clockInAt())) {
                throw new AttendanceRecordChronologyException(
                        "La hora de salida (" + now + ") no puede ser anterior a la hora de entrada (" + targetRecord.clockInAt() + ")."
                );
            }

            boolean breakUpdated = breakRepository.closeBreakIfOpen(
                    organizationId,
                    targetBreak.id(),
                    now,
                    now,
                    expectedBreakLockVersion
            );

            if (!breakUpdated) {
                throw new AttendanceBreakConflictException(
                        "No se pudo finalizar la pausa activa por una modificación concurrente."
                );
            }

            boolean shiftUpdated = repository.closeIfOpen(organizationId, targetRecord.id(), now, now);
            if (!shiftUpdated) {
                throw new NoOpenAttendanceRecordException("La jornada con ID " + attendanceRecordId + " ya fue cerrada por otra solicitud concurrente.");
            }

            return targetRecord.withClockOut(now, now);
        }

        // Salida normal (sin cierre conjunto)
        if (breakRepository != null) {
            Optional<AttendanceRecordBreak> openBreakOpt = breakRepository.findOpenBreakByRecordId(organizationId, attendanceRecordId);
            if (openBreakOpt.isPresent()) {
                AttendanceRecordBreak openBreak = openBreakOpt.get();
                throw new OpenBreakExistsException(
                        "No se puede registrar la salida porque existe una pausa abierta (" + openBreak.breakType() + "). Finalice la pausa primero o confirme 'Finalizar pausa y marcar salida ahora'.",
                        openBreak.id(),
                        openBreak.breakType(),
                        openBreak.breakInAt(),
                        openBreak.lockVersion()
                );
            }
        }

        Instant now = Instant.now(clock);

        if (now.isBefore(targetRecord.clockInAt())) {
            throw new AttendanceRecordChronologyException(
                    "La hora de salida (" + now + ") no puede ser anterior a la hora de entrada (" + targetRecord.clockInAt() + ")."
            );
        }

        boolean updated = repository.closeIfOpen(organizationId, targetRecord.id(), now, now);
        if (!updated) {
            Optional<AttendanceRecord> currentOpt = repository.findById(organizationId, attendanceRecordId);
            if (currentOpt.isPresent() && currentOpt.get().isOpen() && now.isBefore(currentOpt.get().clockInAt())) {
                throw new AttendanceRecordChronologyException(
                        "La hora de salida (" + now + ") no puede ser anterior a la hora de entrada (" + currentOpt.get().clockInAt() + ")."
                );
            }
            throw new NoOpenAttendanceRecordException("La jornada con ID " + attendanceRecordId + " ya fue cerrada por otra solicitud concurrente.");
        }

        return targetRecord.withClockOut(now, now);
    }
}
