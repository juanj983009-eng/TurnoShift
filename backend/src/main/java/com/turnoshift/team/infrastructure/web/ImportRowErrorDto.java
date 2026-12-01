package com.turnoshift.team.infrastructure.web;

import com.turnoshift.team.domain.ImportRowError;

import java.util.Objects;

/**
 * DTO para la representación de un error de validación en una fila de importación Excel.
 * No expone datos personales ni valores confidenciales.
 *
 * @param row    Número de fila física 1-based en el archivo Excel.
 * @param column Nombre de la columna afectada ("codigo", "nombre", "codigo_puesto", etc.).
 * @param code   Código tipado de error.
 * @param detail Mensaje descriptivo del error en español.
 */
public record ImportRowErrorDto(
        int row,
        String column,
        String code,
        String detail
) {
    public ImportRowErrorDto {
        if (row < 1) {
            throw new IllegalArgumentException("row debe ser mayor o igual a 1");
        }
        Objects.requireNonNull(column, "column no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(detail, "detail no puede ser nulo");
    }

    public static ImportRowErrorDto fromDomain(ImportRowError domain) {
        return new ImportRowErrorDto(domain.row(), domain.column(), domain.code(), domain.detail());
    }

    public static ImportRowErrorDto fromExcel(com.turnoshift.team.infrastructure.excel.ImportRowError excel) {
        return new ImportRowErrorDto(excel.row(), excel.column(), excel.code(), excel.detail());
    }
}
