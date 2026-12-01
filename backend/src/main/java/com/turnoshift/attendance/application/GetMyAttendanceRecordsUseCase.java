package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar registros de asistencia propios de un colaborador.
 */
@Service
public class GetMyAttendanceRecordsUseCase {

    private final AttendanceRecordRepository repository;

    public GetMyAttendanceRecordsUseCase(AttendanceRecordRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<AttendanceRecord> execute(UUID organizationId, UUID employeeId, Instant from, Instant to) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return repository.findByEmployee(organizationId, employeeId, from, to);
    }
}
