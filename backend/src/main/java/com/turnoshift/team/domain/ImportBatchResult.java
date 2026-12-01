package com.turnoshift.team.domain;

/**
 * Resultado mínimo exitoso de una importación atómica de colaboradores.
 *
 * @param importedCount cantidad total de colaboradores persistidos en la transacción.
 */
public record ImportBatchResult(int importedCount) {
    public ImportBatchResult {
        if (importedCount < 0) {
            throw new IllegalArgumentException("importedCount no puede ser negativo");
        }
    }
}
