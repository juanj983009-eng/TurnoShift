package com.turnoshift.security;

import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Manejador global de excepciones HTTP de Spring MVC que ocurren antes o durante
 * el enrutamiento a los controladores (por ejemplo, rechazo de Content-Type o límites multipart).
 *
 * <p>Garantiza que todas las respuestas de error respeten la especificación RFC 9457
 * (Problem Details) con {@code Content-Type: application/problem+json;charset=UTF-8}
 * y {@code Cache-Control: no-store}, sin exponer trazas de pila ni detalles internos.
 */
@RestControllerAdvice
public class TurnoShiftWebMvcProblemAdvice {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetailDto> handleMaxUploadSizeExceeded(
            HttpServletRequest request,
            MaxUploadSizeExceededException ex
    ) {
        boolean isImport = isExcelImportRequest(request);
        String type = isImport ? "/problems/import-file-too-large" : "/problems/payload-too-large";
        String title = isImport ? "Archivo demasiado grande" : "Carga útil demasiado grande";
        String code = isImport ? "IMPORT_FILE_TOO_LARGE" : "PAYLOAD_TOO_LARGE";
        String detail = isImport
                ? "El archivo supera el límite absoluto de 2 MiB."
                : "El tamaño de la carga útil supera el límite máximo permitido por el servidor.";

        ProblemDetailDto body = new ProblemDetailDto(
                type,
                title,
                HttpStatus.PAYLOAD_TOO_LARGE.value(),
                detail,
                request != null ? request.getRequestURI() : "",
                code,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ProblemDetailDto> handleHttpMediaTypeNotSupported(
            HttpServletRequest request,
            HttpMediaTypeNotSupportedException ex
    ) {
        String detail;
        List<MediaType> supported = ex != null ? ex.getSupportedMediaTypes() : List.of();
        if (isExcelImportRequest(request)) {
            detail = "El tipo de contenido de la petición debe ser multipart/form-data.";
        } else if (supported != null && !supported.isEmpty()) {
            String supportedTypes = supported.stream()
                    .map(MediaType::toString)
                    .collect(Collectors.joining(", "));
            if (ex.getContentType() != null) {
                detail = "El tipo de contenido '" + ex.getContentType() + "' no está soportado. Tipos soportados: " + supportedTypes + ".";
            } else {
                detail = "El tipo de contenido de la petición no está soportado. Tipos soportados: " + supportedTypes + ".";
            }
        } else {
            detail = "El tipo de contenido de la petición no está soportado por este endpoint.";
        }

        ProblemDetailDto body = new ProblemDetailDto(
                "/problems/unsupported-media-type",
                "Tipo de medio no soportado",
                HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(),
                detail,
                request != null ? request.getRequestURI() : "",
                "UNSUPPORTED_MEDIA_TYPE",
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }

    private boolean isExcelImportRequest(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String uri = request.getRequestURI();
        return uri != null && uri.contains("/employees/import");
    }
}
