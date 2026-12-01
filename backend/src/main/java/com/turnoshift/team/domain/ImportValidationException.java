package com.turnoshift.team.domain;

import java.util.List;
import java.util.Objects;

/**
 * Excepción lanzada cuando una o más filas de un lote de importación infringen reglas
 * de validación sintáctica, duplicados, puestos o colisiones de base de datos.
 */
public class ImportValidationException extends RuntimeException {

    private final List<ImportRowError> errors;
    private final int totalErrorsCount;
    private final boolean hasMoreErrors;

    public ImportValidationException(List<ImportRowError> errors, int totalErrorsCount, boolean hasMoreErrors) {
        super("La validación del lote de importación falló con " + totalErrorsCount + " error(es).");
        this.errors = List.copyOf(Objects.requireNonNull(errors, "errors no puede ser nulo"));
        this.totalErrorsCount = totalErrorsCount;
        this.hasMoreErrors = hasMoreErrors;
    }

    public List<ImportRowError> errors() {
        return errors;
    }

    public int totalErrorsCount() {
        return totalErrorsCount;
    }

    public boolean hasMoreErrors() {
        return hasMoreErrors;
    }
}
