package com.turnoshift.team.infrastructure.excel;

import java.util.Objects;

/**
 * Representación inmutable de un error de validación en una fila y columna específica del archivo Excel.
 * No incluye datos personales ni valores confidenciales del archivo.
 *
 * @param row    Número de fila física 1-based en Excel.
 * @param column Nombre de la columna afectada ("codigo", "nombre", "codigo_puesto", "columna_adicional" o "fila").
 * @param code   Código tipado de error.
 * @param detail Mensaje descriptivo del error en español sin repetir datos personales.
 */
public record ImportRowError(
        int row,
        String column,
        String code,
        String detail
) {
    public ImportRowError {
        if (row < 1) {
            throw new IllegalArgumentException("El número de fila física debe ser mayor o igual a 1.");
        }
        Objects.requireNonNull(column, "column no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(detail, "detail no puede ser nulo");
    }
}
