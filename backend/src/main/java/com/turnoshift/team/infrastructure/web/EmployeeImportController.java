package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotencyDataAccessException;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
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
import jakarta.servlet.http.HttpServletRequest;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador HTTP para la importación masiva de colaboradores desde Excel y descarga de plantilla.
 *
 * <p>Invariantes de seguridad y arquitectura:
 * <ul>
 *   <li>Exclusivo para usuarios con rol {@code ADMINISTRADOR}.</li>
 *   <li>Usa los mecanismos de seguridad existentes (Spring Security y filtro CSRF), sin validaciones paralelas.</li>
 *   <li>Derivación de organización y usuario exclusivamente desde la sesión autenticada.</li>
 *   <li>Descarga de plantilla limpia con encabezados exactos y columnas formateadas como texto ("@").</li>
 *   <li>Importación atómica e idempotente coordinada mediante {@link BusinessIdempotentOperationExecutor}.</li>
 *   <li>Participación de {@link ImportEmployeesUseCase} mediante su proxy Spring en la misma transacción.</li>
 *   <li>Si falla la validación o persistencia, la transacción se aborta completamente sin éxito persistido en {@code api_operations}.</li>
 *   <li>Replay determinista devuelve {@code 201 Created} con {@code Idempotency-Replayed: true} sin repetir inserciones.</li>
 *   <li>Límite estricto de 2 MiB por archivo con respuesta 413 RFC 9457 ante excesos.</li>
 *   <li>Cero eco de datos personales en errores y respuestas Problem Details.</li>
 * </ul>
 */
@RestController
public class EmployeeImportController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private static final String EXCEL_MIME_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final EmployeeExcelParser employeeExcelParser;
    private final ImportEmployeesUseCase importEmployeesUseCase;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;

    public EmployeeImportController(
            EmployeeExcelParser employeeExcelParser,
            ImportEmployeesUseCase importEmployeesUseCase,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper
    ) {
        this.employeeExcelParser = Objects.requireNonNull(employeeExcelParser, "employeeExcelParser no puede ser nulo");
        this.importEmployeesUseCase = Objects.requireNonNull(importEmployeesUseCase, "importEmployeesUseCase no puede ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    // =========================================================================
    // 1. GET /api/v1/employees/import/template — Descarga de plantilla limpia
    // =========================================================================

    @GetMapping("/api/v1/employees/import/template")
    @PreAuthorize("hasAuthority('ROLE_ADMINISTRADOR')")
    public ResponseEntity<?> downloadTemplate(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        if (!"ADMINISTRADOR".equalsIgnoreCase(identityOpt.get().role())) {
            return accessDeniedResponse(httpRequest);
        }

        byte[] templateBytes = generateCleanTemplate();

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, EXCEL_MIME_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"plantilla-colaboradores.xlsx\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(templateBytes);
    }

    // =========================================================================
    // 2. POST /api/v1/employees/import — Importación atómica e idempotente
    // =========================================================================

    @PostMapping(value = "/api/v1/employees/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('ROLE_ADMINISTRADOR')")
    public ResponseEntity<?> importEmployees(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestParam(name = "file", required = false) MultipartFile file,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        // 1. Validar presencia y formato de Idempotency-Key
        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return problemResponse(httpRequest, HttpStatus.BAD_REQUEST,
                    "/problems/validation-failed",
                    "Error de validación",
                    "VALIDATION_FAILED",
                    "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        // 2. Validar presencia del archivo multipart
        if (file == null || file.isEmpty()) {
            return problemResponse(httpRequest, HttpStatus.BAD_REQUEST,
                    "/problems/import-file-required",
                    "Archivo de importación requerido",
                    "IMPORT_FILE_REQUIRED",
                    "La parte multipart 'file' está ausente o vacía.");
        }

        // 3. Validar límite estricto de tamaño de archivo (2 MiB) antes del parsing
        if (file.getSize() > EmployeeExcelParser.MAX_FILE_SIZE_BYTES) {
            return problemResponse(httpRequest, HttpStatus.PAYLOAD_TOO_LARGE,
                    "/problems/import-file-too-large",
                    "Archivo demasiado grande",
                    "IMPORT_FILE_TOO_LARGE",
                    "El archivo supera el límite absoluto de 2 MiB.");
        }

        // 4. Parsear y validar sintácticamente el archivo fuera de la transacción de BD
        ExcelParseResult parseResult;
        try (InputStream is = file.getInputStream()) {
            parseResult = employeeExcelParser.parse(is);
        } catch (IOException e) {
            return problemResponse(httpRequest, HttpStatus.BAD_REQUEST,
                    "/problems/import-file-invalid-format",
                    "Formato de archivo inválido",
                    "IMPORT_FILE_INVALID_FORMAT",
                    "No se pudo leer el archivo Excel adjunto.");
        }

        // 5. Manejar resultados del parser de infraestructura
        if (parseResult instanceof ExcelParseResult.GlobalError error) {
            if ("IMPORT_FILE_TOO_LARGE".equals(error.code())) {
                return problemResponse(httpRequest, HttpStatus.PAYLOAD_TOO_LARGE,
                        "/problems/import-file-too-large",
                        "Archivo demasiado grande",
                        "IMPORT_FILE_TOO_LARGE",
                        error.detail());
            }

            String type = switch (error.code()) {
                case "IMPORT_FILE_INVALID_FORMAT" -> "/problems/import-file-invalid-format";
                case "IMPORT_TEMPLATE_STRUCTURE_INVALID" -> "/problems/import-template-structure-invalid";
                case "IMPORT_FILE_EMPTY" -> "/problems/import-file-empty";
                case "IMPORT_ROW_LIMIT_EXCEEDED" -> "/problems/import-row-limit-exceeded";
                default -> "/problems/validation-failed";
            };

            String title = switch (error.code()) {
                case "IMPORT_FILE_INVALID_FORMAT" -> "Formato de archivo inválido";
                case "IMPORT_TEMPLATE_STRUCTURE_INVALID" -> "Estructura de plantilla inválida";
                case "IMPORT_FILE_EMPTY" -> "Archivo sin datos";
                case "IMPORT_ROW_LIMIT_EXCEEDED" -> "Límite de filas excedido";
                default -> "Error de importación";
            };

            return problemResponse(httpRequest, HttpStatus.BAD_REQUEST, type, title, error.code(), error.detail());
        }

        if (parseResult instanceof ExcelParseResult.ValidationFailed vf) {
            List<ImportRowErrorDto> errorDtos = vf.errors().stream()
                    .map(ImportRowErrorDto::fromExcel)
                    .toList();
            return validationFailedDetailResponse(httpRequest, vf.totalErrorsCount(), vf.hasMoreErrors(), errorDtos);
        }

        if (!(parseResult instanceof ExcelParseResult.Success success)) {
            return problemResponse(httpRequest, HttpStatus.INTERNAL_SERVER_ERROR,
                    "/problems/internal-error",
                    "Error interno",
                    "INTERNAL_ERROR",
                    "Resultado de análisis de archivo no reconocido.");
        }

        List<ParsedEmployeeRow> parsedRows = success.rows();

        // 6. Construir huella canónica determinista (Doc 33 §5.1)
        StringBuilder sb = new StringBuilder();
        for (ParsedEmployeeRow row : parsedRows) {
            BusinessFingerprintCalculator.appendField(sb, row.code());
            BusinessFingerprintCalculator.appendField(sb, row.displayName());
            BusinessFingerprintCalculator.appendField(sb, row.positionCode());
        }
        String canonicalPayload = sb.toString();

        // 7. Construir comando desacoplado de aplicación
        List<ImportEmployeesCommand.ImportEmployeeItem> items = parsedRows.stream()
                .map(r -> new ImportEmployeesCommand.ImportEmployeeItem(
                        r.rowNumber(), r.code(), r.displayName(), r.positionCode()))
                .toList();
        ImportEmployeesCommand importCommand = new ImportEmployeesCommand(identity.organizationId(), items);

        // 8. Construir comando idempotente para el executor
        ImportEmployeesIdempotentCommand idempotentCommand = new ImportEmployeesIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                canonicalPayload,
                objectMapper
        );

        // 9. Ejecutar mediante BusinessIdempotentOperationExecutor
        // Las excepciones de la transacción (@Transactional REQUIRED) se propagan fuera
        // del supplier para evitar UnexpectedRollbackException y garantizar rollback íntegro.
        BusinessIdempotencyResult<ImportBatchResult> idempotencyResult;
        try {
            idempotencyResult = executor.execute(
                    idempotentCommand,
                    () -> importEmployeesUseCase.execute(importCommand)
            );
        } catch (ImportValidationException e) {
            List<ImportRowErrorDto> errorDtos = e.errors().stream()
                    .map(ImportRowErrorDto::fromDomain)
                    .toList();
            return validationFailedDetailResponse(httpRequest, e.totalErrorsCount(), e.hasMoreErrors(), errorDtos);
        } catch (NoActiveSiteException e) {
            return problemResponse(httpRequest, HttpStatus.CONFLICT,
                    "/problems/no-active-site",
                    "Sin sede activa",
                    "NO_ACTIVE_SITE",
                    "La organización no cuenta con una sede activa para asignar colaboradores.");
        } catch (EmployeeLicenseLimitExceededException e) {
            return problemResponse(httpRequest, HttpStatus.CONFLICT,
                    "/problems/employee-license-limit-reached",
                    "Límite de empleados alcanzado",
                    "EMPLOYEE_LICENSE_LIMIT_REACHED",
                    "Se ha alcanzado el límite de empleados activos contratados para la organización.");
        }

        // 10. Mapear resultado del ejecutor de idempotencia
        if (idempotencyResult instanceof BusinessIdempotencyResult.Proceed<ImportBatchResult> proceed) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ImportEmployeesResponse.from(proceed.response()));
        }

        if (idempotencyResult instanceof BusinessIdempotencyResult.Replay<ImportBatchResult> replay) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Idempotency-Replayed", "true")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ImportEmployeesResponse.from(replay.response()));
        }

        if (idempotencyResult instanceof BusinessIdempotencyResult.KeyReused) {
            return problemResponse(httpRequest, HttpStatus.CONFLICT,
                    "/problems/idempotency-key-reused",
                    "Clave de idempotencia reutilizada",
                    "IDEMPOTENCY_KEY_REUSED",
                    "La clave de idempotencia ya fue utilizada con otro contenido.");
        }

        if (idempotencyResult instanceof BusinessIdempotencyResult.Expired) {
            return problemResponse(httpRequest, HttpStatus.CONFLICT,
                    "/problems/idempotency-key-expired",
                    "Clave de idempotencia expirada",
                    "IDEMPOTENCY_KEY_EXPIRED",
                    "La clave de idempotencia ha expirado.");
        }

        return problemResponse(httpRequest, HttpStatus.INTERNAL_SERVER_ERROR,
                "/problems/internal-error",
                "Error interno",
                "INTERNAL_ERROR",
                "Resultado de idempotencia no reconocido.");
    }

    // =========================================================================
    // Manejo de excepciones de infraestructura y carga
    // =========================================================================

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> handleMaxUploadSizeExceeded(HttpServletRequest request, MaxUploadSizeExceededException ex) {
        return problemResponse(request, HttpStatus.PAYLOAD_TOO_LARGE,
                "/problems/import-file-too-large",
                "Archivo demasiado grande",
                "IMPORT_FILE_TOO_LARGE",
                "El archivo supera el límite absoluto de 2 MiB.");
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<?> handleHttpMediaTypeNotSupported(HttpServletRequest request, org.springframework.web.HttpMediaTypeNotSupportedException ex) {
        return problemResponse(request, HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "/problems/unsupported-media-type",
                "Tipo de medio no soportado",
                "UNSUPPORTED_MEDIA_TYPE",
                "El tipo de contenido de la petición debe ser multipart/form-data.");
    }

    @ExceptionHandler({EmployeeDataAccessException.class, BusinessIdempotencyDataAccessException.class, DataAccessException.class})
    public ResponseEntity<?> handleDataAccessException(HttpServletRequest request, Exception ex) {
        return problemResponse(request, HttpStatus.SERVICE_UNAVAILABLE,
                "/problems/service-unavailable",
                "Servicio no disponible",
                "SERVICE_UNAVAILABLE",
                "El servicio no está disponible temporalmente. Intente más tarde.");
    }

    // =========================================================================
    // Métodos auxiliares
    // =========================================================================

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = SecurityContextHolder.getContextHolderStrategy().getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private byte[] generateCleanTemplate() {
        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Colaboradores");

            // Fila 1 (índice 0): Encabezados exactos en minúsculas
            Row headerRow = sheet.createRow(0);
            headerRow.createCell(0).setCellValue(EmployeeExcelParser.HEADER_CODE);
            headerRow.createCell(1).setCellValue(EmployeeExcelParser.HEADER_NAME);
            headerRow.createCell(2).setCellValue(EmployeeExcelParser.HEADER_POSITION);

            // Formato de celda texto "@" para las 3 columnas
            DataFormat dataFormat = workbook.createDataFormat();
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(dataFormat.getFormat("@"));

            sheet.setDefaultColumnStyle(0, textStyle);
            sheet.setDefaultColumnStyle(1, textStyle);
            sheet.setDefaultColumnStyle(2, textStyle);

            // Anchos de columna preconfigurados
            sheet.setColumnWidth(0, 20 * 256);
            sheet.setColumnWidth(1, 35 * 256);
            sheet.setColumnWidth(2, 20 * 256);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            workbook.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("Error generando plantilla Excel de colaboradores", e);
        }
    }

    private ResponseEntity<?> sessionRequiredResponse(HttpServletRequest request) {
        return problemResponse(request, HttpStatus.UNAUTHORIZED,
                "/problems/session-required",
                "Sesión requerida",
                "SESSION_REQUIRED",
                "No existe sesión activa. Inicia sesión para continuar.");
    }

    private ResponseEntity<?> accessDeniedResponse(HttpServletRequest request) {
        return problemResponse(request, HttpStatus.FORBIDDEN,
                "/problems/access-denied",
                "Acceso denegado",
                "ACCESS_DENIED",
                "No tienes permisos suficientes para realizar esta acción.");
    }

    private ResponseEntity<?> problemResponse(
            HttpServletRequest request,
            HttpStatus status,
            String type,
            String title,
            String code,
            String detail
    ) {
        ProblemDetailDto body = new ProblemDetailDto(
                type,
                title,
                status.value(),
                detail,
                request.getRequestURI(),
                code,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }

    private ResponseEntity<?> validationFailedDetailResponse(
            HttpServletRequest request,
            int totalErrorsCount,
            boolean hasMoreErrors,
            List<ImportRowErrorDto> errors
    ) {
        ImportValidationProblemDetailDto body = new ImportValidationProblemDetailDto(
                "/problems/import-validation-failed",
                "Error de validación en la importación",
                HttpStatus.BAD_REQUEST.value(),
                "El archivo contiene " + totalErrorsCount + " error(es) en los datos que impiden la importación atómica.",
                request.getRequestURI(),
                "IMPORT_VALIDATION_FAILED",
                UUID.randomUUID().toString(),
                totalErrorsCount,
                hasMoreErrors,
                errors
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
