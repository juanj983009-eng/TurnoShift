package com.turnoshift.schedule.domain;

/**
 * Tipos de operación admitidos para conjuntos de cambio de planificación (I3+).
 */
public enum PlanningChangeType {
    PUBLICACION_BORRADOR,
    REVISION_PUBLICACION,
    APROBACION_INTERCAMBIO,
    ADJUDICACION_TURNO_ABIERTO,
    APROBACION_CESION
}
