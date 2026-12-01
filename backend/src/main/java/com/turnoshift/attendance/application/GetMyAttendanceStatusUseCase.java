package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceStatusView;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Consultar estado actual de asistencia de un colaborador.
 * Incluye la pausa actualmente activa si la jornada se encuentra abierta.
 */
@Service
public class GetMyAttendanceStatusUseCase {

    private final AttendanceRecordRepository repository;
    private final AttendanceRecordBreakRepository breakRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public GetMyAttendanceStatusUseCase(
            AttendanceRecordRepository repository,
            AttendanceRecordBreakRepository breakRepository
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.breakRepository = breakRepository;
    }

    public GetMyAttendanceStatusUseCase(AttendanceRecordRepository repository) {
        this(repository, null);
    }

    @Transactional(readOnly = true)
    public AttendanceStatusView execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Optional<AttendanceRecord> open = repository.findOpenByEmployee(organizationId, employeeId);
        if (open.isPresent()) {
            AttendanceRecord activeRecord = open.get();
            AttendanceRecordBreak activeBreak = breakRepository != null
                    ? breakRepository.findOpenBreakByRecordId(organizationId, activeRecord.id()).orElse(null)
                    : null;
            return AttendanceStatusView.open(activeRecord, activeBreak);
        }

        Optional<AttendanceRecord> latest = repository.findLatestByEmployee(organizationId, employeeId);
        return AttendanceStatusView.noOpen(latest.orElse(null));
    }
}
