package com.turnoshift.attendance.domain;

import java.util.Objects;

/**
 * Vista de estado de asistencia actual para un colaborador.
 */
public record AttendanceStatusView(
        String status, // "ABIERTA" o "SIN_JORNADA"
        AttendanceRecord activeRecord,
        AttendanceRecord lastRecord,
        AttendanceRecordBreak activeBreak
) {
    public AttendanceStatusView {
        Objects.requireNonNull(status, "status no puede ser nulo");
    }

    public AttendanceStatusView(String status, AttendanceRecord activeRecord, AttendanceRecord lastRecord) {
        this(status, activeRecord, lastRecord, null);
    }

    public static AttendanceStatusView open(AttendanceRecord activeRecord) {
        return open(activeRecord, null);
    }

    public static AttendanceStatusView open(AttendanceRecord activeRecord, AttendanceRecordBreak activeBreak) {
        return new AttendanceStatusView("ABIERTA", Objects.requireNonNull(activeRecord, "activeRecord no puede ser nulo"), null, activeBreak);
    }

    public static AttendanceStatusView noOpen(AttendanceRecord lastRecord) {
        return new AttendanceStatusView("SIN_JORNADA", null, lastRecord, null);
    }
}
