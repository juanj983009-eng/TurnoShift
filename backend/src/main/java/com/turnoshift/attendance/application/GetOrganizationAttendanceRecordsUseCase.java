package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar registros de asistencia de la organización (para Administradores y Supervisores).
 */
@Service
public class GetOrganizationAttendanceRecordsUseCase {

    private final AttendanceRecordRepository repository;

    public GetOrganizationAttendanceRecordsUseCase(AttendanceRecordRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<AttendanceRecordWithEmployee> execute(
            UUID organizationId,
            UUID employeeIdFilter,
            Instant from,
            Instant to,
            AttendanceRecordStatus status
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        return repository.findByOrganization(organizationId, employeeIdFilter, from, to, status);
    }
}
