package com.turnoshift.assisted.domain;

/**
 * Resumen cuantitativo global de la propuesta de asignación asistida para una semana y sede.
 */
public record AssistedAssignmentSummary(
        int totalRequirements,
        int totalRequiredSlots,
        int initiallyCoveredSlots,
        int assignedByEngineSlots,
        int finalCoveredSlots,
        int remainingDeficitSlots,
        double coveragePercentage
) {
    public AssistedAssignmentSummary {
        if (totalRequirements < 0 || totalRequiredSlots < 0 || initiallyCoveredSlots < 0
                || assignedByEngineSlots < 0 || finalCoveredSlots < 0 || remainingDeficitSlots < 0) {
            throw new IllegalArgumentException("Las métricas del resumen no pueden ser negativas");
        }
    }

    /**
     * Construye el resumen cuantitativo global a partir de la cobertura real final calculada por tramo.
     * El incremento de cobertura (assignedByEngineSlots) se computa estrictamente como la diferencia
     * entre la cobertura final conseguida y la inicial, manteniéndose separado de la cantidad de turnos sugeridos.
     */
    public static AssistedAssignmentSummary of(
            int totalRequirements,
            int totalRequiredSlots,
            int initiallyCoveredSlots,
            int finalCoveredSlots,
            int remainingDeficitSlots
    ) {
        int incremental = Math.max(0, finalCoveredSlots - initiallyCoveredSlots);
        double percentage = totalRequiredSlots > 0
                ? Math.min(100.0, (finalCoveredSlots * 100.0) / totalRequiredSlots)
                : 100.0;

        return new AssistedAssignmentSummary(
                totalRequirements,
                totalRequiredSlots,
                initiallyCoveredSlots,
                incremental,
                finalCoveredSlots,
                remainingDeficitSlots,
                Math.round(percentage * 100.0) / 100.0
        );
    }

    /**
     * Sobrecarga de compatibilidad para escenarios con incremento directo precalculado.
     */
    public static AssistedAssignmentSummary of(
            int totalRequirements,
            int totalRequiredSlots,
            int initiallyCoveredSlots,
            int assignedByEngineSlots
    ) {
        int finalCovered = initiallyCoveredSlots + assignedByEngineSlots;
        int remainingDeficit = Math.max(0, totalRequiredSlots - finalCovered);
        return of(totalRequirements, totalRequiredSlots, initiallyCoveredSlots, finalCovered, remainingDeficit);
    }
}
