package com.turnoshift.schedule;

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

import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: Entrega 1.3 — Selección explícita de sede y autorización de flujos afectados")
class SiteAuthorizationPlanningIT {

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

    private record TestContext(
            UUID orgId,
            String orgCode,
            UUID primarySiteId,
            UUID secondarySiteId,
            UserSession adminSession,
            UserSession supervisorSession,
            UserSession unassignedSupervisorSession,
            UserSession colabSession
    ) {}

    private record UserSession(
            UUID userId,
            UUID employeeId,
            String email,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private TestContext setupTestOrganization() throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;

        // 1. Organización con max_active_sites = 5
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org MultiSite Test', 'ACTIVA', 'America/Bogota', 50, 5)
                """, orgId, orgCode);

        // 2. Sede Principal (is_primary = 1)
        UUID primarySiteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, ?, 'Sede Central Principal', 1, 1)
                """, primarySiteId, orgId, "PRI-" + suffix);

        // 3. Sede Secundaria (is_primary = 0)
        UUID secondarySiteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, ?, 'Sede Norte Secundaria', 1, 0)
                """, secondarySiteId, orgId, "SEC-" + suffix);

        // 4. Puesto
        UUID positionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Operador', 1)
                """, positionId, orgId, "POS-" + suffix);

        // 5. Empleado
        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Empleado Test', ?, ?, 1)
                """, employeeId, orgId, "EMP-" + suffix, positionId, primarySiteId);

        // 6. Admin user (needed for fk_policy_versions_author)
        UUID adminUserId = UUID.randomUUID();
        UserSession admin = createUserAndLogin(orgId, orgCode, adminUserId, "ADMINISTRADOR", null, suffix + "-adm");

        // 7. Política inicial
        UUID policyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial', SYSUTCDATETIME())
                """, policyId, orgId, adminUserId);
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyId, orgId);

        // 8. Demás usuarios: Supervisor (con alcance a Sede Principal), Supervisor Sin Asignar, Colaborador
        UUID supUserId = UUID.randomUUID();
        UserSession supervisor = createUserAndLogin(orgId, orgCode, supUserId, "SUPERVISOR", null, suffix + "-sup");
        // Asignar al supervisor únicamente la sede principal
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_by_user_id)
                VALUES (?, ?, ?, ?)
                """, orgId, supUserId, primarySiteId, adminUserId);

        UUID unassignedSupId = UUID.randomUUID();
        UserSession unassignedSupervisor = createUserAndLogin(orgId, orgCode, unassignedSupId, "SUPERVISOR", null, suffix + "-unsup");

        UUID colabUserId = UUID.randomUUID();
        UserSession colab = createUserAndLogin(orgId, orgCode, colabUserId, "COLABORADOR", employeeId, suffix + "-col");

        return new TestContext(
                orgId, orgCode, primarySiteId, secondarySiteId,
                admin, supervisor, unassignedSupervisor, colab
        );
    }

    private UserSession createUserAndLogin(
            UUID orgId, String orgCode, UUID userId, String role, UUID employeeId, String emailSuffix
    ) throws Exception {
        String email = "test." + emailSuffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String password = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(password);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, employee_id)
                VALUES (?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1, ?)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role, employeeId);

        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String csrfToken = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(orgCode, email, password);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(cookie)
                        .header("X-CSRF-TOKEN", csrfToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        Cookie sessionCookie = loginResult.getResponse().getCookie("TSESSIONID");
        String finalCookieValue = sessionCookie != null ? sessionCookie.getValue() : cookie.getValue();
        Cookie authCookie = new Cookie("TSESSIONID", finalCookieValue);

        MvcResult postLoginCsrf = mockMvc.perform(get("/api/v1/auth/csrf").cookie(authCookie))
                .andExpect(status().isOk())
                .andReturn();
        String authedCsrfToken = objectMapper.readTree(postLoginCsrf.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(userId, employeeId, email, authCookie, authedCsrfToken);
    }

    @Test
    @DisplayName("GET /api/v1/organization/accessible-sites: Admin lista todas las sedes activas con flag isPlanningLocked")
    void adminListsAccessibleSitesWithPlanningLockedFlags() throws Exception {
        TestContext ctx = setupTestOrganization();

        mockMvc.perform(get("/api/v1/organization/accessible-sites")
                        .cookie(ctx.adminSession.sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].isPrimary", is(true)))
                .andExpect(jsonPath("$[0].isPlanningLocked", is(false)))
                .andExpect(jsonPath("$[1].isPrimary", is(false)))
                .andExpect(jsonPath("$[1].isPlanningLocked", is(false)));
    }

    @Test
    @DisplayName("GET /api/v1/organization/accessible-sites: Supervisor solo lista las sedes a las que tiene alcance asignado")
    void supervisorListsOnlyAssignedAccessibleSites() throws Exception {
        TestContext ctx = setupTestOrganization();

        // Supervisor asignado solo a sede principal
        mockMvc.perform(get("/api/v1/organization/accessible-sites")
                        .cookie(ctx.supervisorSession.sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id", is(ctx.primarySiteId.toString())))
                .andExpect(jsonPath("$[0].isPrimary", is(true)));

        // Supervisor sin ninguna sede asignada
        mockMvc.perform(get("/api/v1/organization/accessible-sites")
                        .cookie(ctx.unassignedSupervisorSession.sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    @DisplayName("GET /api/v1/schedules/week: Requiere siteId obligatorio; sin siteId retorna 400 VALIDATION_FAILED")
    void getWeeklyScheduleRequiresSiteId() throws Exception {
        TestContext ctx = setupTestOrganization();

        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(ctx.adminSession.sessionCookie)
                        .param("weekStart", "2026-11-09"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")))
                .andExpect(jsonPath("$.detail", is("El parámetro 'siteId' es obligatorio.")));
    }

    @Test
    @DisplayName("GET /api/v1/schedules/week: Supervisor denegado con 403 SITE_ACCESS_DENIED si consulta sede no autorizada")
    void supervisorAccessDeniedForUnassignedSite() throws Exception {
        TestContext ctx = setupTestOrganization();

        // Consulta a sede secundaria (a la cual no tiene alcance)
        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(ctx.supervisorSession.sessionCookie)
                        .param("weekStart", "2026-11-09")
                        .param("siteId", ctx.secondarySiteId.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("SITE_ACCESS_DENIED")));
    }

    @Test
    @DisplayName("GET /api/v1/schedules/week: Supervisor accede exitosamente a sede autorizada")
    void supervisorAccessGrantedForAssignedSite() throws Exception {
        TestContext ctx = setupTestOrganization();

        mockMvc.perform(get("/api/v1/schedules/week")
                        .cookie(ctx.supervisorSession.sessionCookie)
                        .param("weekStart", "2026-11-09")
                        .param("siteId", ctx.primarySiteId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPolicy").isMap());
    }

    @Test
    @DisplayName("POST /api/v1/schedules/week/drafts: Crear borrador en sede secundaria procede exitosamente en Entrega 1.4 (201)")
    void secondarySitePlanningIsEnabledInRelease14() throws Exception {
        TestContext ctx = setupTestOrganization();

        String body = """
                {
                  "siteId": "%s",
                  "weekStart": "2026-11-09",
                  "notes": "Planificación sede secundaria"
                }
                """.formatted(ctx.secondarySiteId);

        mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession.sessionCookie)
                        .header("X-CSRF-TOKEN", ctx.adminSession.csrfToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status", is("BORRADOR")));
    }

    @Test
    @DisplayName("POST /api/v1/schedules/week/drafts: Crear borrador en sede principal procede exitosamente (201)")
    void primarySitePlanningDraftCreatesSuccessfully() throws Exception {
        TestContext ctx = setupTestOrganization();

        String body = """
                {
                  "siteId": "%s",
                  "weekStart": "2026-11-09",
                  "notes": "Planificación sede principal"
                }
                """.formatted(ctx.primarySiteId);

        mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession.sessionCookie)
                        .header("X-CSRF-TOKEN", ctx.adminSession.csrfToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status", is("BORRADOR")));
    }

    @Test
    @DisplayName("Operaciones por ID: Supervisor sin alcance a la sede del borrador recibe 403 SITE_ACCESS_DENIED")
    void draftOperationsAuthorizePersistedSiteId() throws Exception {
        TestContext ctx = setupTestOrganization();

        // 1. Crear borrador en sede principal
        String body = """
                {
                  "siteId": "%s",
                  "weekStart": "2026-11-16",
                  "notes": "Borrador de prueba de autorización por ID"
                }
                """.formatted(ctx.primarySiteId);

        MvcResult result = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession.sessionCookie)
                        .header("X-CSRF-TOKEN", ctx.adminSession.csrfToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        String draftId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();

        // 2. Supervisor asignado a la sede principal puede consultar el borrador
        mockMvc.perform(get("/api/v1/schedule-drafts/" + draftId)
                        .cookie(ctx.supervisorSession.sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(draftId)));

        // 3. Supervisor no asignado recibe 403 SITE_ACCESS_DENIED
        mockMvc.perform(get("/api/v1/schedule-drafts/" + draftId)
                        .cookie(ctx.unassignedSupervisorSession.sessionCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("SITE_ACCESS_DENIED")));
    }

    @Test
    @DisplayName("Asistencia: Supervisor no tiene acceso a registros de asistencia sin sede explícita (retorna lista vacía)")
    void supervisorReceivesEmptyListForAttendanceWithoutExplicitSite() throws Exception {
        TestContext ctx = setupTestOrganization();

        // Insertar un registro de asistencia sin sede explícita (site_id no existe en modelo actual)
        UUID recordId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attendance_records (
                    id, organization_id, employee_id, clock_in_at, clock_out_at,
                    status, created_at, updated_at
                ) VALUES (?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME(),
                          'CERRADA', SYSUTCDATETIME(), SYSUTCDATETIME())
                """, recordId, ctx.orgId, ctx.colabSession.employeeId);

        // Administrador consulta y ve el registro
        mockMvc.perform(get("/api/v1/attendance/records")
                        .cookie(ctx.adminSession.sessionCookie)
                        .param("startDate", "2026-11-09")
                        .param("endDate", "2026-11-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        // Supervisor consulta y recibe lista vacía
        mockMvc.perform(get("/api/v1/attendance/records")
                        .cookie(ctx.supervisorSession.sessionCookie)
                        .param("startDate", "2026-11-09")
                        .param("endDate", "2026-11-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }
}
