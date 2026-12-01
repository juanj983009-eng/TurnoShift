package com.turnoshift.team.infrastructure.excel;

import java.util.Objects;

/**
 * Representación inmutable de una fila de colaborador parseada y validada sintácticamente desde Excel.
 *
 * @param rowNumber    Número de fila física 1-based en la hoja de cálculo (la cabecera es la fila 1).
 * @param code         Código de colaborador validado (2..32, mayúsculas, dígitos y guiones).
 * @param displayName  Nombre visible validado (1..100 caracteres limpios tras trim).
 * @param positionCode Código del puesto de trabajo validado (2..32, formato válido de puesto).
 */
public record ParsedEmployeeRow(
        int rowNumber,
        String code,
        String displayName,
        String positionCode
) {
    public ParsedEmployeeRow {
        if (rowNumber < 2) {
            throw new IllegalArgumentException("El número de fila física debe ser mayor o igual a 2 (fila 1 es cabecera).");
        }
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        Objects.requireNonNull(positionCode, "positionCode no puede ser nulo");
    }
}
