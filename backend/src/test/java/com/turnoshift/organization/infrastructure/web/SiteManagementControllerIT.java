package com.turnoshift.organization.infrastructure.web;

import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: SiteManagementController — Administración de sedes y gestión de autorizaciones (Entrega 1.2)")
class SiteManagementControllerIT {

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

    @Autowired
    private PlanningOperationalLockPort planningOperationalLockPort;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private record UserSession(
            UUID orgId,
            String orgCode,
            UUID userId,
            String email,
            Cookie sessionCookie,
            String csrfToken,
            UUID siteId,
            String siteCode
    ) {}

    private UserSession createAndLoginUser(String role, int maxActiveSites) throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;
        String orgDisplayName = "Org " + suffix;

        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites, lock_version)
                VALUES (?, ?, ?, 'ACTIVA', 'America/Bogota', 50, ?, 0)
                """, orgId, orgCode, orgDisplayName, maxActiveSites);

        UUID siteId = UUID.randomUUID();
        String siteCode = "PRI-" + suffix;
        String siteName = "Sede Principal " + suffix;
        jdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, is_primary, lock_version)
                VALUES (?, ?, ?, ?, 1, 1, 0)
                """, orgId, siteId, siteCode, siteName);

        UUID userId = UUID.randomUUID();
        String email = "user." + suffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, lock_version)
                VALUES (?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1, 0)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role);

        if ("SUPERVISOR".equals(role)) {
            jdbc.update("""
                    INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id)
                    VALUES (?, ?, ?)
                    """, orgId, userId, siteId);
        }

        // 1. Obtener token CSRF y cookie inicial
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();

        // 2. Ejecutar login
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

        // 3. Token CSRF autenticado
        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, userId, email, cookieToUse, authCsrf, siteId, siteCode);
    }

    private UUID createEmployee(UUID orgId, UUID siteId, String code, String name) {
        UUID positionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (organization_id, id, code, name, is_active, lock_version)
                VALUES (?, ?, 'POS-' + SUBSTRING(CONVERT(VARCHAR(36), NEWID()), 1, 8), 'Puesto Test', 1, 0)
                """, orgId, positionId);

        UUID empId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version)
                VALUES (?, ?, ?, ?, ?, ?, 1, 0)
                """, orgId, empId, code, name, positionId, siteId);

        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                VALUES (?, ?, ?)
                """, orgId, empId, siteId);

        return empId;
    }

    @Test
    @DisplayName("1. Solo ADMINISTRADOR puede listar y crear sedes; SUPERVISOR recibe 403")
    void adminCanManageSitesSupervisorReceives403() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UserSession supervisor = createAndLoginUser("SUPERVISOR", 3);

        // Admin lista sedes -> 200 OK con 1 sede principal
        mockMvc.perform(get("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].isPrimary").value(true))
                .andExpect(jsonPath("$[0].isActive").value(true))
                .andExpect(jsonPath("$[0].code").value(admin.siteCode()));

        // Supervisor intenta listar sedes -> 403 Forbidden
        mockMvc.perform(get("/api/v1/organization/sites")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken()))
                .andExpect(status().isForbidden());

        // Supervisor intenta crear sede -> 403 Forbidden
        String newSiteJson = """
                {
                  "code": "SEC-01",
                  "name": "Sede Norte"
                }
                """;
        mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(newSiteJson))
                .andExpect(status().isForbidden());

        // Admin crea sede secundaria -> 201 Created
        mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(newSiteJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("SEC-01"))
                .andExpect(jsonPath("$.name").value("Sede Norte"))
                .andExpect(jsonPath("$.isPrimary").value(false))
                .andExpect(jsonPath("$.isActive").value(true));
    }

    @Test
    @DisplayName("2. Respeta max_active_sites al crear sedes activas (HTTP 409 SITE_LICENSE_LIMIT_EXCEEDED)")
    void respectsMaxActiveSites() throws Exception {
        // maxActiveSites = 1 (solo la principal)
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 1);

        String newSiteJson = """
                {
                  "code": "SEC-EXCEED",
                  "name": "Sede Extra"
                }
                """;

        mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(newSiteJson))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SITE_LICENSE_LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("3. Protección de sede principal frente a desactivación (HTTP 409 PRIMARY_SITE_CANNOT_BE_DEACTIVATED)")
    void primarySiteCannotBeDeactivated() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 2);

        String deactivateJson = """
                {
                  "isActive": false,
                  "expectedLockVersion": 0
                }
                """;

        mockMvc.perform(patch("/api/v1/organization/sites/" + admin.siteId() + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(deactivateJson))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRIMARY_SITE_CANNOT_BE_DEACTIVATED"));
    }

    @Test
    @DisplayName("4. Protección de compromisos: no desactiva sede con borradores abiertos (HTTP 409 SITE_HAS_PENDING_COMMITMENTS)")
    void deactivatingSiteBlockedByOpenDraft() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);

        // Crear sede secundaria
        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-DRAFT",
                                  "name": "Sede Con Borrador"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        // Insertar un horario y borrador abierto en secondSiteId
        UUID schedId = UUID.randomUUID();
        LocalDate monday = LocalDate.now().plusWeeks(1);
        while (monday.getDayOfWeek() != java.time.DayOfWeek.MONDAY) {
            monday = monday.plusDays(1);
        }
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0)
                """, schedId, admin.orgId(), secondSiteId, monday);

        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, status, created_by_user_id, lock_version)
                VALUES (?, ?, ?, 'BORRADOR', ?, 0)
                """, draftId, admin.orgId(), schedId, admin.userId());

        // Intentar desactivar secondSiteId -> debe ser rechazado con 409 SITE_HAS_PENDING_COMMITMENTS
        mockMvc.perform(patch("/api/v1/organization/sites/" + secondSiteId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "isActive": false,
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SITE_HAS_PENDING_COMMITMENTS"));
    }

    @Test
    @DisplayName("5. Gestión de alcance de supervisor: verifica rol SUPERVISOR")
    void supervisorScopeManagementRequiresSupervisorRole() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);

        // Crear un usuario con rol COLABORADOR
        UUID colabUserId = UUID.randomUUID();
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, lock_version)
                VALUES (?, ?, 'colab@test.com', 'colab@test.com', 'Colab User', ?, 'COLABORADOR', 1, 1, 0)
                """, colabUserId, admin.orgId(), passwordHash);

        // Intentar asignar scope al usuario con rol COLABORADOR -> 422 INVALID_USER_ROLE
        mockMvc.perform(put("/api/v1/organization/supervisors/" + colabUserId + "/site-scopes")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s"]
                                }
                                """.formatted(admin.siteId())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_USER_ROLE"));

        // Crear un usuario con rol SUPERVISOR
        UUID supUserId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version, lock_version)
                VALUES (?, ?, 'sup2@test.com', 'sup2@test.com', 'Sup User', ?, 'SUPERVISOR', 1, 1, 0)
                """, supUserId, admin.orgId(), passwordHash);

        // Asignar scope al SUPERVISOR -> 200 OK
        mockMvc.perform(put("/api/v1/organization/supervisors/" + supUserId + "/site-scopes")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s"]
                                }
                                """.formatted(admin.siteId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopes[0].siteId").value(admin.siteId().toString()));
    }

    @Test
    @DisplayName("6. Colaborador: la sede principal debe permanecer autorizada (HTTP 422 HOME_SITE_AUTHORIZATION_REQUIRED)")
    void employeeHomeSiteMustRemainAuthorized() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UUID empId = createEmployee(admin.orgId(), admin.siteId(), "EMP-01", "Empleado Uno");

        // Crear segunda sede
        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-AUTH",
                                  "name": "Sede Autorizable"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        // Intentar actualizar autorizaciones incluyendo solo la segunda sede (omitiendo la principal)
        mockMvc.perform(put("/api/v1/employees/" + empId + "/site-authorizations")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s"]
                                }
                                """.formatted(secondSiteId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("HOME_SITE_AUTHORIZATION_REQUIRED"));

        // Actualizar incluyendo ambas sedes -> 200 OK
        mockMvc.perform(put("/api/v1/employees/" + empId + "/site-authorizations")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s", "%s"]
                                }
                                """.formatted(admin.siteId(), secondSiteId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizations.length()").value(2));
    }

    @Test
    @DisplayName("7. No permite revocar sede si el colaborador tiene turnos en borradores (HTTP 409 EMPLOYEE_HAS_PENDING_COMMITMENTS)")
    void cannotRevokeAuthorizationIfEmployeeHasDraftAssignments() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UUID empId = createEmployee(admin.orgId(), admin.siteId(), "EMP-REV", "Empleado Revocable");

        // Crear segunda sede y autorizarla
        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-REV",
                                  "name": "Sede Revocable"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                VALUES (?, ?, ?)
                """, admin.orgId(), empId, secondSiteId);

        // Crear horario, borrador y turno asignado al colaborador en secondSiteId
        UUID schedId = UUID.randomUUID();
        LocalDate monday = LocalDate.now().plusWeeks(2);
        while (monday.getDayOfWeek() != java.time.DayOfWeek.MONDAY) {
            monday = monday.plusDays(1);
        }
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0)
                """, schedId, admin.orgId(), secondSiteId, monday);

        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, status, created_by_user_id, lock_version)
                VALUES (?, ?, ?, 'BORRADOR', ?, 0)
                """, draftId, admin.orgId(), schedId, admin.userId());

        // Obtener positionId del colaborador
        UUID posId = jdbc.queryForObject("SELECT position_id FROM employees WHERE id = ?", UUID.class, empId);

        OffsetDateTime shiftStart = monday.atTime(9, 0).atOffset(java.time.ZoneOffset.UTC);
        OffsetDateTime shiftEnd = monday.atTime(17, 0).atOffset(java.time.ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO draft_assignments (id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), admin.orgId(), schedId, draftId, empId, posId, shiftStart, shiftEnd);

        // Intentar retirar la autorización de secondSiteId -> 409 EMPLOYEE_HAS_PENDING_COMMITMENTS
        mockMvc.perform(put("/api/v1/employees/" + empId + "/site-authorizations")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s"]
                                }
                                """.formatted(admin.siteId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_HAS_PENDING_COMMITMENTS"));
    }

    @Test
    @DisplayName("8. Conflicto por versión de bloqueo optimista (HTTP 409 CONCURRENT_MODIFICATION)")
    void optimisticLockVersionConflict() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);

        // Actualizar nombre con expectedLockVersion erróneo -> 409 CONCURRENT_MODIFICATION
        mockMvc.perform(put("/api/v1/organization/sites/" + admin.siteId())
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Nuevo Nombre",
                                  "expectedLockVersion": 999
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    @DisplayName("9. Aislamiento estricto multi-tenant: Admin A no puede modificar sedes ni colaboradores de Org B")
    void crossOrganizationIsolationEnforced() throws Exception {
        UserSession adminA = createAndLoginUser("ADMINISTRADOR", 3);
        UserSession adminB = createAndLoginUser("ADMINISTRADOR", 3);

        // Admin A intenta actualizar el nombre de una sede de Org B -> 404 SITE_NOT_FOUND
        mockMvc.perform(put("/api/v1/organization/sites/" + adminB.siteId())
                        .cookie(adminA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Intento Ataque",
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SITE_NOT_FOUND"));

        // Admin A intenta consultar scopes de un usuario de Org B -> 422 INVALID_USER_ROLE
        mockMvc.perform(get("/api/v1/organization/supervisors/" + adminB.userId() + "/site-scopes")
                        .cookie(adminA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminA.csrfToken()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_USER_ROLE"));
    }

    private record PublishedScheduleFixture(
            UUID scheduleId,
            UUID publicationId,
            UUID assignmentId,
            UUID revisionId
    ) {}

    private PublishedScheduleFixture createPublishedScheduleWithShift(
            UUID orgId,
            UUID siteId,
            UUID adminUserId,
            UUID employeeId,
            UUID positionId,
            LocalDate weekStart,
            OffsetDateTime shiftStart,
            OffsetDateTime shiftEnd
    ) {
        UUID policyId = jdbc.query("SELECT current_policy_version_id FROM organizations WHERE id = ?",
                (rs, rowNum) -> rs.getObject(1, UUID.class), orgId).stream().filter(Objects::nonNull).findFirst().orElse(null);
        if (policyId == null) {
            policyId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO planning_policy_versions (
                        id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                        effective_at, created_by_user_id, change_reason, created_at
                    ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial', SYSUTCDATETIME())
                    """, policyId, orgId, adminUserId);
            jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyId, orgId);
        }

        UUID scheduleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0)
                """, scheduleId, orgId, siteId, weekStart);

        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, status, created_by_user_id, lock_version)
                VALUES (?, ?, ?, 'DESCARTADO', ?, 0)
                """, draftId, orgId, scheduleId, adminUserId);

        UUID changeSetId = UUID.randomUUID();
        byte[] dummyFp = new byte[32];
        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint,
                    validation_schema_version, confirmed_at
                ) VALUES (?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, 'Publicación prueba', 0, ?, 1, SYSUTCDATETIME())
                """, changeSetId, orgId, scheduleId, adminUserId, policyId, draftId, dummyFp);

        UUID publicationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at
                ) VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME())
                """, publicationId, orgId, scheduleId, policyId, changeSetId);

        jdbc.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?", publicationId, scheduleId);
        jdbc.update("UPDATE schedule_drafts SET status = 'PUBLICADO', result_publication_id = ? WHERE id = ?", publicationId, draftId);

        UUID assignmentId = null;
        UUID revisionId = null;
        if (shiftStart != null && shiftEnd != null) {
            assignmentId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO assignments (id, organization_id, schedule_id, created_at)
                    VALUES (?, ?, ?, SYSUTCDATETIME())
                    """, assignmentId, orgId, scheduleId);

            revisionId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO assignment_revisions (
                        id, organization_id, schedule_id, assignment_id, revision_number,
                        employee_id, position_id, starts_at, ends_at, employee_name_snapshot,
                        position_name_snapshot, created_by_user_id, created_at
                    ) VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Colaborador Test', 'Puesto Test', ?, SYSUTCDATETIME())
                    """, revisionId, orgId, scheduleId, assignmentId, employeeId, positionId, shiftStart, shiftEnd, adminUserId);

            jdbc.update("""
                    INSERT INTO publication_assignments (
                        organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id
                    ) VALUES (?, ?, ?, ?, ?)
                    """, orgId, scheduleId, publicationId, assignmentId, revisionId);
        }

        return new PublishedScheduleFixture(scheduleId, publicationId, assignmentId, revisionId);
    }

    @Test
    @DisplayName("10. Turno nocturno de frontera (domingo a lunes) bloquea desactivación de sede y retirada de autorización si ends_at > now")
    void nocturnalFrontierShiftBlocksDeactivationAndAuthorizationWithdrawal() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UUID empId = createEmployee(admin.orgId(), admin.siteId(), "EMP-FRONTIER", "Empleado Frontera");
        UUID posId = jdbc.queryForObject("SELECT position_id FROM employees WHERE id = ?", UUID.class, empId);

        // Crear segunda sede y autorizarla
        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-FRONT",
                                  "name": "Sede Turno Frontera"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                VALUES (?, ?, ?)
                """, admin.orgId(), empId, secondSiteId);

        // Cuadrante de la semana previa (lunes anterior al lunes actual)
        LocalDate prevMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);

        // Turno nocturno de domingo que continúa el lunes: empezó hace 2 horas, termina en 4 horas (ends_at > now)
        OffsetDateTime shiftStart = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
        OffsetDateTime shiftEnd = OffsetDateTime.now(ZoneOffset.UTC).plusHours(4);

        PublishedScheduleFixture fixture = createPublishedScheduleWithShift(
                admin.orgId(), secondSiteId, admin.userId(), empId, posId, prevMonday, shiftStart, shiftEnd
        );

        // A. Intento de desactivar la sede mientras el turno nocturno está en curso -> 409 SITE_HAS_PENDING_COMMITMENTS
        mockMvc.perform(patch("/api/v1/organization/sites/" + secondSiteId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "isActive": false,
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SITE_HAS_PENDING_COMMITMENTS"));

        // B. Intento de retirar la autorización del colaborador mientras el turno está en curso -> 409 EMPLOYEE_HAS_PENDING_COMMITMENTS
        mockMvc.perform(put("/api/v1/employees/" + empId + "/site-authorizations")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "siteIds": ["%s"]
                                }
                                """.formatted(admin.siteId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_HAS_PENDING_COMMITMENTS"));

        // C. Si el turno ya finalizó en el pasado (ends_at <= now), ya no bloquea la desactivación
        jdbc.update("UPDATE assignment_revisions SET ends_at = ? WHERE id = ?",
                OffsetDateTime.now(ZoneOffset.UTC).minusHours(1), fixture.revisionId());

        mockMvc.perform(patch("/api/v1/organization/sites/" + secondSiteId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "isActive": false,
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));
    }

    @Test
    @DisplayName("11. Publicación vacía (sin asignaciones activas o futuras) no bloquea la desactivación de sede")
    void emptyPublicationDoesNotBlockDeactivation() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);

        // Crear segunda sede
        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-EMPTY",
                                  "name": "Sede Publicación Vacía"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        // Publicación vigente en semana actual pero con 0 asignaciones (shiftStart=null, shiftEnd=null)
        LocalDate curMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        createPublishedScheduleWithShift(
                admin.orgId(), secondSiteId, admin.userId(), null, null, curMonday, null, null
        );

        // Desactivación debe ser aceptada exitosamente (HTTP 200)
        mockMvc.perform(patch("/api/v1/organization/sites/" + secondSiteId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "isActive": false,
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));
    }

    @Test
    @DisplayName("12. Publicación concurrente frente a desactivación se serializa bajo el candado de planificación")
    void concurrentPublicationAndDeactivationSerializedUnderPlanningLock() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UUID empId = createEmployee(admin.orgId(), admin.siteId(), "EMP-CONC", "Empleado Concurrente");
        UUID posId = jdbc.queryForObject("SELECT position_id FROM employees WHERE id = ?", UUID.class, empId);

        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-CONC",
                                  "name": "Sede Concurrente"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                VALUES (?, ?, ?)
                """, admin.orgId(), empId, secondSiteId);

        LocalDate curMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        CountDownLatch planningLockHeld = new CountDownLatch(1);
        CountDownLatch publishCompleted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            // Hilo 1: Simula un proceso de publicación que adquiere el candado de planificación L2
            Future<?> pubFuture = executor.submit(() -> {
                txTemplate.execute(status -> {
                    planningOperationalLockPort.acquirePlanningLock(admin.orgId());
                    planningLockHeld.countDown();

                    // Breve pausa para garantizar que el intento de desactivación intente adquirir el candado
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }

                    // En la misma transacción de publicación, publica un turno futuro
                    OffsetDateTime shiftStart = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1);
                    OffsetDateTime shiftEnd = shiftStart.plusHours(8);
                    createPublishedScheduleWithShift(
                            admin.orgId(), secondSiteId, admin.userId(), empId, posId, curMonday, shiftStart, shiftEnd
                    );

                    return null;
                });
                publishCompleted.countDown();
            });

            // Esperar a que Hilo 1 tenga el candado L2
            assertThat(planningLockHeld.await(5, TimeUnit.SECONDS)).isTrue();

            // Hilo 2: Intenta desactivar la sede mientras el candado L2 está tomado por la publicación
            Future<MvcResult> deactFuture = executor.submit(() -> {
                return mockMvc.perform(patch("/api/v1/organization/sites/" + secondSiteId + "/status")
                                .cookie(admin.sessionCookie())
                                .header("X-CSRF-TOKEN", admin.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                          "isActive": false,
                                          "expectedLockVersion": 0
                                        }
                                        """))
                        .andReturn();
            });

            // Esperar que la publicación complete y libere el candado
            pubFuture.get(10, TimeUnit.SECONDS);
            assertThat(publishCompleted.await(5, TimeUnit.SECONDS)).isTrue();

            // La desactivación que estaba bloqueada ahora procede, evalúa el compromiso publicado fresco y es rechazada
            MvcResult deactResult = deactFuture.get(10, TimeUnit.SECONDS);
            assertThat(deactResult.getResponse().getStatus()).isEqualTo(409);
            JsonNode body = objectMapper.readTree(deactResult.getResponse().getContentAsString());
            assertThat(body.get("code").asText()).isEqualTo("SITE_HAS_PENDING_COMMITMENTS");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("13. Publicación concurrente frente a retirada de autorizaciones se serializa bajo el candado de planificación")
    void concurrentPublicationAndAuthorizationWithdrawalSerializedUnderPlanningLock() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR", 3);
        UUID empId = createEmployee(admin.orgId(), admin.siteId(), "EMP-AUTH-C", "Empleado Auth Conc");
        UUID posId = jdbc.queryForObject("SELECT position_id FROM employees WHERE id = ?", UUID.class, empId);

        MvcResult res = mockMvc.perform(post("/api/v1/organization/sites")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "SEC-AUTH-C",
                                  "name": "Sede Auth Conc"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID secondSiteId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString());

        jdbc.update("""
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                VALUES (?, ?, ?)
                """, admin.orgId(), empId, secondSiteId);

        LocalDate curMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        CountDownLatch planningLockHeld = new CountDownLatch(1);
        CountDownLatch publishCompleted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<?> pubFuture = executor.submit(() -> {
                txTemplate.execute(status -> {
                    planningOperationalLockPort.acquirePlanningLock(admin.orgId());
                    planningLockHeld.countDown();

                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }

                    OffsetDateTime shiftStart = OffsetDateTime.now(ZoneOffset.UTC).plusDays(2);
                    OffsetDateTime shiftEnd = shiftStart.plusHours(8);
                    createPublishedScheduleWithShift(
                            admin.orgId(), secondSiteId, admin.userId(), empId, posId, curMonday, shiftStart, shiftEnd
                    );

                    return null;
                });
                publishCompleted.countDown();
            });

            assertThat(planningLockHeld.await(5, TimeUnit.SECONDS)).isTrue();

            Future<MvcResult> withdrawFuture = executor.submit(() -> {
                return mockMvc.perform(put("/api/v1/employees/" + empId + "/site-authorizations")
                                .cookie(admin.sessionCookie())
                                .header("X-CSRF-TOKEN", admin.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                          "siteIds": ["%s"]
                                        }
                                        """.formatted(admin.siteId())))
                        .andReturn();
            });

            pubFuture.get(10, TimeUnit.SECONDS);
            assertThat(publishCompleted.await(5, TimeUnit.SECONDS)).isTrue();

            MvcResult withdrawResult = withdrawFuture.get(10, TimeUnit.SECONDS);
            assertThat(withdrawResult.getResponse().getStatus()).isEqualTo(409);
            JsonNode body = objectMapper.readTree(withdrawResult.getResponse().getContentAsString());
            assertThat(body.get("code").asText()).isEqualTo("EMPLOYEE_HAS_PENDING_COMMITMENTS");
        } finally {
            executor.shutdownNow();
        }
    }
}
