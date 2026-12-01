package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers;
import com.turnoshift.security.idempotency.BusinessIdempotencyDataAccessException;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.application.ImportEmployeesCommand;
import com.turnoshift.team.application.ImportEmployeesUseCase;
import com.turnoshift.team.domain.EmployeeLicenseLimitExceededException;
import com.turnoshift.team.domain.ImportBatchResult;
import com.turnoshift.team.domain.ImportValidationException;
import com.turnoshift.team.domain.NoActiveSiteException;
import com.turnoshift.team.infrastructure.EmployeeDataAccessException;
import com.turnoshift.team.infrastructure.excel.EmployeeExcelParser;
import com.turnoshift.team.infrastructure.excel.ExcelParseResult;
import com.turnoshift.team.infrastructure.excel.ParsedEmployeeRow;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: EmployeeImportController — API HTTP de Importación Excel")
class EmployeeImportControllerTest {

    @Mock
    private EmployeeExcelParser employeeExcelParser;

    @Mock
    private ImportEmployeesUseCase importEmployeesUseCase;

    @Mock
    private BusinessIdempotentOperationExecutor executor;

    private ObjectMapper objectMapper;
    private EmployeeImportController controller;
    private MockMvc mockMvc;
    private MockMvc mockMvcWithCsrf;

    private final UUID userId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID orgId = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private final UUID idemKey = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().build();
        controller = new EmployeeImportController(
                employeeExcelParser,
                importEmployeesUseCase,
                executor,
                objectMapper
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.turnoshift.security.TurnoShiftWebMvcProblemAdvice())
                .build();

        // Configuración de filtro CSRF para verificar el rechazo de peticiones mutantes sin token CSRF
        HttpSessionCsrfTokenRepository csrfRepo = new HttpSessionCsrfTokenRepository();
        csrfRepo.setHeaderName("X-CSRF-TOKEN");
        CsrfFilter csrfFilter = new CsrfFilter(csrfRepo);
        csrfFilter.setRequestHandler(new org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler());
        csrfFilter.setAccessDeniedHandler(new SecurityProblemHandlers.TurnoShiftAccessDeniedHandler(objectMapper));
        mockMvcWithCsrf = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.turnoshift.security.TurnoShiftWebMvcProblemAdvice())
                .addFilters(csrfFilter)
                .build();

        authenticateAs("ADMINISTRADOR");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "admin@empresa.example",
                "Admin Prueba",
                role,
                null,
                1L,
                "Empresa Prueba",
                "America/Bogota"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    // =========================================================================
    // 1. GET /api/v1/employees/import/template — Descarga de plantilla limpia
    // =========================================================================

    @Test
    @DisplayName("GET /template por ADMINISTRADOR: 200, Content-Type, Content-Disposition, Cache-Control y libro limpio con 3 columnas texto")
    void downloadTemplate_administrador_exito() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/employees/import/template"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"plantilla-colaboradores.xlsx\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        byte[] bytes = result.getResponse().getContentAsByteArray();
        assertThat(bytes).isNotEmpty();

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getSheetName()).isEqualTo("Colaboradores");

            // Fila de encabezados exacta
            Row headerRow = sheet.getRow(0);
            assertThat(headerRow).isNotNull();
            Cell c0 = headerRow.getCell(0);
            Cell c1 = headerRow.getCell(1);
            Cell c2 = headerRow.getCell(2);

            assertThat(c0.getStringCellValue()).isEqualTo("codigo");
            assertThat(c1.getStringCellValue()).isEqualTo("nombre");
            assertThat(c2.getStringCellValue()).isEqualTo("codigo_puesto");

            // Formato de texto ("@") en columnas
            assertThat(c0.getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(c1.getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(c2.getCellStyle().getDataFormatString()).isEqualTo("@");

            // Sin filas de datos ni ejemplos importables
            assertThat(sheet.getLastRowNum()).isEqualTo(0);
        }
    }

    @Test
    @DisplayName("GET /template sin sesión autenticada: 401 SESSION_REQUIRED")
    void downloadTemplate_sinSesion_devuelve401() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/v1/employees/import/template"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("GET /template con rol SUPERVISOR: 403 ACCESS_DENIED")
    void downloadTemplate_rolSupervisor_devuelve403() throws Exception {
        authenticateAs("SUPERVISOR");

        mockMvc.perform(get("/api/v1/employees/import/template"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("GET /template con rol COLABORADOR: 403 ACCESS_DENIED")
    void downloadTemplate_rolColaborador_devuelve403() throws Exception {
        authenticateAs("COLABORADOR");

        mockMvc.perform(get("/api/v1/employees/import/template"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // =========================================================================
    // 2. POST /api/v1/employees/import — Seguridad, Headers y Archivo
    // =========================================================================

    @Test
    @DisplayName("POST /import sin sesión: 401 SESSION_REQUIRED")
    void import_sinSesion_devuelve401() throws Exception {
        SecurityContextHolder.clearContext();
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("POST /import rol SUPERVISOR: 403 ACCESS_DENIED")
    void import_rolSupervisor_devuelve403() throws Exception {
        authenticateAs("SUPERVISOR");
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /import rol COLABORADOR: 403 ACCESS_DENIED")
    void import_rolColaborador_devuelve403() throws Exception {
        authenticateAs("COLABORADOR");
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /import sin CSRF: 403 CSRF_INVALID a nivel de filtro de seguridad")
    void import_sinCsrf_devuelve403CsrfInvalid() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvcWithCsrf.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    @DisplayName("POST /import con CSRF válido supera el filtro de seguridad")
    void import_conCsrfValido_superaFiltro() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[0]);
        DefaultCsrfToken csrfToken = new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "test-token");

        mockMvcWithCsrf.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString())
                        .header("X-CSRF-TOKEN", "test-token")
                        .sessionAttr(HttpSessionCsrfTokenRepository.class.getName().concat(".CSRF_TOKEN"), csrfToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_REQUIRED"));
    }

    @Test
    @DisplayName("POST /import con Content-Type incompatible (application/json): 415 UNSUPPORTED_MEDIA_TYPE")
    void import_contentTypeIncompatible_devuelve415() throws Exception {
        mockMvc.perform(post("/api/v1/employees/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"file\":\"data\"}")
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    @DisplayName("POST /import sin Idempotency-Key: 400 VALIDATION_FAILED")
    void import_sinIdempotencyKey_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /import con Idempotency-Key no UUID: 400 VALIDATION_FAILED")
    void import_idempotencyKeyInvalida_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /import sin parte multipart file: 400 IMPORT_FILE_REQUIRED")
    void import_sinArchivo_devuelve400() throws Exception {
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_REQUIRED"));
    }

    @Test
    @DisplayName("POST /import con archivo vacío (0 bytes): 400 IMPORT_FILE_REQUIRED")
    void import_archivoVacio_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[0]);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_REQUIRED"));
    }

    @Test
    @DisplayName("POST /import archivo mayor a 2 MiB: 413 IMPORT_FILE_TOO_LARGE")
    void import_archivoMayorA2MiB_devuelve413() throws Exception {
        byte[] largeBytes = new byte[EmployeeExcelParser.MAX_FILE_SIZE_BYTES + 1];
        MockMultipartFile file = new MockMultipartFile("file", "large.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", largeBytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_TOO_LARGE"));
    }

    @Test
    @DisplayName("POST /import MaxUploadSizeExceededException manejada con 413 IMPORT_FILE_TOO_LARGE")
    void import_maxUploadSizeExceeded_devuelve413() {
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(EmployeeExcelParser.MAX_FILE_SIZE_BYTES);
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRequestURI("/api/v1/employees/import");

        org.springframework.http.ResponseEntity<?> response = controller.handleMaxUploadSizeExceeded(request, ex);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto dto =
                (com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto) response.getBody();
        assertThat(dto).isNotNull();
        assertThat(dto.code()).isEqualTo("IMPORT_FILE_TOO_LARGE");
    }

    // =========================================================================
    // 3. POST /api/v1/employees/import — Manejo de Errores del Parser
    // =========================================================================

    @Test
    @DisplayName("Parser: formato inválido responde 400 IMPORT_FILE_INVALID_FORMAT")
    void import_parserFormatoInvalido_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "bad.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.GlobalError("IMPORT_FILE_INVALID_FORMAT", "El archivo no es un libro Excel válido."));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_INVALID_FORMAT"))
                .andExpect(jsonPath("$.type").value("/problems/import-file-invalid-format"));
    }

    @Test
    @DisplayName("Parser: estructura inválida responde 400 IMPORT_TEMPLATE_STRUCTURE_INVALID")
    void import_parserEstructuraInvalida_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "bad_header.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.GlobalError("IMPORT_TEMPLATE_STRUCTURE_INVALID", "Las cabeceras no coinciden."));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_TEMPLATE_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.type").value("/problems/import-template-structure-invalid"));
    }

    @Test
    @DisplayName("Parser: archivo sin datos responde 400 IMPORT_FILE_EMPTY")
    void import_parserSinFilas_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "empty.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.GlobalError("IMPORT_FILE_EMPTY", "El archivo no contiene filas de datos."));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_EMPTY"))
                .andExpect(jsonPath("$.type").value("/problems/import-file-empty"));
    }

    @Test
    @DisplayName("Parser: límite de filas excedido responde 400 IMPORT_ROW_LIMIT_EXCEEDED")
    void import_parserLimiteFilasExcedido_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "toolarge.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.GlobalError("IMPORT_ROW_LIMIT_EXCEEDED", "El archivo supera las 500 filas útiles."));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.type").value("/problems/import-row-limit-exceeded"));
    }

    @Test
    @DisplayName("Parser: error global IMPORT_FILE_TOO_LARGE responde 413")
    void import_parserArchivoDemasiadoGrande_devuelve413() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "toolarge.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.GlobalError("IMPORT_FILE_TOO_LARGE", "El archivo supera el límite de 2 MiB."));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_TOO_LARGE"));
    }

    @Test
    @DisplayName("Parser: ValidationFailed responde 400 IMPORT_VALIDATION_FAILED con lista de errores y conteos")
    void import_parserValidationFailed_devuelve400ConListaErrores() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "errors.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<com.turnoshift.team.infrastructure.excel.ImportRowError> parseErrors = List.of(
                new com.turnoshift.team.infrastructure.excel.ImportRowError(2, "codigo", "CODE_INVALID_FORMAT", "Formato de código inválido"),
                new com.turnoshift.team.infrastructure.excel.ImportRowError(3, "nombre", "DISPLAY_NAME_REQUIRED", "El nombre es obligatorio")
        );
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.ValidationFailed(parseErrors, 2, false));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.type").value("/problems/import-validation-failed"))
                .andExpect(jsonPath("$.totalErrorsCount").value(2))
                .andExpect(jsonPath("$.hasMoreErrors").value(false))
                .andExpect(jsonPath("$.errors[0].row").value(2))
                .andExpect(jsonPath("$.errors[0].column").value("codigo"))
                .andExpect(jsonPath("$.errors[0].code").value("CODE_INVALID_FORMAT"))
                .andExpect(jsonPath("$.errors[1].row").value(3))
                .andExpect(jsonPath("$.errors[1].column").value("nombre"))
                .andExpect(jsonPath("$.errors[1].code").value("DISPLAY_NAME_REQUIRED"));
    }

    // =========================================================================
    // 4. POST /api/v1/employees/import — Ejecución Exitosa, Replay e Idempotencia
    // =========================================================================

    @Test
    @DisplayName("Importación exitosa con Proceed: 201 Created con importedCount, sin Idempotency-Replayed")
    @SuppressWarnings("unchecked")
    void import_exito_proceedDevuelve201() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(
                new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"),
                new ParsedEmployeeRow(3, "EMP-02", "Carlos Mora", "MED")
        );
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Proceed<>(new ImportBatchResult(2)));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.importedCount").value(2));

        ArgumentCaptor<BusinessIdempotentCommand> opCaptor = ArgumentCaptor.forClass(BusinessIdempotentCommand.class);
        verify(executor).execute(opCaptor.capture(), any(Supplier.class));

        BusinessIdempotentCommand<?> op = opCaptor.getValue();
        assertThat(op.organizationId()).isEqualTo(orgId);
        assertThat(op.actorUserId()).isEqualTo(userId);
        assertThat(op.idempotencyKey()).isEqualTo(idemKey);
        assertThat(op.method()).isEqualTo("POST");
        assertThat(op.path()).isEqualTo("/api/v1/employees/import");
        assertThat(op.schemaVersion()).isEqualTo("1.0");
        assertThat(op.canonicalPayload()).isEqualTo("6:EMP-01;9:Ana Gomez;3:ENF;6:EMP-02;11:Carlos Mora;3:MED;");
    }

    @Test
    @DisplayName("Importación replay: 201 Created con importedCount y cabecera Idempotency-Replayed: true")
    @SuppressWarnings("unchecked")
    void import_replay_devuelve201ConHeader() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Replay<>(new ImportBatchResult(1)));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.importedCount").value(1));
    }

    @Test
    @DisplayName("Clave reutilizada: 409 IDEMPOTENCY_KEY_REUSED")
    @SuppressWarnings("unchecked")
    void import_claveReutilizada_devuelve409() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.KeyReused<>());

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    @DisplayName("Clave expirada: 409 IDEMPOTENCY_KEY_EXPIRED")
    @SuppressWarnings("unchecked")
    void import_claveExpirada_devuelve409() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Expired<>());

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_EXPIRED"));
    }

    // =========================================================================
    // 5. POST /api/v1/employees/import — Manejo de Excepciones del Caso de Uso
    // =========================================================================

    @Test
    @DisplayName("Caso de uso lanza ImportValidationException: 400 IMPORT_VALIDATION_FAILED con lista de errores")
    @SuppressWarnings("unchecked")
    void import_casoDeUsoValidationException_devuelve400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        List<com.turnoshift.team.domain.ImportRowError> domainErrors = List.of(
                new com.turnoshift.team.domain.ImportRowError(2, "codigo_puesto", "POSITION_NOT_FOUND", "El puesto de trabajo especificado no existe en la organización.")
        );
        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenThrow(new ImportValidationException(domainErrors, 1, false));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IMPORT_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.totalErrorsCount").value(1))
                .andExpect(jsonPath("$.errors[0].row").value(2))
                .andExpect(jsonPath("$.errors[0].column").value("codigo_puesto"))
                .andExpect(jsonPath("$.errors[0].code").value("POSITION_NOT_FOUND"));
    }

    @Test
    @DisplayName("Caso de uso lanza NoActiveSiteException: 409 NO_ACTIVE_SITE")
    @SuppressWarnings("unchecked")
    void import_casoDeUsoNoActiveSiteException_devuelve409() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenThrow(new NoActiveSiteException(orgId));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("NO_ACTIVE_SITE"));
    }

    @Test
    @DisplayName("Caso de uso lanza EmployeeLicenseLimitExceededException: 409 EMPLOYEE_LICENSE_LIMIT_REACHED")
    @SuppressWarnings("unchecked")
    void import_casoDeUsoLicenseLimitExceededException_devuelve409() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenThrow(new EmployeeLicenseLimitExceededException(orgId, 5));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("EMPLOYEE_LICENSE_LIMIT_REACHED"));
    }

    // =========================================================================
    // 6. Errores de Infraestructura / Persistencia: 503 SERVICE_UNAVAILABLE
    // =========================================================================

    @Test
    @DisplayName("EmployeeDataAccessException responde 503 SERVICE_UNAVAILABLE")
    @SuppressWarnings("unchecked")
    void import_employeeDataAccessException_devuelve503() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenThrow(new EmployeeDataAccessException(new RuntimeException("Error JDBC")));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("BusinessIdempotencyDataAccessException responde 503 SERVICE_UNAVAILABLE")
    @SuppressWarnings("unchecked")
    void import_businessIdempotencyDataAccessException_devuelve503() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ok.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});
        List<ParsedEmployeeRow> rows = List.of(new ParsedEmployeeRow(2, "EMP-01", "Ana Gomez", "ENF"));
        when(employeeExcelParser.parse(any(InputStream.class)))
                .thenReturn(new ExcelParseResult.Success(rows));

        when(executor.execute(any(BusinessIdempotentCommand.class), any(Supplier.class)))
                .thenThrow(new BusinessIdempotencyDataAccessException(new RuntimeException("Fallo en api_operations")));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .header("Idempotency-Key", idemKey.toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }
}
