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
@DisplayName("IT: Entrega 1.4 — Validación cross-site, privacidad, elegibilidad y horario personal consolidado")
class CrossSiteValidationAndScheduleIT {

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
            UUID positionId,
            UUID employeeId,
            UserSession adminSession,
            UserSession primarySupervisorSession,
            UserSession secondarySupervisorSession,
            UserSession colabSession
    ) {}

    private record UserSession(
            UUID userId,
            UUID employeeId,
            String email,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private TestContext setupTestContext() throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;

        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org MultiSite 1.4 Test', 'ACTIVA', 'America/Bogota', 50, 5)
                """, orgId, orgCode);

        UUID primarySiteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, ?, 'Sede Central Principal', 1, 1)
                """, primarySiteId, orgId, "PRI-" + suffix);

        UUID secondarySiteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, ?, 'Sede Norte Secundaria', 1, 0)
                """, secondarySiteId, orgId, "SEC-" + suffix);

        UUID positionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Operador', 1)
                """, positionId, orgId, "POS-" + suffix);

        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Empleado MultiSede', ?, ?, 1)
                """, employeeId, orgId, "EMP-" + suffix, positionId, primarySiteId);

        UUID adminUserId = UUID.randomUUID();
        UserSession admin = createUserAndLogin(orgId, orgCode, adminUserId, "ADMINISTRADOR", null, suffix + "-adm");

        // Política activa con 720 minutos (12 horas) de descanso mínimo
        UUID policyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 720, 2400, SYSUTCDATETIME(), ?, 'Politica 12h descanso', SYSUTCDATETIME())
                """, policyId, orgId, adminUserId);
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyId, orgId);

        // Supervisor de Sede Principal
        UUID supPriId = UUID.randomUUID();
        UserSession supervisorPri = createUserAndLogin(orgId, orgCode, supPriId, "SUPERVISOR", null, suffix + "-spri");
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_by_user_id)
                VALUES (?, ?, ?, ?)
                """, orgId, supPriId, primarySiteId, adminUserId);

        // Supervisor de Sede Secundaria
        UUID supSecId = UUID.randomUUID();
        UserSession supervisorSec = createUserAndLogin(orgId, orgCode, supSecId, "SUPERVISOR", null, suffix + "-ssec");
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_by_user_id)
                VALUES (?, ?, ?, ?)
                """, orgId, supSecId, secondarySiteId, adminUserId);

        UUID colabUserId = UUID.randomUUID();
        UserSession colab = createUserAndLogin(orgId, orgCode, colabUserId, "COLABORADOR", employeeId, suffix + "-col");

        // Por defecto, autorizar al empleado en Sede Principal
        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id, authorized_by_user_id)
                VALUES (?, ?, ?, ?)
                """, orgId, employeeId, primarySiteId, adminUserId);

        return new TestContext(
                orgId, orgCode, primarySiteId, secondarySiteId, positionId, employeeId,
                admin, supervisorPri, supervisorSec, colab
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
        String authenticatedCsrf = objectMapper.readTree(postLoginCsrf.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(userId, employeeId, email, authCookie, authenticatedCsrf);
    }

    @Test
    @DisplayName("Debe bloquear publicación en borrador si el empleado no está autorizado para la sede (EMPLOYEE_SITE_UNAUTHORIZED)")
    void testEmployeeSiteUnauthorizedBlocksPublication() throws Exception {
        TestContext ctx = setupTestContext();
        String nextMonday = LocalDate.now().plusWeeks(2).with(java.time.DayOfWeek.MONDAY).toString();

        // Admin crea borrador en sede secundaria
        String createDraftJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.secondarySiteId(), nextMonday);

        MvcResult draftRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDraftJson))
                .andExpect(status().isCreated())
                .andReturn();

        String draftId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).get("id").asString();

        // Añadir turno para el empleado en sede secundaria (no está autorizado aún para secundaria)
        String addAssignJson = """
                {
                  "employeeId": "%s",
                  "positionId": "%s",
                  "startsAt": "%sT13:00:00Z",
                  "endsAt": "%sT21:00:00Z",
                  "expectedDraftLockVersion": 0
                }
                """.formatted(ctx.employeeId(), ctx.positionId(), nextMonday, nextMonday);

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/assignments")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addAssignJson))
                .andExpect(status().isCreated());

        // Validar borrador
        MvcResult valRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(false)))
                .andExpect(jsonPath("$.blockingErrors[0].code", is("EMPLOYEE_SITE_UNAUTHORIZED")))
                .andReturn();

        String fingerprint = objectMapper.readTree(valRes.getResponse().getContentAsString()).get("validationFingerprint").asString();

        // Intentar publicar con error bloqueante -> debe rechazar
        String pubJson = """
                {
                  "expectedDraftLockVersion": 1,
                  "validationFingerprint": "%s",
                  "confirmEmptySchedule": false,
                  "acknowledgedWarningFingerprints": []
                }
                """.formatted(fingerprint);

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftId + "/publish")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pubJson))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLICATION_BLOCKED_BY_ERRORS")))
                .andExpect(jsonPath("$.errors[0].code", is("EMPLOYEE_SITE_UNAUTHORIZED")));
    }

    @Test
    @DisplayName("Validación cross-site preserva privacidad para supervisor sin acceso a la sede ajena")
    void testCrossSiteValidationPreservesPrivacyForSupervisor() throws Exception {
        TestContext ctx = setupTestContext();
        String nextMonday = LocalDate.now().plusWeeks(3).with(java.time.DayOfWeek.MONDAY).toString();

        // Autorizar al empleado también en la sede secundaria
        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id, authorized_by_user_id)
                VALUES (?, ?, ?, ?)
                """, ctx.orgId(), ctx.employeeId(), ctx.secondarySiteId(), ctx.adminSession().userId());

        // 1. Sede Principal publica un turno: Lunes 13:00 a 21:00 UTC (08:00 a 16:00 Colombia)
        String draftPriJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.primarySiteId(), nextMonday);

        MvcResult draftPriRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftPriJson))
                .andExpect(status().isCreated())
                .andReturn();
        String draftPriId = objectMapper.readTree(draftPriRes.getResponse().getContentAsString()).get("id").asString();

        String assignPriJson = """
                {
                  "employeeId": "%s",
                  "positionId": "%s",
                  "startsAt": "%sT13:00:00Z",
                  "endsAt": "%sT21:00:00Z",
                  "expectedDraftLockVersion": 0
                }
                """.formatted(ctx.employeeId(), ctx.positionId(), nextMonday, nextMonday);

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftPriId + "/assignments")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignPriJson))
                .andExpect(status().isCreated());

        MvcResult valPriRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftPriId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(true)))
                .andReturn();
        String fpPri = objectMapper.readTree(valPriRes.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftPriId + "/publish")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(fpPri)))
                .andExpect(status().isCreated());

        // 2. Supervisor de Sede Secundaria crea un borrador en su sede para la misma semana
        String draftSecJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.secondarySiteId(), nextMonday);

        MvcResult draftSecRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftSecJson))
                .andExpect(status().isCreated())
                .andReturn();
        String draftSecId = objectMapper.readTree(draftSecRes.getResponse().getContentAsString()).get("id").asString();

        // Intenta asignar un turno solapado: Lunes 18:00 a 23:00 UTC
        String assignSecJson = """
                {
                  "employeeId": "%s",
                  "positionId": "%s",
                  "startsAt": "%sT18:00:00Z",
                  "endsAt": "%sT23:00:00Z",
                  "expectedDraftLockVersion": 0
                }
                """.formatted(ctx.employeeId(), ctx.positionId(), nextMonday, nextMonday);

        mockMvc.perform(post("/api/v1/schedule-drafts/" + draftSecId + "/assignments")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignSecJson))
                .andExpect(status().isCreated());

        // 3. Supervisor de Sede Secundaria valida -> Debe recibir CROSS_SITE_SCHEDULE_CONFLICT
        // y detalles sanitizados (sin horarios externos de la Sede Principal)
        MvcResult secValRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftSecId + "/validate")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(false)))
                .andExpect(jsonPath("$.blockingErrors[0].code", is("CROSS_SITE_SCHEDULE_CONFLICT")))
                .andReturn();

        JsonNode secDetails = objectMapper.readTree(secValRes.getResponse().getContentAsString())
                .get("blockingErrors").get(0).get("details");
        assertThat(secDetails.has("externalShiftStartsAt")).isFalse();
        assertThat(secDetails.has("externalShiftEndsAt")).isFalse();
        assertThat(secDetails.has("externalSiteId")).isFalse();
        assertThat(secDetails.has("externalSiteName")).isFalse();

        // 4. Administrador valida el mismo borrador -> Recibe detalle completo
        MvcResult admValRes = mockMvc.perform(post("/api/v1/schedule-drafts/" + draftSecId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(false)))
                .andExpect(jsonPath("$.blockingErrors[0].code", is("SHIFT_OVERLAP")))
                .andReturn();

        JsonNode admDetails = objectMapper.readTree(admValRes.getResponse().getContentAsString())
                .get("blockingErrors").get(0).get("details");
        assertThat(admDetails.has("conflictingSiteName")).isTrue();
    }

    @Test
    @DisplayName("Consolidación de 'Mi horario' (/api/v1/my/schedule) combina turnos de múltiples sedes")
    void testMyScheduleConsolidatedAcrossAuthorizedSites() throws Exception {
        TestContext ctx = setupTestContext();
        String nextMonday = LocalDate.now().plusWeeks(4).with(java.time.DayOfWeek.MONDAY).toString();
        String tuesday = LocalDate.parse(nextMonday).plusDays(1).toString();
        String thursday = LocalDate.parse(nextMonday).plusDays(3).toString();

        // Autorizar al empleado en ambas sedes
        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id, authorized_by_user_id)
                VALUES (?, ?, ?, ?)
                """, ctx.orgId(), ctx.employeeId(), ctx.secondarySiteId(), ctx.adminSession().userId());

        // Antes de publicar: Mi horario debe responder UNPUBLISHED
        mockMvc.perform(get("/api/v1/my/schedule?weekStart=" + nextMonday)
                        .cookie(ctx.colabSession().sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleStatus", is("UNPUBLISHED")))
                .andExpect(jsonPath("$.shifts", hasSize(0)));

        // 1. Publicar Sede Principal con turno el Martes 13:00 - 21:00 UTC (8h = 480 min)
        String draftPriJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.primarySiteId(), nextMonday);

        MvcResult dPri = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftPriJson))
                .andExpect(status().isCreated())
                .andReturn();
        String dPriId = objectMapper.readTree(dPri.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/assignments")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "%sT13:00:00Z",
                                  "endsAt": "%sT21:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(ctx.employeeId(), ctx.positionId(), tuesday, tuesday)))
                .andExpect(status().isCreated());

        MvcResult vPri = mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fpPri = objectMapper.readTree(vPri.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/publish")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(fpPri)))
                .andExpect(status().isCreated());

        // 2. Publicar Sede Secundaria con turno el Jueves 13:00 - 21:00 UTC (8h = 480 min)
        String draftSecJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.secondarySiteId(), nextMonday);

        MvcResult dSec = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftSecJson))
                .andExpect(status().isCreated())
                .andReturn();
        String dSecId = objectMapper.readTree(dSec.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/assignments")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "%sT13:00:00Z",
                                  "endsAt": "%sT21:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(ctx.employeeId(), ctx.positionId(), thursday, thursday)))
                .andExpect(status().isCreated());

        MvcResult vSec = mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fpSec = objectMapper.readTree(vSec.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/publish")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(fpSec)))
                .andExpect(status().isCreated());

        // 3. Consultar horario consolidado del colaborador
        MvcResult mySchedRes = mockMvc.perform(get("/api/v1/my/schedule?weekStart=" + nextMonday)
                        .cookie(ctx.colabSession().sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleStatus", is("PUBLISHED")))
                .andExpect(jsonPath("$.totalPlannedMinutes", is(960)))
                .andExpect(jsonPath("$.shifts", hasSize(2)))
                .andExpect(jsonPath("$.shifts[0].siteName", is("Sede Central Principal")))
                .andExpect(jsonPath("$.shifts[1].siteName", is("Sede Norte Secundaria")))
                .andReturn();

        // 4. Descargar .ics consolidado
        MvcResult icsRes = mockMvc.perform(get("/api/v1/my/schedule/export.ics?weekStart=" + nextMonday)
                        .cookie(ctx.colabSession().sessionCookie()))
                .andExpect(status().isOk())
                .andReturn();

        String icsContent = icsRes.getResponse().getContentAsString();
        assertThat(icsContent).contains("LOCATION:Sede Central Principal");
        assertThat(icsContent).contains("LOCATION:Sede Norte Secundaria");
    }

    @Test
    @DisplayName("La publicación en otra sede invalida la huella criptográfica de un borrador en curso y bloquea publicación concurrente desfasada")
    void testConcurrentPublicationFingerprintInvalidation() throws Exception {
        TestContext ctx = setupTestContext();
        String nextMonday = LocalDate.now().plusWeeks(5).with(java.time.DayOfWeek.MONDAY).toString();
        String mondayStr = nextMonday;
        String fridayStr = LocalDate.parse(nextMonday).plusDays(4).toString();

        // Empleado autorizado en ambas sedes
        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id, authorized_by_user_id)
                VALUES (?, ?, ?, ?)
                """, ctx.orgId(), ctx.employeeId(), ctx.secondarySiteId(), ctx.adminSession().userId());

        // 1. Supervisor de Sede Secundaria crea borrador con turno el viernes 13:00-21:00 UTC
        String dSecJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.secondarySiteId(), nextMonday);

        MvcResult dSecRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dSecJson))
                .andExpect(status().isCreated())
                .andReturn();
        String dSecId = objectMapper.readTree(dSecRes.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/assignments")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "%sT13:00:00Z",
                                  "endsAt": "%sT21:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(ctx.employeeId(), ctx.positionId(), fridayStr, fridayStr)))
                .andExpect(status().isCreated());

        // Supervisor de Sede Secundaria valida su borrador y obtiene huella F1
        MvcResult vSec1 = mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/validate")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(true)))
                .andReturn();
        String initialFingerprint = objectMapper.readTree(vSec1.getResponse().getContentAsString())
                .get("validationFingerprint").asString();

        // 2. Antes de que Supervisor Sec publique, Sede Principal publica un turno el lunes
        String dPriJson = """
                {
                  "siteId": "%s",
                  "weekStart": "%s"
                }
                """.formatted(ctx.primarySiteId(), nextMonday);

        MvcResult dPriRes = mockMvc.perform(post("/api/v1/schedules/week/drafts")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dPriJson))
                .andExpect(status().isCreated())
                .andReturn();
        String dPriId = objectMapper.readTree(dPriRes.getResponse().getContentAsString()).get("id").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/assignments")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "employeeId": "%s",
                                  "positionId": "%s",
                                  "startsAt": "%sT13:00:00Z",
                                  "endsAt": "%sT21:00:00Z",
                                  "expectedDraftLockVersion": 0
                                }
                                """.formatted(ctx.employeeId(), ctx.positionId(), mondayStr, mondayStr)))
                .andExpect(status().isCreated());

        MvcResult vPri = mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/validate")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        String fpPri = objectMapper.readTree(vPri.getResponse().getContentAsString()).get("validationFingerprint").asString();

        mockMvc.perform(post("/api/v1/schedule-drafts/" + dPriId + "/publish")
                        .cookie(ctx.adminSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.adminSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(fpPri)))
                .andExpect(status().isCreated());

        // 3. Supervisor de Sede Secundaria intenta publicar con su huella desfasada initialFingerprint
        // Debe fallar con 409 VALIDATION_FINGERPRINT_MISMATCH
        mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/publish")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(initialFingerprint)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("VALIDATION_FINGERPRINT_MISMATCH")));

        // 4. Supervisor de Sede Secundaria revalida en caliente -> obtiene nueva huella que incluye el compromiso externo
        MvcResult vSec2 = mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/validate")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish", is(true)))
                .andReturn();
        String updatedFingerprint = objectMapper.readTree(vSec2.getResponse().getContentAsString())
                .get("validationFingerprint").asString();

        assertThat(updatedFingerprint).isNotEqualTo(initialFingerprint);

        // 5. Publicación con la huella actualizada tiene éxito
        mockMvc.perform(post("/api/v1/schedule-drafts/" + dSecId + "/publish")
                        .cookie(ctx.secondarySupervisorSession().sessionCookie())
                        .header("X-CSRF-TOKEN", ctx.secondarySupervisorSession().csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedDraftLockVersion": 1,
                                  "validationFingerprint": "%s",
                                  "confirmEmptySchedule": false,
                                  "acknowledgedWarningFingerprints": []
                                }
                                """.formatted(updatedFingerprint)))
                .andExpect(status().isCreated());
    }
}
