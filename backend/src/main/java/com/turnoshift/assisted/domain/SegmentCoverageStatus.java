package com.turnoshift.assisted.domain;

/**
 * Estado de cobertura resultante para un tramo o requerimiento de dotación.
 */
public enum SegmentCoverageStatus {

    /** La dotación final conseguida iguala o supera la dotación mínima requerida. */
    TOTALMENTE_CUBIERTO,

    /** Se cubrió al menos una plaza requerida, pero persiste déficit en el tramo. */
    PARCIALMENTE_CUBIERTO,

    /** No se logró asignar a ningún colaborador idóneo (déficit completo). */
    DEFICIT_TOTAL
}
