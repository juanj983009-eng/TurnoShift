package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar solicitudes de corrección de asistencia propias del colaborador.
 */
@Service
public class GetMyAttendanceCorrectionRequestsUseCase {

    private final AttendanceCorrectionRequestRepository repository;

    public GetMyAttendanceCorrectionRequestsUseCase(AttendanceCorrectionRequestRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<AttendanceCorrectionRequestWithDetails> execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return repository.findByEmployee(organizationId, employeeId);
    }
}
