package com.turnoshift.attendance.domain;

/**
 * Estados posibles de una solicitud de revisión/corrección de asistencia.
 */
public enum AttendanceCorrectionRequestStatus {
    PENDIENTE,
    REVISADA,
    RECHAZADA,
    APLICADA;

    public boolean canBeApplied() {
        return this == PENDIENTE || this == REVISADA;
    }
}
