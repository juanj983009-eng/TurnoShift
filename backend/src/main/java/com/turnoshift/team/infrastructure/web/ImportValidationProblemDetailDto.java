package com.turnoshift.team.infrastructure.web;

import java.util.List;
import java.util.Objects;

/**
 * DTO para respuestas RFC 9457 Problem Details de errores de validación de importación Excel (400 Bad Request).
 * Estructurado conforme al contrato de Documento 33 §3.4.
 */
public record ImportValidationProblemDetailDto(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        String requestId,
        int totalErrorsCount,
        boolean hasMoreErrors,
        List<ImportRowErrorDto> errors
) {
    public ImportValidationProblemDetailDto {
        Objects.requireNonNull(type, "type no puede ser nulo");
        Objects.requireNonNull(title, "title no puede ser nulo");
        Objects.requireNonNull(detail, "detail no puede ser nulo");
        Objects.requireNonNull(instance, "instance no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(requestId, "requestId no puede ser nulo");
        Objects.requireNonNull(errors, "errors no puede ser nulo");
        errors = List.copyOf(errors);
    }
}
