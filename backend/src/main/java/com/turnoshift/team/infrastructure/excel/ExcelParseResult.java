package com.turnoshift.team.infrastructure.excel;

import java.util.List;
import java.util.Objects;

/**
 * Resultado sellado inmutable del análisis y validación sintáctica del archivo Excel de colaboradores.
 */
public sealed interface ExcelParseResult {

    /**
     * Análisis y validación sintáctica exitosa de todo el archivo.
     * Contiene las filas parseadas (entre 1 y 500 registros útiles).
     */
    record Success(
            List<ParsedEmployeeRow> rows
    ) implements ExcelParseResult {
        public Success {
            Objects.requireNonNull(rows, "rows no puede ser nulo");
            rows = List.copyOf(rows);
            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Un resultado exitoso no puede contener una lista vacía de filas.");
            }
        }
    }

    /**
     * Errores de validación semántica o de formato en las filas del archivo.
     * Contiene hasta 50 errores detallados, el conteo total de errores encontrados
     * y si existen más errores no incluidos en la lista acotada.
     */
    record ValidationFailed(
            List<ImportRowError> errors,
            int totalErrorsCount,
            boolean hasMoreErrors
    ) implements ExcelParseResult {
        public ValidationFailed {
            Objects.requireNonNull(errors, "errors no puede ser nulo");
            errors = List.copyOf(errors);
            if (errors.isEmpty()) {
                throw new IllegalArgumentException("ValidationFailed debe contener al menos un error.");
            }
            if (totalErrorsCount < errors.size()) {
                throw new IllegalArgumentException("totalErrorsCount no puede ser menor al tamaño de la lista de errores.");
            }
        }
    }

    /**
     * Error global estructural o de seguridad (archivo corrupto, límites excedidos, cabeceras inválidas).
     * Aborta el procesamiento sin inventar conteos de filas no examinadas.
     */
    record GlobalError(
            String code,
            String detail
    ) implements ExcelParseResult {
        public GlobalError {
            Objects.requireNonNull(code, "code no puede ser nulo");
            Objects.requireNonNull(detail, "detail no puede ser nulo");
        }
    }
}
