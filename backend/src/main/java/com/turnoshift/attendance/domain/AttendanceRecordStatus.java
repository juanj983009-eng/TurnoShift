package com.turnoshift.attendance.domain;

/**
 * Estado del registro de jornada de asistencia.
 *
 * <ul>
 *   <li>{@code ABIERTA}: Entrada registrada; jornada actualmente en curso.</li>
 *   <li>{@code CERRADA}: Salida registrada; jornada finalizada.</li>
 * </ul>
 */
public enum AttendanceRecordStatus {
    ABIERTA,
    CERRADA
}
