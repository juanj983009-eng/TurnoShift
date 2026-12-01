package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceStatusView;

/**
 * DTO de respuesta para el estado actual de asistencia del colaborador.
 */
public record AttendanceStatusResponse(
        String status,
        AttendanceRecordResponse activeRecord,
        AttendanceRecordResponse lastRecord,
        AttendanceBreakResponse activeBreak
) {
    public AttendanceStatusResponse(String status, AttendanceRecordResponse activeRecord, AttendanceRecordResponse lastRecord) {
        this(status, activeRecord, lastRecord, null);
    }

    public static AttendanceStatusResponse fromDomain(AttendanceStatusView view) {
        if (view == null) {
            return new AttendanceStatusResponse("SIN_JORNADA", null, null, null);
        }
        return new AttendanceStatusResponse(
                view.status(),
                AttendanceRecordResponse.fromDomain(view.activeRecord()),
                AttendanceRecordResponse.fromDomain(view.lastRecord()),
                AttendanceBreakResponse.fromDomain(view.activeBreak())
        );
    }
}
