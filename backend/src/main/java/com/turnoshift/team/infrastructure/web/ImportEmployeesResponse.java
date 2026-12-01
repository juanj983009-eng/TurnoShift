package com.turnoshift.team.infrastructure.web;

import com.turnoshift.team.domain.ImportBatchResult;

/**
 * Respuesta JSON exitosa para la importación atómica de colaboradores (201 Created).
 *
 * @param importedCount cantidad total de colaboradores importados exitosamente.
 */
public record ImportEmployeesResponse(int importedCount) {
    public static ImportEmployeesResponse from(ImportBatchResult result) {
        return new ImportEmployeesResponse(result.importedCount());
    }
}
