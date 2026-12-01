package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar solicitudes de corrección de asistencia de la organización (Supervisor / Administrador).
 */
@Service
public class GetOrganizationAttendanceCorrectionRequestsUseCase {

    private final AttendanceCorrectionRequestRepository repository;

    public GetOrganizationAttendanceCorrectionRequestsUseCase(AttendanceCorrectionRequestRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<AttendanceCorrectionRequestWithDetails> execute(
            UUID organizationId,
            UUID employeeIdFilter,
            AttendanceCorrectionRequestStatus statusFilter
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        return repository.findByOrganization(organizationId, employeeIdFilter, statusFilter);
    }
}
