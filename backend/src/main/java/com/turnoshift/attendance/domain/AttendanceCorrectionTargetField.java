package com.turnoshift.attendance.domain;

/**
 * Campo u operación objetivo de una marcación o pausa sujeta a solicitud de revisión o corrección.
 */
public enum AttendanceCorrectionTargetField {
    ENTRADA,
    SALIDA,
    PAUSA_AGREGAR,
    PAUSA_INICIO,
    PAUSA_FIN,
    PAUSA_ANULAR;

    public boolean isPauseCorrection() {
        return this == PAUSA_AGREGAR || this == PAUSA_INICIO || this == PAUSA_FIN || this == PAUSA_ANULAR;
    }
}
