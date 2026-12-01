package com.turnoshift.attendance.domain.ports;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para solicitudes de revisión/corrección de asistencia.
 */
public interface AttendanceCorrectionRequestRepository {

    AttendanceCorrectionRequest save(AttendanceCorrectionRequest request);

    Optional<AttendanceCorrectionRequest> findById(UUID organizationId, UUID id);

    Optional<AttendanceCorrectionRequest> findByIdWithLock(UUID organizationId, UUID id);

    List<AttendanceCorrectionRequestWithDetails> findByEmployee(UUID organizationId, UUID employeeId);

    List<AttendanceCorrectionRequestWithDetails> findByOrganization(
            UUID organizationId,
            UUID employeeId,
            AttendanceCorrectionRequestStatus status
    );

    boolean existsPendingForRecordAndField(
            UUID organizationId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField
    );

    boolean existsPendingForRecordBreakAndField(
            UUID organizationId,
            UUID attendanceRecordId,
            UUID attendanceBreakId,
            AttendanceCorrectionTargetField targetField
    );
}
