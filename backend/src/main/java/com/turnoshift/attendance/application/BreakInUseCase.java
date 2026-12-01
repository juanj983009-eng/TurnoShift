package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceBreakTypeException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Registrar inicio de pausa intrajornada (Break-In).
 *
 * <p>Inicia una pausa vinculada exclusivamente a una jornada abierta propia del colaborador.
 * Valida que no exista ya otra pausa abierta en la jornada y que el tipo de pausa pertenezca
 * al catálogo oficial y se encuentre activo al momento de registrar el inicio, capturando
 * su computabilidad de forma inmutable como snapshot.
 */
@Service
public class BreakInUseCase {

    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final OrganizationBreakTypeRepository breakTypeRepository;
    private final Clock clock;

    public BreakInUseCase(
            AttendanceRecordRepository attendanceRecordRepository,
            AttendanceRecordBreakRepository breakRepository,
            OrganizationBreakTypeRepository breakTypeRepository,
            Clock clock
    ) {
        this.attendanceRecordRepository = Objects.requireNonNull(attendanceRecordRepository, "attendanceRecordRepository no puede ser nulo");
        this.breakRepository = Objects.requireNonNull(breakRepository, "breakRepository no puede ser nulo");
        this.breakTypeRepository = Objects.requireNonNull(breakTypeRepository, "breakTypeRepository no puede ser nulo");
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public AttendanceRecordBreak execute(
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            String breakType
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        if (breakType == null || breakType.isBlank()) {
            throw new InvalidAttendanceBreakTypeException("El tipo de pausa es obligatorio.");
        }

        String normalizedCode = breakType.trim().toUpperCase();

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

        Optional<AttendanceRecordBreak> openBreakOpt = breakRepository.findOpenBreakByRecordId(organizationId, attendanceRecordId);
        if (openBreakOpt.isPresent()) {
            AttendanceRecordBreak openBreak = openBreakOpt.get();
            throw new OpenBreakExistsException(
                    "Ya existe una pausa activa (" + openBreak.breakType() + ") en esta jornada. Debe finalizarla antes de iniciar una nueva.",
                    openBreak.id(),
                    openBreak.breakType(),
                    openBreak.breakInAt(),
                    openBreak.lockVersion()
            );
        }

        Optional<OrganizationBreakType> typeOpt = breakTypeRepository.findByCode(organizationId, normalizedCode);
        if (typeOpt.isEmpty()) {
            throw new InvalidAttendanceBreakTypeException("El tipo de pausa '" + normalizedCode + "' no existe en el catálogo de la organización.");
        }

        OrganizationBreakType typeEntity = typeOpt.get();
        if (!typeEntity.isActive()) {
            throw new InvalidAttendanceBreakTypeException("El tipo de pausa '" + normalizedCode + "' se encuentra inactivo y no puede seleccionarse para nuevas pausas.");
        }

        Instant now = Instant.now(clock);
        if (now.isBefore(targetRecord.clockInAt())) {
            throw new AttendanceRecordChronologyException(
                    "La hora de inicio de pausa (" + now + ") no puede ser anterior a la hora de entrada de la jornada (" + targetRecord.clockInAt() + ")."
            );
        }

        AttendanceRecordBreak newBreak = AttendanceRecordBreak.createOpen(
                UUID.randomUUID(),
                organizationId,
                attendanceRecordId,
                employeeId,
                normalizedCode,
                typeEntity.isComputable(),
                now,
                now
        );

        return breakRepository.save(newBreak);
    }
}
