package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import com.turnoshift.team.infrastructure.excel.EmployeeExcelParser;
import jakarta.servlet.http.Cookie;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: EmployeeImportController — Integración HTTP Real con SQL Server, Multipart e Idempotencia")
class EmployeeImportControllerIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    @DynamicPropertySource
    static void configurarDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL_SERVER::getJdbcUrl);
        registry.add("spring.datasource.username", SQL_SERVER::getUsername);
        registry.add("spring.datasource.password", SQL_SERVER::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
        registry.add("server.servlet.session.cookie.secure", () -> "false");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Argon2PasswordService passwordService;

    private record UserSession(
            UUID orgId,
            String orgCode,
            UUID userId,
            String email,
            Cookie sessionCookie,
            String csrfToken,
            UUID siteId,
            UUID positionId,
            String positionCode
    ) {}

    private record OperatorSession(
            UUID operatorId,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private record RealHttpAdminSession(
            HttpClient client,
            UserSession userSession
    ) {}

    // =========================================================================
    // Helpers de Creación de Usuarios y Autenticación Real
    // =========================================================================

    private UserSession createAndLoginUser(String role) throws Exception {
        return createAndLoginUserWithLimits(role, 20);
    }

    private UserSession createAndLoginUserWithLimits(String role, int maxEmployees) throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;

        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test Import', 'ACTIVA', 'America/Bogota', ?, 1)
                """, orgId, orgCode, maxEmployees);

        UUID siteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Principal', 1)
                """, siteId, orgId, "SEDE-" + suffix);

        UUID positionId = UUID.randomUUID();
        String positionCode = "POS-" + suffix;
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto General', 1)
                """, positionId, orgId, positionCode);

        UUID userId = UUID.randomUUID();
        String email = "user." + suffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version)
                VALUES (?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role);

        // 1. Obtener CSRF inicial
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        // 2. Login real
        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(orgCode, email, plainPassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(initialCookie)
                        .header("X-CSRF-TOKEN", initialCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        Cookie authCookie = loginResult.getResponse().getCookie("TSESSIONID");
        Cookie cookieToUse = authCookie != null ? authCookie : initialCookie;

        // 3. Obtener CSRF autenticado
        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, userId, email, cookieToUse, authCsrf, siteId, positionId, positionCode);
    }

    private OperatorSession createAndLoginOperator() throws Exception {
        UUID opId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String email = "op." + suffix.toLowerCase(Locale.ROOT) + "@turnoshift.example";
        String plainPassword = "OpPasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO platform_operators (id, email, normalized_email, display_name, password_hash, is_active, auth_version)
                VALUES (?, ?, ?, 'Operador Test', ?, 1, 1)
                """, opId, email, email.toLowerCase(Locale.ROOT), passwordHash);

        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        String loginJson = """
                {
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(email, plainPassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/operator/auth/login")
                        .cookie(initialCookie)
                        .header("X-CSRF-TOKEN", initialCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        Cookie authCookie = loginResult.getResponse().getCookie("TSESSIONID");
        Cookie cookieToUse = authCookie != null ? authCookie : initialCookie;

        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new OperatorSession(opId, cookieToUse, authCsrf);
    }

    private RealHttpAdminSession createAndLoginAdminWithHttpClient() throws Exception {
        UserSession userSession = createAndLoginUser("ADMINISTRADOR");

        CookieManager cookieManager = new CookieManager();
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .build();

        // 1. Obtener CSRF inicial
        HttpRequest csrfReq1 = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/csrf"))
                .GET()
                .build();
        HttpResponse<String> csrfResp1 = client.send(csrfReq1, HttpResponse.BodyHandlers.ofString());
        String initialCsrf = objectMapper.readTree(csrfResp1.body()).get("token").asString();

        // 2. Login
        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "PasswordSegura2026!"
                }
                """.formatted(userSession.orgCode(), userSession.email());

        HttpRequest loginReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-CSRF-TOKEN", initialCsrf)
                .POST(HttpRequest.BodyPublishers.ofString(loginJson))
                .build();
        HttpResponse<String> loginResp = client.send(loginReq, HttpResponse.BodyHandlers.ofString());
        assertThat(loginResp.statusCode()).isEqualTo(200);

        // 3. Obtener CSRF autenticado
        HttpRequest csrfReq2 = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/csrf"))
                .GET()
                .build();
        HttpResponse<String> csrfResp2 = client.send(csrfReq2, HttpResponse.BodyHandlers.ofString());
        String authCsrf = objectMapper.readTree(csrfResp2.body()).get("token").asString();

        UserSession updated = new UserSession(
                userSession.orgId(),
                userSession.orgCode(),
                userSession.userId(),
                userSession.email(),
                null,
                authCsrf,
                userSession.siteId(),
                userSession.positionId(),
                userSession.positionCode()
        );

        return new RealHttpAdminSession(client, updated);
    }

    // =========================================================================
    // Helpers para Creación de Archivos Excel en Memoria
    // =========================================================================

    private byte[] createExcel(String creator, String[]... rows) throws IOException {
        return createExcelBytes(List.of(rows), creator);
    }

    private byte[] createExcelBytes(List<String[]> dataRows, String creator) throws IOException {
        try (Workbook wb = new XSSFWorkbook()) {
            if (creator != null && wb instanceof XSSFWorkbook xwb) {
                xwb.getProperties().getCoreProperties().setCreator(creator);
            }
            Sheet sheet = wb.createSheet("Colaboradores");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("codigo");
            header.createCell(1).setCellValue("nombre");
            header.createCell(2).setCellValue("codigo_puesto");

            for (int i = 0; i < dataRows.size(); i++) {
                Row r = sheet.createRow(i + 1);
                String[] rowValues = dataRows.get(i);
                for (int j = 0; j < rowValues.length; j++) {
                    Cell cell = r.createCell(j);
                    cell.setCellValue(rowValues[j]);
                }
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private HttpResponse<String> sendRealMultipart(
            HttpClient client,
            String url,
            String idempotencyKey,
            String csrfToken,
            String partName,
            String filename,
            String partContentType,
            byte[] fileBytes
    ) throws Exception {
        String boundary = "TurnoShiftBoundary" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        if (partName != null) {
            String header = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + partName + "\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: " + partContentType + "\r\n\r\n";
            baos.write(header.getBytes(StandardCharsets.UTF_8));
            if (fileBytes != null && fileBytes.length > 0) {
                baos.write(fileBytes);
            }
            baos.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }

        String footer = "--" + boundary + "--\r\n";
        baos.write(footer.getBytes(StandardCharsets.UTF_8));

        byte[] requestBody = baos.toByteArray();

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary);

        if (idempotencyKey != null) {
            requestBuilder.header("Idempotency-Key", idempotencyKey);
        }
        if (csrfToken != null) {
            requestBuilder.header("X-CSRF-TOKEN", csrfToken);
        }

        HttpRequest request = requestBuilder
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBody))
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    // =========================================================================
    // 1. Seguridad y RBAC con SecurityConfig Real
    // =========================================================================

    @Test
    @DisplayName("Seguridad: ADMINISTRADOR descarga plantilla (200 OK con Content-Type y Cache-Control)")
    void seguridad_administradorDescargaPlantilla() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        mockMvc.perform(get("/api/v1/employees/import/template")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"plantilla-colaboradores.xlsx\""))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    @DisplayName("Seguridad: SUPERVISOR NO puede descargar plantilla (403 ACCESS_DENIED, no absorbido por /employees/**)")
    void seguridad_supervisorNoPuedeDescargarPlantilla() throws Exception {
        UserSession supervisor = createAndLoginUser("SUPERVISOR");

        mockMvc.perform(get("/api/v1/employees/import/template")
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Seguridad: COLABORADOR NO puede descargar plantilla (403 ACCESS_DENIED)")
    void seguridad_colaboradorNoPuedeDescargarPlantilla() throws Exception {
        UserSession colab = createAndLoginUser("COLABORADOR");

        mockMvc.perform(get("/api/v1/employees/import/template")
                        .cookie(colab.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Seguridad: Operador de plataforma NO puede descargar plantilla (403 ACCESS_DENIED)")
    void seguridad_operadorNoPuedeDescargarPlantilla() throws Exception {
        OperatorSession op = createAndLoginOperator();

        mockMvc.perform(get("/api/v1/employees/import/template")
                        .cookie(op.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Seguridad: Sesión ausente en descarga de plantilla (401 SESSION_REQUIRED)")
    void seguridad_sinSesionDescargaPlantilla_devuelve401() throws Exception {
        mockMvc.perform(get("/api/v1/employees/import/template"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("Seguridad: SUPERVISOR y COLABORADOR NO pueden importar (403 ACCESS_DENIED)")
    void seguridad_supervisorYColaboradorNoPuedenImportar() throws Exception {
        UserSession supervisor = createAndLoginUser("SUPERVISOR");
        UserSession colab = createAndLoginUser("COLABORADOR");

        byte[] bytes = createExcel(null, new String[]{"EMP-01", "Ana Gomez", supervisor.positionCode()});
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(colab.sessionCookie())
                        .header("X-CSRF-TOKEN", colab.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Seguridad: Operador de plataforma NO puede importar (403 ACCESS_DENIED)")
    void seguridad_operadorNoPuedeImportar() throws Exception {
        OperatorSession op = createAndLoginOperator();

        byte[] bytes = createExcel(null, new String[]{"EMP-01", "Ana Gomez", "POS-01"});
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(op.sessionCookie())
                        .header("X-CSRF-TOKEN", op.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Seguridad: Sesión ausente en importación (401 SESSION_REQUIRED)")
    void seguridad_sinSesionImportar_devuelve401() throws Exception {
        byte[] bytes = createExcel(null, new String[]{"EMP-01", "Ana Gomez", "POS-01"});
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .with(csrf())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("Seguridad: CSRF ausente o inválido en importación (403 CSRF_INVALID)")
    void seguridad_csrfAusenteOInvalido_devuelve403() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        byte[] bytes = createExcel(null, new String[]{"EMP-01", "Ana Gomez", admin.positionCode()});
        MockMultipartFile file = new MockMultipartFile("file", "test.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        // Sin header CSRF
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        // Header CSRF con valor falso
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", "token-invalido-o-expirado")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    // =========================================================================
    // 2. Flujo Completo: Descarga -> Edición -> Importación Real con SQL Server
    // =========================================================================

    @Test
    @DisplayName("Flujo completo: descarga plantilla oficial, la completa e importa exitosamente en base de datos")
    void flujoCompleto_descargaEdicionEImportacion() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        // 1. Descargar plantilla oficial por HTTP
        MvcResult templateResult = mockMvc.perform(get("/api/v1/employees/import/template")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andReturn();

        byte[] templateBytes = templateResult.getResponse().getContentAsByteArray();
        assertThat(templateBytes).isNotEmpty();

        // 2. Abrir la plantilla descargada con Apache POI y verificar sus propiedades
        byte[] filledExcelBytes;
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(templateBytes))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getSheetName()).isEqualTo("Colaboradores");
            assertThat(sheet.getLastRowNum()).isEqualTo(0);

            Row h = sheet.getRow(0);
            assertThat(h.getCell(0).getStringCellValue()).isEqualTo("codigo");
            assertThat(h.getCell(1).getStringCellValue()).isEqualTo("nombre");
            assertThat(h.getCell(2).getStringCellValue()).isEqualTo("codigo_puesto");
            assertThat(h.getCell(0).getCellStyle().getDataFormatString()).isEqualTo("@");

            // 3. Completar con 2 colaboradores válidos asignados al puesto real en BD
            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("EMP-101");
            r1.createCell(1).setCellValue("Carlos Gomez");
            r1.createCell(2).setCellValue(admin.positionCode());

            Row r2 = sheet.createRow(2);
            r2.createCell(0).setCellValue("EMP-102");
            r2.createCell(1).setCellValue("Diana Morales");
            r2.createCell(2).setCellValue(admin.positionCode());

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            wb.write(baos);
            filledExcelBytes = baos.toByteArray();
        }

        // 4. Enviar a POST /api/v1/employees/import
        UUID key = UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "plantilla-completada.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", filledExcelBytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.importedCount").value(2));

        // 5. Verificar estado real de la base de datos SQL Server
        Integer empCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code IN ('EMP-101', 'EMP-102')",
                Integer.class, admin.orgId());
        assertThat(empCount).isEqualTo(2);

        // Verificar que fueron asignados a la sede activa única
        List<UUID> siteIds = jdbc.queryForList(
                "SELECT site_id FROM employees WHERE organization_id = ? AND code IN ('EMP-101', 'EMP-102')",
                UUID.class, admin.orgId());
        assertThat(siteIds).containsOnly(admin.siteId());

        // Verificar que el response_body en api_operations sólo contiene {"importedCount":2}
        String responseBody = jdbc.queryForObject(
                "SELECT response_body FROM api_operations WHERE organization_id = ? AND idempotency_key = ?",
                String.class, admin.orgId(), key);
        JsonNode json = objectMapper.readTree(responseBody);
        assertThat(json.has("importedCount")).isTrue();
        assertThat(json.get("importedCount").asInt()).isEqualTo(2);
        assertThat(responseBody).doesNotContain("Carlos Gomez");
        assertThat(responseBody).doesNotContain("EMP-101");
    }

    // =========================================================================
    // 3. Idempotencia Persistida y Aislamiento Multi-Tenant
    // =========================================================================

    @Test
    @DisplayName("Idempotencia: Replay exacto con misma clave no inserta nuevas filas y retorna Idempotency-Replayed: true")
    void idempotencia_replayNoInsertaFilasDuplicadas() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        byte[] bytes = createExcelBytes(List.of(
                new String[]{"EMP-201", "Beatriz Soto", admin.positionCode()},
                new String[]{"EMP-202", "Daniel Rios", admin.positionCode()}
        ), null);

        MockMultipartFile file = new MockMultipartFile("file", "lote.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        // Intento 1: Creación 201 Created
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.importedCount").value(2));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?", Integer.class, admin.orgId())).isEqualTo(2);

        // Intento 2: Replay con misma clave y mismo archivo
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.importedCount").value(2));

        // Comprobar que en SQL Server sigue habiendo exactamente 2 filas
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?", Integer.class, admin.orgId())).isEqualTo(2);
    }

    @Test
    @DisplayName("Idempotencia: Mismo contenido guardado en otro .xlsx con metadatos OOXML distintos genera mismo replay")
    void idempotencia_mismoContenidoDistintoArchivo_generaReplay() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        // Archivo 1 con autor "TurnoShift Generator"
        byte[] bytes1 = createExcel("TurnoShift Generator", new String[]{"EMP-301", "Esteban Quito", admin.positionCode()});
        // Archivo 2 con autor "LibreOffice Writer" (metadatos y bytes ZIP diferentes)
        byte[] bytes2 = createExcel("LibreOffice Writer", new String[]{"EMP-301", "Esteban Quito", admin.positionCode()});

        assertThat(bytes1).isNotEqualTo(bytes2);

        MockMultipartFile file1 = new MockMultipartFile("file", "archivo1.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes1);
        MockMultipartFile file2 = new MockMultipartFile("file", "archivo2.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes2);

        // Intento 1 con file1
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file1)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.importedCount").value(1));

        // Intento 2 con file2 y la misma clave (mismas filas lógicas normalizadas)
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file2)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.importedCount").value(1));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?", Integer.class, admin.orgId())).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotencia: Misma clave con contenido diferente responde 409 IDEMPOTENCY_KEY_REUSED")
    void idempotencia_mismaClaveDistintoContenido_responde409() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        byte[] bytes1 = createExcel(null, new String[]{"EMP-401", "Fabio Lopez", admin.positionCode()});
        byte[] bytes2 = createExcel(null, new String[]{"EMP-402", "Gloria Paz", admin.positionCode()});

        MockMultipartFile file1 = new MockMultipartFile("file", "f1.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes1);
        MockMultipartFile file2 = new MockMultipartFile("file", "f2.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes2);

        // Intento 1 con EMP-401
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file1)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.importedCount").value(1));

        // Intento 2 con misma clave pero EMP-402
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file2)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // EMP-402 no fue insertado
        Integer count402 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code = 'EMP-402'",
                Integer.class, admin.orgId());
        assertThat(count402).isEqualTo(0);
    }

    @Test
    @DisplayName("Idempotencia: Peticiones concurrentes idénticas solo persisten una importación sin duplicados")
    void idempotencia_peticionesConcurrentesIdenticas_unaSolaPersistencia() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        byte[] bytes = createExcelBytes(List.of(
                new String[]{"EMP-501", "Hector Nunez", admin.positionCode()},
                new String[]{"EMP-502", "Ines Ortiz", admin.positionCode()}
        ), null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<MvcResult> call = () -> {
                MockMultipartFile file = new MockMultipartFile("file", "concurrente.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
                return mockMvc.perform(multipart("/api/v1/employees/import")
                                .file(file)
                                .cookie(admin.sessionCookie())
                                .header("X-CSRF-TOKEN", admin.csrfToken())
                                .header("Idempotency-Key", key.toString()))
                        .andReturn();
            };

            Future<MvcResult> f1 = pool.submit(call);
            Future<MvcResult> f2 = pool.submit(call);

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);

            // Ambos hilos deben terminar con 201 Created
            assertThat(r1.getResponse().getStatus()).isEqualTo(201);
            assertThat(r2.getResponse().getStatus()).isEqualTo(201);

            // Exactamente una es Proceed y la otra Replay (o ambas exitosas con replay)
            boolean r1Replay = "true".equals(r1.getResponse().getHeader("Idempotency-Replayed"));
            boolean r2Replay = "true".equals(r2.getResponse().getHeader("Idempotency-Replayed"));
            assertThat(r1Replay || r2Replay).isTrue();

            // En la base de datos debe haber exactamente 2 colaboradores
            Integer totalEmp = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code IN ('EMP-501', 'EMP-502')",
                    Integer.class, admin.orgId());
            assertThat(totalEmp).isEqualTo(2);

            // En api_operations debe haber exactamente 1 registro
            Integer opCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM api_operations WHERE organization_id = ? AND idempotency_key = ?",
                    Integer.class, admin.orgId(), key);
            assertThat(opCount).isEqualTo(1);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    @DisplayName("Idempotencia: Error de negocio provoca rollback total y cero registros espurios en api_operations")
    void idempotencia_errorNegocio_rollbackTotalYSinRegistroEspurio() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        // Fila 1 tiene puesto válido; Fila 2 tiene puesto inexistente
        byte[] bytes = createExcelBytes(List.of(
                new String[]{"EMP-601", "Julia Perez", admin.positionCode()},
                new String[]{"EMP-602", "Kevin Ramos", "POS-INEXISTENTE"}
        ), null);

        MockMultipartFile file = new MockMultipartFile("file", "fallo.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_VALIDATION_FAILED"));

        // Rollback atómico: ni EMP-601 ni EMP-602 deben existir en la base de datos
        Integer empCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code IN ('EMP-601', 'EMP-602')",
                Integer.class, admin.orgId());
        assertThat(empCount).isEqualTo(0);

        // Cero operaciones registradas como COMPLETED en api_operations
        Integer opCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM api_operations WHERE organization_id = ? AND idempotency_key = ?",
                Integer.class, admin.orgId(), key);
        assertThat(opCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Aislamiento Multi-Tenant: Otra organización puede usar la misma Idempotency-Key sin colisión")
    void aislamientoMultiTenant_otraOrgPuedeUsarMismaClave() throws Exception {
        UserSession orgA = createAndLoginUser("ADMINISTRADOR");
        UserSession orgB = createAndLoginUser("ADMINISTRADOR");
        UUID key = UUID.randomUUID();

        byte[] bytesA = createExcel(null, new String[]{"EMP-A01", "Persona Org A", orgA.positionCode()});
        byte[] bytesB = createExcel(null, new String[]{"EMP-B01", "Persona Org B", orgB.positionCode()});

        MockMultipartFile fileA = new MockMultipartFile("file", "orga.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytesA);
        MockMultipartFile fileB = new MockMultipartFile("file", "orgb.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytesB);

        // Org A importa con key
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(fileA)
                        .cookie(orgA.sessionCookie())
                        .header("X-CSRF-TOKEN", orgA.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.importedCount").value(1));

        // Org B usa exactamente la MISMA key
        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(fileB)
                        .cookie(orgB.sessionCookie())
                        .header("X-CSRF-TOKEN", orgB.csrfToken())
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.importedCount").value(1));

        // Verificar aislamiento de datos
        Integer countA = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code = 'EMP-A01'", Integer.class, orgA.orgId());
        Integer countB = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND code = 'EMP-B01'", Integer.class, orgB.orgId());
        assertThat(countA).isEqualTo(1);
        assertThat(countB).isEqualTo(1);
    }

    // =========================================================================
    // 4. Validación de Límites de Licencia, Sede y Truncamiento de Errores
    // =========================================================================

    @Test
    @DisplayName("Validación: Cupo de licencias excedido responde 409 EMPLOYEE_LICENSE_LIMIT_REACHED")
    void validacion_cupoLicenciasExcedido_devuelve409() throws Exception {
        // Organización con cupo máximo de 2 colaboradores
        UserSession admin = createAndLoginUserWithLimits("ADMINISTRADOR", 2);

        // Archivo con 3 colaboradores
        byte[] bytes = createExcelBytes(List.of(
                new String[]{"EMP-701", "Colaborador Uno", admin.positionCode()},
                new String[]{"EMP-702", "Colaborador Dos", admin.positionCode()},
                new String[]{"EMP-703", "Colaborador Tres", admin.positionCode()}
        ), null);

        MockMultipartFile file = new MockMultipartFile("file", "lote.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("EMPLOYEE_LICENSE_LIMIT_REACHED"));

        // Ningún colaborador fue insertado
        Integer empCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?", Integer.class, admin.orgId());
        assertThat(empCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Validación: Sin sede activa responde 409 NO_ACTIVE_SITE")
    void validacion_sinSedeActiva_devuelve409() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        // Desactivar la sede única activa
        jdbc.update("UPDATE sites SET is_active = 0 WHERE id = ?", admin.siteId());

        byte[] bytes = createExcel(null, new String[]{"EMP-801", "Lorena Velez", admin.positionCode()});
        MockMultipartFile file = new MockMultipartFile("file", "lote.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("NO_ACTIVE_SITE"));
    }

    @Test
    @DisplayName("Validación: Archivo con más de 50 errores trunca lista a 50 y marca hasMoreErrors: true")
    void validacion_masDe50Errores_truncaA50() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        // 55 filas con código inválido (longitud 1)
        List<String[]> invalidRows = new ArrayList<>();
        for (int i = 1; i <= 55; i++) {
            invalidRows.add(new String[]{"X", "Nombre Valido", admin.positionCode()});
        }

        byte[] bytes = createExcelBytes(invalidRows, null);
        MockMultipartFile file = new MockMultipartFile("file", "errores.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        mockMvc.perform(multipart("/api/v1/employees/import")
                        .file(file)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.totalErrorsCount").value(55))
                .andExpect(jsonPath("$.hasMoreErrors").value(true))
                .andExpect(jsonPath("$.errors.length()").value(50));
    }

    // =========================================================================
    // 5. Multipart Real con Servidor Embebido (TCP Socket) y Cliente HTTP Real
    // =========================================================================

    @Test
    @DisplayName("Multipart real (Socket TCP): Archivo mayor a 2 MiB responde 413 IMPORT_FILE_TOO_LARGE")
    void multipartReal_archivoMayorA2MiB_responde413() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        // Carga de archivo de 2.2 MiB (> 2,097,152 bytes)
        byte[] largeBytes = new byte[EmployeeExcelParser.MAX_FILE_SIZE_BYTES + 100_000];

        HttpResponse<String> response = sendRealMultipart(
                session.client(),
                "http://localhost:" + port + "/api/v1/employees/import",
                UUID.randomUUID().toString(),
                session.userSession().csrfToken(),
                "file",
                "too-large.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                largeBytes
        );

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("IMPORT_FILE_TOO_LARGE");
    }

    @Test
    @DisplayName("Multipart real (Socket TCP): Petición mayor al límite de 5 MiB responde 413 IMPORT_FILE_TOO_LARGE")
    void multipartReal_peticionMayorA5MiB_responde413() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        // Petición reproducible y acotada: 5.2 MiB (> 5,242,880 bytes de max-request-size y <= 7 MiB de max-swallow-size)
        byte[] hugeBytes = new byte[5 * 1024 * 1024 + 200_000];

        HttpResponse<String> response = sendRealMultipart(
                session.client(),
                "http://localhost:" + port + "/api/v1/employees/import",
                UUID.randomUUID().toString(),
                session.userSession().csrfToken(),
                "file",
                "huge.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                hugeBytes
        );

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(json.get("type").asString()).isEqualTo("/problems/import-file-too-large");
        assertThat(json.get("status").asInt()).isEqualTo(413);
    }

    @Test
    @DisplayName("Multipart real (Socket TCP): Parte 'file' ausente responde 400 IMPORT_FILE_REQUIRED")
    void multipartReal_parteFileAusente_responde400() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        HttpResponse<String> response = sendRealMultipart(
                session.client(),
                "http://localhost:" + port + "/api/v1/employees/import",
                UUID.randomUUID().toString(),
                session.userSession().csrfToken(),
                "otra_parte",
                "datos.txt",
                "text/plain",
                new byte[]{1, 2, 3}
        );

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("IMPORT_FILE_REQUIRED");
    }

    @Test
    @DisplayName("Multipart real (Socket TCP): Parte 'file' vacía (0 bytes) responde 400 IMPORT_FILE_REQUIRED")
    void multipartReal_parteFileVacia_responde400() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        HttpResponse<String> response = sendRealMultipart(
                session.client(),
                "http://localhost:" + port + "/api/v1/employees/import",
                UUID.randomUUID().toString(),
                session.userSession().csrfToken(),
                "file",
                "vacio.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[0]
        );

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("IMPORT_FILE_REQUIRED");
    }

    @Test
    @DisplayName("Multipart real (Socket TCP): Content-Type incompatible responde 415 UNSUPPORTED_MEDIA_TYPE")
    void multipartReal_contentTypeIncompatible_responde415() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/employees/import"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("X-CSRF-TOKEN", session.userSession().csrfToken())
                .POST(HttpRequest.BodyPublishers.ofString("{\"data\":\"invalido\"}"))
                .build();

        HttpResponse<String> response = session.client().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(415);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(json.get("type").asString()).isEqualTo("/problems/unsupported-media-type");
        assertThat(json.get("detail").asString()).contains("multipart/form-data");
    }

    @Test
    @DisplayName("Regresión (MockMvc): Endpoint JSON (/api/v1/auth/login) con Content-Type incorrecto responde 415 sin atribuir multipart")
    void regresionMockMvc_endpointJsonContentTypeIncorrecto_responde415SinAtribuirMultipart() throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        String csrfToken = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();
        Cookie csrfCookie = csrfResult.getResponse().getCookie("TSESSIONID");

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrfCookie)
                        .header("X-CSRF-TOKEN", csrfToken)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("datos=texto"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.type").value("/problems/unsupported-media-type"))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("detail").asString()).contains("application/json");
        assertThat(json.get("detail").asString()).doesNotContain("multipart/form-data");
    }

    @Test
    @DisplayName("Regresión (Socket TCP real): Endpoint JSON (/api/v1/auth/login) con Content-Type incorrecto responde 415 sin atribuir multipart")
    void regresionSocketReal_endpointJsonContentTypeIncorrecto_responde415SinAtribuirMultipart() throws Exception {
        CookieManager cookieManager = new CookieManager();
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .build();

        HttpRequest csrfReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/csrf"))
                .GET()
                .build();
        HttpResponse<String> csrfResp = client.send(csrfReq, HttpResponse.BodyHandlers.ofString());
        String csrfToken = objectMapper.readTree(csrfResp.body()).get("token").asString();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "text/plain")
                .header("X-CSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString("datos=texto"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(415);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(json.get("type").asString()).isEqualTo("/problems/unsupported-media-type");
        assertThat(json.get("detail").asString()).contains("application/json");
        assertThat(json.get("detail").asString()).doesNotContain("multipart/form-data");
    }

    @Test
    @DisplayName("Multipart real (Socket TCP): Archivo corrupto responde 400 IMPORT_FILE_INVALID_FORMAT")
    void multipartReal_archivoCorrupto_responde400() throws Exception {
        RealHttpAdminSession session = createAndLoginAdminWithHttpClient();

        byte[] garbage = "ESTO NO ES UN ARCHIVO ZIP NI OOXML VALIDO".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = sendRealMultipart(
                session.client(),
                "http://localhost:" + port + "/api/v1/employees/import",
                UUID.randomUUID().toString(),
                session.userSession().csrfToken(),
                "file",
                "corrupto.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                garbage
        );

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("code").asString()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
    }
}
