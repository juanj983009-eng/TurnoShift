package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: API REST de Planificación Semanal y Consulta Personal (I3.1-c)")
class SchedulePlanningHttpIT {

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
            UUID siteId,
            UUID userId,
            UUID employeeId,
            UUID positionId,
            String email,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private UserSession createOrgAndLogin(String role, boolean linkEmployee) throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;

        // 1. Organización
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test', 'ACTIVA', 'America/Bogota', 20, 1)
                """, orgId, orgCode);

        // 2. Sede
        UUID siteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Central', 1)
                """, siteId, orgId, "SITE-" + suffix);

        // 3. Puesto
        UUID positionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Cajero', 1)
                """, positionId, orgId, "POS-" + suffix);

        // 4. Colaborador
        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Colaborador', ?, ?, 1)
                """, employeeId, orgId, "EMP-" + suffix, positionId, siteId);

        // 5. Usuario de login
        UUID userId = UUID.randomUUID();
        String email = "user." + suffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        UUID userEmployeeLink = linkEmployee ? employeeId : null;
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, employee_id)
                VALUES (?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1, ?)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role, userEmployeeLink);

        // 6. Política operativa inicial
        UUID policyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial', SYSUTCDATETIME())
                """, policyId, orgId, userId);
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyId, orgId);

        // 7. CSRF anónimo
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        // 8. Login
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

        // 9. CSRF autenticado
        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, siteId, userId, employeeId, positionId, email, cookieToUse, authCsrf);
    }

    private UserSession loginExistingUser(UserSession existingOrg, UUID existingUserId, String email, String role) throws Exception {
        String plainPassword = "PasswordSegura2026!";

        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(existingOrg.orgCode(), email, plainPassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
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

        return new UserSession(
                existingOrg.orgId(),
                existingOrg.orgCode(),
                existingOrg.siteId(),
                existingUserId,
                existingOrg.employeeId(),
                existingOrg.positionId(),
                email,
                cookieToUse,
                authCsrf
        );
    }

    @Test
    @DisplayName("1. Consulta de semana: inicial vacía, validación de lunes y sesión requerida")
    void testWeeklyScheduleQuery_InitialEmptyAndValidation() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);

        // a. Lunes válido (2026-11-02) -> 200 OK con estado EMPTY
        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", "2026-11-02"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.schedule", nullValue()))
                .andExpect(jsonPath("$.currentPublication", nullValue()))
                .andExpect(jsonPath("$.activeDraft", nullValue()))
                .andExpect(jsonPath("$.isDraftOutdated", is(false)));

        // b. Día inválido (martes 2026-11-03) -> 400 INVALID_SCHEDULE_WEEK_START
        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", "2026-11-03"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_SCHEDULE_WEEK_START")));

        // c. Sin sesión -> 401 SESSION_REQUIRED
        mockMvc.perform(get("/api/v1/schedules/week")
                        .param("weekStart", "2026-11-02"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("SESSION_REQUIRED")));
    }

    @Test
    @DisplayName("2. Ciclo completo de borrador: creación, idempotencia, asignaciones, validación y publicación atómica")
    void testDraftLifecycleAndAtomicPublication() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);
        LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes futuro
        UUID idempotencyKeyCreate = UUID.randomUUID();

        // a. Crear borrador
        String createDraftBody = """
                {
                  "weekStart": "%s",
                  "initializeFromCurrentPublication": false
                }
                """.formatted(weekStart);

        MvcResult createDraftResult = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKeyCreate.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDraftBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/schedule-drafts/")))
                .andExpect(jsonPath("$.status", is("BORRADOR")))
                .andExpect(jsonPath("$.lockVersion", is(0)))
                .andReturn();

        JsonNode draftNode = objectMapper.readTree(createDraftResult.getResponse().getContentAsString());
        String draftId = draftNode.get("id").asString();

        // b. Replay de creación con la misma Idempotency-Key -> 201 Replay
        mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKeyCreate.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDraftBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.id", is(draftId)));

        // c. Consultar detalle de borrador
        mockMvc.perform(get("/api/v1/schedule-drafts/" + draftId)
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(draftId)))
                .andExpect(jsonPath("$.assignments", hasSize(0)));

        // d. Añadir asignación (lunes 08:00 a 16:00 UTC = 480 min)
        UUID idempotencyKeyAdd = UUID.randomUUID();
        String addAssignmentBody = """
                {
                  "employeeId": "%s",
                  "positionId": "%s",
                  "startsAt": "2026-11-09T08:00:00Z",
                  "endsAt": "2026-11-09T16:00:00Z",
                  "expectedDraftLockVersion": 0
                }
                """.formatted(admin.employeeId(), admin.positionId());

        MvcResult addResult = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/assignments")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKeyAdd.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addAssignmentBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lockVersion", is(1)))
                .andExpect(jsonPath("$.assignments", hasSize(1)))
                .andReturn();

        JsonNode addNode = objectMapper.readTree(addResult.getResponse().getContentAsString());
        String assignmentId = addNode.get("assignments").get(0).get("assignmentId").asString();
        String draftAssignmentId = addNode.get("assignments").get(0).get("id").asString();

        // e. Modificar asignación (ajustar a 09:00 a 17:00 UTC)
        UUID idempotencyKeyUpdate = UUID.randomUUID();
        String updateAssignmentBody = """
                {
                  "employeeId": "%s",
                  "positionId": "%s",
                  "startsAt": "2026-11-09T09:00:00Z",
                  "endsAt": "2026-11-09T17:00:00Z",
                  "expectedDraftLockVersion": 1
                }
                """.formatted(admin.employeeId(), admin.positionId());

        mockMvc.perform(put("/api/v1/schedule-drafts/" + draftId + "/assignments/" + draftAssignmentId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKeyUpdate.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateAssignmentBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockVersion", is(2)))
                .andExpect(jsonPath("$.assignments[0].startsAt", is("2026-11-09T09:00:00Z")));

        // f. Validar borrador
        MvcResult valResult = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/validate")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(true)))
                .andExpect(jsonPath("$.blockingErrors", hasSize(0)))
                .andExpect(jsonPath("$.validationFingerprint", notNullValue()))
                .andReturn();

        String validationFingerprint = objectMapper.readTree(valResult.getResponse().getContentAsString())
                .get("validationFingerprint").asString();

        // g. Previsualizar publicación
        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publication-preview")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(true)))
                .andExpect(jsonPath("$.validationFingerprint", is(validationFingerprint)));

        // h. Publicar borrador atómicamente
        UUID idempotencyKeyPublish = UUID.randomUUID();
        String publishBody = """
                {
                  "expectedDraftLockVersion": 2,
                  "validationFingerprint": "%s",
                  "confirmEmptySchedule": false,
                  "acknowledgedWarningFingerprints": [],
                  "reason": "Publicación inicial de semana"
                }
                """.formatted(validationFingerprint);

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publish")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKeyPublish.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(publishBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.publicationNumber", is(1)))
                .andExpect(jsonPath("$.assignmentCount", is(1)));

        // i. Verificar estado del horario semanal post-publicación
        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", weekStart.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule.currentPublicationId", notNullValue()))
                .andExpect(jsonPath("$.currentPublication.publicationNumber", is(1)))
                .andExpect(jsonPath("$.publishedShifts", hasSize(1)))
                .andExpect(jsonPath("$.activeDraft", nullValue()));
    }

    @Test
    @DisplayName("3. Consulta personal de turnos (/api/v1/my/schedule): colaborador vinculado vs sin vínculo")
    void testMyWeeklySchedule_LinkedAndUnlinkedUser() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);
        LocalDate weekStart = LocalDate.of(2026, 11, 16);

        // a. Crear y publicar un borrador con un turno para el colaborador
        String createDraftBody = """
                {
                  "weekStart": "%s",
                  "initializeFromCurrentPublication": false
                }
                """.formatted(weekStart);

        MvcResult createResult = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDraftBody))
                .andExpect(status().isCreated())
                .andReturn();

        String draftId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/assignments")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "2026-11-16T08:00:00Z",
                                  "endsAt": "2026-11-16T16:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(admin.employeeId(), admin.positionId())))
                .andExpect(status().isCreated());

        MvcResult valResult = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/validate")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fingerprint = objectMapper.readTree(valResult.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publish")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false
                                }
                                """.formatted(fingerprint)))
                .andExpect(status().isCreated());

        // b. Crear cuenta de acceso COLABORADOR vinculada al employeeId
        UUID colabUserId = UUID.randomUUID();
        String colabEmail = "colaborador." + UUID.randomUUID().toString().substring(0, 8) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, employee_id)
                VALUES (?, ?, ?, ?, 'Colaborador Vinculado', ?, 'COLABORADOR', 1, 1, ?)
                """, colabUserId, admin.orgId(), colabEmail, colabEmail.toLowerCase(Locale.ROOT), passwordHash, admin.employeeId());

        UserSession colabSession = loginExistingUser(admin, colabUserId, colabEmail, "COLABORADOR");

        // c. Colaborador vinculado consulta su horario personal -> 200 OK
        mockMvc.perform(get("/api/v1/my/schedule")
                        .cookie(colabSession.sessionCookie())
                        .param("weekStart", weekStart.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleStatus", is("PUBLISHED")))
                .andExpect(jsonPath("$.publicationNumber", is(1)))
                .andExpect(jsonPath("$.totalPlannedMinutes", is(480)))
                .andExpect(jsonPath("$.shifts", hasSize(1)))
                .andExpect(jsonPath("$.shifts[0].durationMinutes", is(480)))
                .andExpect(jsonPath("$.shifts[0].positionName", is("Cajero")));

        // d. Colaborador intenta acceder a la API de planificación de administradores -> 403 ACCESS_DENIED
        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(colabSession.sessionCookie())
                        .param("weekStart", weekStart.toString()))
                .andExpect(status().isForbidden());

        // e. Usuario sin colaborador vinculado intenta consultar /my/schedule -> 403 EMPLOYEE_LINK_REQUIRED
        mockMvc.perform(get("/api/v1/my/schedule")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", weekStart.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("EMPLOYEE_LINK_REQUIRED")));
    }

    @Test
    @DisplayName("4. Aislamiento multi-tenant: Org B no puede consultar borrador de Org A")
    void testTenantIsolation_CrossOrgDraftAccessForbidden() throws Exception {
        UserSession orgA = createOrgAndLogin("ADMINISTRADOR", false);
        UserSession orgB = createOrgAndLogin("ADMINISTRADOR", false);

        // Org A crea borrador
        MvcResult res = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(orgA.sessionCookie())
                        .header("X-CSRF-TOKEN", orgA.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "weekStart": "2026-11-09",
                                  "initializeFromCurrentPublication": false
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String draftIdOrgA = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString();

        // Org B intenta consultar el borrador de Org A -> 404 DRAFT_NOT_FOUND (sin fuga de información)
        mockMvc.perform(get("/api/v1/schedule-drafts/" + draftIdOrgA)
                        .cookie(orgB.sessionCookie()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("DRAFT_NOT_FOUND")));
    }

    @Test
    @DisplayName("5. Mapeo de conflicto con turnos publicados (PUBLISHED_ASSIGNMENT_CONFLICT en operaciones I2)")
    void testI2Operations_PublishedAssignmentConflict() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);
        LocalDate weekStart = LocalDate.of(2026, 11, 16);

        // Crear y publicar turno futuro para admin.employeeId()
        MvcResult draftRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "weekStart": "%s",
                                  "initializeFromCurrentPublication": false
                                }
                                """.formatted(weekStart)))
                .andExpect(status().isCreated())
                .andReturn();
        String draftId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/assignments")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "2026-11-16T08:00:00Z",
                                  "endsAt": "2026-11-16T16:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(admin.employeeId(), admin.positionId())))
                .andExpect(status().isCreated());

        MvcResult valRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/validate")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fp = objectMapper.readTree(valRes.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publish")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false
                                }
                                """.formatted(fp)))
                .andExpect(status().isCreated());

        // a. Intentar desactivar colaborador con turnos publicados futuros -> 409 PUBLISHED_ASSIGNMENT_CONFLICT
        mockMvc.perform(post("/api/v1/employees/" + admin.employeeId() + "/deactivate")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLISHED_ASSIGNMENT_CONFLICT")));

        // b. Intentar registrar indisponibilidad que se solapa con el turno publicado -> 409 PUBLISHED_ASSIGNMENT_CONFLICT
        mockMvc.perform(post("/api/v1/employees/" + admin.employeeId() + "/unavailabilities")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "startsAt": "2026-11-16T00:00:00Z",
                                  "endsAt": "2026-11-16T23:59:59Z",
                                  "reasonCode": "MEDICO",
                                  "restrictedNote": "Cita médica"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLISHED_ASSIGNMENT_CONFLICT")));
    }

    @Test
    @DisplayName("6. Descarte de borrador abierto")
    void testDiscardDraft() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);

        MvcResult draftRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "weekStart": "2026-11-23",
                                  "initializeFromCurrentPublication": false
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String draftId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/discard")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("DESCARTADO")));
    }

    @Test
    @DisplayName("7. Exportación a Excel: permisos, ciclo de vida, coherencia de publicación y aislamiento multitenant")
    void testExportWeeklySchedule_Permissions_Lifecycle_Consistency_And_Isolation() throws Exception {
        UserSession admin = createOrgAndLogin("ADMINISTRADOR", false);
        LocalDate week = LocalDate.of(2026, 11, 30); // Lunes futuro

        // a. Semana sin publicación -> 409 Conflict (NO_PUBLISHED_SCHEDULE)
        mockMvc.perform(get("/api/v1/schedules/week/export")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", week.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("NO_PUBLISHED_SCHEDULE")));

        // b. Acceso con rol COLABORADOR -> 403 Forbidden
        UserSession colaborador = createOrgAndLogin("COLABORADOR", true);
        mockMvc.perform(get("/api/v1/schedules/week/export")
                        .cookie(colaborador.sessionCookie())
                        .param("weekStart", week.toString()))
                .andExpect(status().isForbidden());

        // c. Crear borrador, asignar turno, validar y publicar con el admin
        MvcResult draftRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "weekStart": "%s",
                                  "initializeFromCurrentPublication": false
                                }
                                """.formatted(week)))
                .andExpect(status().isCreated())
                .andReturn();
        String draftId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/assignments")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 0,
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "2026-11-30T08:00:00Z",
                                  "endsAt": "2026-11-30T16:00:00Z"
                                }
                                """.formatted(admin.employeeId(), admin.positionId())))
                .andExpect(status().isCreated());

        MvcResult valRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/validate")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fp = objectMapper.readTree(valRes.getResponse().getContentAsString()).get("validationFingerprint").asString();

        MvcResult pubRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publish")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": [],
                                  "reason": "Publicación inicial"
                                }
                                """.formatted(fp)))
                .andExpect(status().isCreated())
                .andReturn();
        String pubId = objectMapper.readTree(pubRes.getResponse().getContentAsString()).get("id").asString();

        // d. Exportar exitosamente como ADMINISTRADOR -> 200 OK y archivo .xlsx válido
        MvcResult exportRes = mockMvc.perform(get("/api/v1/schedules/week/export")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", week.toString())
                        .param("expectedPublicationId", pubId))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"horario-semanal-%s.xlsx\"".formatted(week)))
                .andReturn();

        byte[] xlsxBytes = exportRes.getResponse().getContentAsByteArray();
        assertThat(xlsxBytes).isNotEmpty();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).contains("TurnoShift — Planificación Semanal Publicada");
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).contains("Publicación oficial: #1");
        }

        // e. Coherencia de publicación (RN-055): si el cliente pasa expectedPublicationId que ya no coincide -> 409 PUBLICATION_CHANGED
        UUID outdatedPubId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/schedules/week/export")
                        .cookie(admin.sessionCookie())
                        .param("weekStart", week.toString())
                        .param("expectedPublicationId", outdatedPubId.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLICATION_CHANGED")));

        // f. Aislamiento multitenant: Otra organización (admin2) en la misma semana no tiene publicación -> 409 NO_PUBLISHED_SCHEDULE
        UserSession admin2 = createOrgAndLogin("ADMINISTRADOR", false);
        mockMvc.perform(get("/api/v1/schedules/week/export")
                        .cookie(admin2.sessionCookie())
                        .param("weekStart", week.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("NO_PUBLISHED_SCHEDULE")));
    }
}
