package com.turnoshift.attendance.domain.ports;

import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;

import java.util.List;
import java.util.UUID;

/**
 * Puerto de persistencia para el historial inmutable de correcciones aplicadas a registros de asistencia.
 */
public interface AttendanceRecordCorrectionLogRepository {

    AttendanceRecordCorrectionLog save(AttendanceRecordCorrectionLog log);

    List<AttendanceRecordCorrectionLog> findByRecordId(UUID organizationId, UUID attendanceRecordId);
}
