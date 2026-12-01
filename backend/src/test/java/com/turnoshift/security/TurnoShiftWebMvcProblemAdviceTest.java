package com.turnoshift.security;

import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Unit: TurnoShiftWebMvcProblemAdvice — Asesor Global Problem Details RFC 9457")
class TurnoShiftWebMvcProblemAdviceTest {

    private final TurnoShiftWebMvcProblemAdvice advice = new TurnoShiftWebMvcProblemAdvice();

    @Test
    @DisplayName("415 en importación Excel: detail especifica multipart/form-data")
    void handleHttpMediaTypeNotSupported_enImportacion_especificaMultipart() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/employees/import");
        HttpMediaTypeNotSupportedException ex = new HttpMediaTypeNotSupportedException(
                MediaType.APPLICATION_JSON,
                List.of(MediaType.MULTIPART_FORM_DATA)
        );

        ResponseEntity<ProblemDetailDto> response = advice.handleHttpMediaTypeNotSupported(request, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        ProblemDetailDto body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(body.type()).isEqualTo("/problems/unsupported-media-type");
        assertThat(body.instance()).isEqualTo("/api/v1/employees/import");
        assertThat(body.detail()).isEqualTo("El tipo de contenido de la petición debe ser multipart/form-data.");
    }

    @Test
    @DisplayName("415 en endpoint JSON: detail especifica tipos soportados y NO atribuye multipart")
    void handleHttpMediaTypeNotSupported_enEndpointJson_noAtribuyeMultipart() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/employees");
        HttpMediaTypeNotSupportedException ex = new HttpMediaTypeNotSupportedException(
                MediaType.TEXT_PLAIN,
                List.of(MediaType.APPLICATION_JSON)
        );

        ResponseEntity<ProblemDetailDto> response = advice.handleHttpMediaTypeNotSupported(request, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        ProblemDetailDto body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(body.type()).isEqualTo("/problems/unsupported-media-type");
        assertThat(body.instance()).isEqualTo("/api/v1/employees");
        assertThat(body.detail()).contains("application/json");
        assertThat(body.detail()).doesNotContain("multipart/form-data");
        assertThat(body.detail()).isEqualTo("El tipo de contenido 'text/plain' no está soportado. Tipos soportados: application/json.");
    }

    @Test
    @DisplayName("413 en importación Excel: código IMPORT_FILE_TOO_LARGE y límite 2 MiB")
    void handleMaxUploadSizeExceeded_enImportacion_devuelveImportFileTooLarge() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/employees/import");
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(2_097_152);

        ResponseEntity<ProblemDetailDto> response = advice.handleMaxUploadSizeExceeded(request, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        ProblemDetailDto body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(body.type()).isEqualTo("/problems/import-file-too-large");
        assertThat(body.title()).isEqualTo("Archivo demasiado grande");
        assertThat(body.detail()).isEqualTo("El archivo supera el límite absoluto de 2 MiB.");
        assertThat(body.instance()).isEqualTo("/api/v1/employees/import");
    }

    @Test
    @DisplayName("413 en otro endpoint: código PAYLOAD_TOO_LARGE sin atribuir a Excel")
    void handleMaxUploadSizeExceeded_enOtroEndpoint_devuelvePayloadTooLargeGenerico() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/attachments");
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(10_000_000);

        ResponseEntity<ProblemDetailDto> response = advice.handleMaxUploadSizeExceeded(request, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        ProblemDetailDto body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(body.type()).isEqualTo("/problems/payload-too-large");
        assertThat(body.title()).isEqualTo("Carga útil demasiado grande");
        assertThat(body.detail()).isEqualTo("El tamaño de la carga útil supera el límite máximo permitido por el servidor.");
        assertThat(body.instance()).isEqualTo("/api/v1/attachments");
    }
}
