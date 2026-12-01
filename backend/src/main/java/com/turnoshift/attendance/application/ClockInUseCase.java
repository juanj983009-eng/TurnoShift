package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.exceptions.OpenAttendanceRecordAlreadyExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Registrar entrada de jornada (Clock-in).
 *
 * <p>Genera la fecha y hora oficial en UTC a través del servidor y garantiza que el
 * colaborador no posea ya una jornada abierta.
 */
@Service
public class ClockInUseCase {

    private final AttendanceRecordRepository repository;
    private final Clock clock;

    public ClockInUseCase(AttendanceRecordRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public AttendanceRecord execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Optional<AttendanceRecord> open = repository.findOpenByEmployee(organizationId, employeeId);
        if (open.isPresent()) {
            throw new OpenAttendanceRecordAlreadyExistsException(
                    "El colaborador ya cuenta con una jornada de trabajo abierta (iniciada el " + open.get().clockInAt() + ")."
            );
        }

        Instant now = Instant.now(clock);
        AttendanceRecord record = AttendanceRecord.createOpen(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                now,
                now
        );

        return repository.save(record);
    }
}
