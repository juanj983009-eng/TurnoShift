package com.turnoshift.team.domain;

import java.util.Objects;

/**
 * Representación inmutable de un error de validación en una fila física de importación.
 *
 * <p>Invariante de privacidad: no contiene nombres de colaboradores ni datos personales.</p>
 */
public record ImportRowError(
        int row,
        String column,
        String code,
        String detail
) {
    public ImportRowError {
        if (row < 2) {
            throw new IllegalArgumentException("row debe ser mayor o igual a 2 (fila física)");
        }
        Objects.requireNonNull(column, "column no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(detail, "detail no puede ser nulo");
    }
}
