package com.turnoshift.team.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Comando inmutable para la importación atómica de colaboradores.
 *
 * <p>Completamente desacoplado de Apache POI y de la infraestructura de lectura de archivos.</p>
 */
public record ImportEmployeesCommand(
        UUID organizationId,
        List<ImportEmployeeItem> items
) {
    public ImportEmployeesCommand {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(items, "items no puede ser nulo");
        items = List.copyOf(items); // Copia defensiva inmutable
    }

    /**
     * Elemento individual de un lote de importación.
     */
    public record ImportEmployeeItem(
            int rowNumber,
            String code,
            String displayName,
            String positionCode
    ) {
        public ImportEmployeeItem {
            if (rowNumber < 2) {
                throw new IllegalArgumentException("rowNumber debe ser mayor o igual a 2 (fila física)");
            }
        }
    }
}
