package com.turnoshift.vacation.infrastructure.web;

import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("IT Real SQL Server: Entrega 4.3 — VacationBalanceController, RBAC, Multisede, Idempotencia y 409")
class VacationBalanceControllerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b4";
    private static String dbUrl = "jdbc:sqlserver://localhost:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";
    private static String dbUser;
    private static String dbPass;

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        dbUser = System.getenv().getOrDefault("TURNOSHIFT_DB_USER", "sa");
        dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
        if (dbPass == null || dbPass.isBlank()) {
            Path envPath = Path.of("../infra/.env.dev");
            if (!Files.exists(envPath)) {
                envPath = Path.of("infra/.env.dev");
            }
            if (Files.exists(envPath)) {
                try {
                    String content = Files.readString(envPath);
                    Matcher m = Pattern.compile("MSSQL_SA_PASSWORD=(.+)").matcher(content);
                    if (m.find()) {
                        dbPass = m.group(1).trim();
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (dbPass == null || dbPass.isBlank()) {
            dbPass = "TurnoShift_Dev_2026!";
        }
        registry.add("spring.datasource.url", () -> dbUrl);
        registry.add("spring.datasource.username", () -> dbUser);
        registry.add("spring.datasource.password", () -> dbPass);
        registry.add("spring.datasource.driver-class-name", () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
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
            UUID userId,
            UUID employeeId,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    // Organizacion Principal
    private static UUID orgA;
    private static String orgACode;
    private static UUID siteA1;
    private static UUID siteA2;
    private static UUID posA;
    private static UUID policyA;

    // Organizacion B (para probar multi-tenant)
    private static UUID orgB;
    private static String orgBCode;
    private static UUID siteB1;
    private static UUID posB;

    // Empleados Org A
    private static UUID empA1; // asignado a siteA1
    private static UUID empA2; // asignado a siteA2

    // Empleado Org B
    private static UUID empB1;

    // Sesiones
    private static UserSession adminSessionA;
    private static UserSession supervisorSessionA1; // supervisor con alcance en siteA1
    private static UserSession supervisorSessionA2; // supervisor con alcance en siteA2
    private static UserSession colaboradorSessionA1; // empA1
    private static UserSession unlinkedColaboradorSessionA;
    private static UserSession adminSessionB;

    private static boolean dataSeeded = false;

    @BeforeEach
    void setUpTestData() throws Exception {
        if (dataSeeded) return;

        // 1. Crear Organización A
        orgA = UUID.randomUUID();
        orgACode = "ORGA" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.ROOT);
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Empresa Test A', 'ACTIVA', 'America/Bogota', 10, 5);
                """, orgA, orgACode);

        // Sedes Org A
        siteA1 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A1', 'Sede Norte', 1);
                """, siteA1, orgA);

        siteA2 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A2', 'Sede Sur', 1);
                """, siteA2, orgA);

        // Puesto Org A
        posA = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'POS-A', 'Operador Logístico', 1);
                """, posA, orgA);

        // Colaboradores Org A
        empA1 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-A1', 'Colaborador A1 (Norte)', ?, ?, 1);
                """, empA1, orgA, posA, siteA1);

        empA2 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-A2', 'Colaborador A2 (Sur)', ?, ?, 1);
                """, empA2, orgA, posA, siteA2);

        // 2. Crear Organización B (Multi-Tenant Isolation)
        orgB = UUID.randomUUID();
        orgBCode = "ORGB" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.ROOT);
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Empresa Test B', 'ACTIVA', 'America/Bogota', 10, 5);
                """, orgB, orgBCode);

        siteB1 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-B1', 'Sede Central B', 1);
                """, siteB1, orgB);

        posB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'POS-B', 'Analista B', 1);
                """, posB, orgB);

        empB1 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-B1', 'Colaborador B1', ?, ?, 1);
                """, empB1, orgB, posB, siteB1);

        // 3. Crear usuarios y sesiones
        adminSessionA = createAndLoginUser(orgA, orgACode, "ADMINISTRADOR", null);
        adminSessionB = createAndLoginUser(orgB, orgBCode, "ADMINISTRADOR", null);

        // Política de Planificación Org A
        policyA = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial', SYSUTCDATETIME());
                """, policyA, orgA, adminSessionA.userId());
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyA, orgA);

        // Supervisor A1 (autorizado SOLO para siteA1)
        supervisorSessionA1 = createAndLoginUser(orgA, orgACode, "SUPERVISOR", null);
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_by_user_id)
                VALUES (?, ?, ?, ?);
                """, orgA, supervisorSessionA1.userId(), siteA1, adminSessionA.userId());

        // Supervisor A2 (autorizado SOLO para siteA2)
        supervisorSessionA2 = createAndLoginUser(orgA, orgACode, "SUPERVISOR", null);
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_by_user_id)
                VALUES (?, ?, ?, ?);
                """, orgA, supervisorSessionA2.userId(), siteA2, adminSessionA.userId());

        // Colaborador empA1
        colaboradorSessionA1 = createAndLoginUser(orgA, orgACode, "COLABORADOR", empA1);

        // Colaborador sin vincular a employeeId
        unlinkedColaboradorSessionA = createAndLoginUser(orgA, orgACode, "COLABORADOR", null);

        dataSeeded = true;
    }

    private UserSession createAndLoginUser(UUID orgId, String orgCode, String role, UUID employeeId) throws Exception {
        UUID userId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String email = role.toLowerCase(Locale.ROOT) + "." + suffix.toLowerCase(Locale.ROOT) + "@turnoshift.example";
        String password = "PasswordSegura2026!";
        String hash = passwordService.codificar(password);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, employee_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version)
                VALUES (?, ?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1);
                """, userId, orgId, employeeId, email, email.toLowerCase(Locale.ROOT), hash, role);

        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie initialCookie = csrfRes.getResponse().getCookie("TSESSIONID");
        String initialCsrf = objectMapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asString();

        String loginBody = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(orgCode, email, password);

        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(initialCookie)
                        .header("X-CSRF-TOKEN", initialCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();

        Cookie authCookie = loginRes.getResponse().getCookie("TSESSIONID");
        Cookie cookieToUse = authCookie != null ? authCookie : initialCookie;

        MvcResult authCsrfRes = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfRes.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, userId, employeeId, cookieToUse, authCsrf);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS 1: ASIGNACIÓN Y AJUSTE ADMINISTRATIVO CON IDEMPOTENCIA
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("Admin asigna saldo a colaborador con Idempotency-Key y repetición produce Idempotency-Replayed")
    void testAdminAssignBalanceWithIdempotency() throws Exception {
        UUID idempotencyKey = UUID.randomUUID();

        String assignBody = """
                {
                  "action": "ASSIGN",
                  "periodYear": 2026,
                  "totalDays": 30.00,
                  "notes": "Bolsa inicial convenio 2026"
                }
                """;

        // Primer intento: 200 OK
        MvcResult firstResult = mockMvc.perform(post("/api/v1/employees/" + empA1 + "/vacation-balance")
                        .cookie(adminSessionA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminSessionA.csrfToken())
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodYear", is(2026)))
                .andExpect(jsonPath("$.totalDaysAllocated", is(30.0)))
                .andExpect(jsonPath("$.daysUsed", is(0.0)))
                .andExpect(jsonPath("$.daysPendingApproval", is(0.0)))
                .andExpect(jsonPath("$.availableDays", is(30.0)))
                .andReturn();

        // Repetición con la misma Idempotency-Key: debe retornar 200 con cabecera Idempotency-Replayed: true
        mockMvc.perform(post("/api/v1/employees/" + empA1 + "/vacation-balance")
                        .cookie(adminSessionA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminSessionA.csrfToken())
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.totalDaysAllocated", is(30.0)));

        // Verificar que en vacation_balance_transactions hay exactamente 1 registro
        Integer txCount = jdbc.queryForObject("""
                SELECT COUNT(1) FROM vacation_balance_transactions
                WHERE organization_id = ? AND employee_id = ? AND period_year = 2026;
                """, Integer.class, orgA, empA1);
        assertThat(txCount).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("Admin ajusta saldo administrativamente registrando delta en el ledger")
    void testAdminAdjustBalance() throws Exception {
        UUID adjustKey = UUID.randomUUID();

        String adjustBody = """
                {
                  "action": "ADJUST",
                  "periodYear": 2026,
                  "totalDays": 35.00,
                  "reason": "Reconocimiento de días por antigüedad"
                }
                """;

        mockMvc.perform(post("/api/v1/employees/" + empA1 + "/vacation-balance")
                        .cookie(adminSessionA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminSessionA.csrfToken())
                        .header("Idempotency-Key", adjustKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adjustBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDaysAllocated", is(35.0)))
                .andExpect(jsonPath("$.availableDays", is(35.0)));

        // Verificar que en vacation_balance_transactions se registró el AJUSTE_ADMINISTRATIVO con delta +5.00
        Integer txCount = jdbc.queryForObject("""
                SELECT COUNT(1) FROM vacation_balance_transactions
                WHERE organization_id = ? AND employee_id = ? AND period_year = 2026;
                """, Integer.class, orgA, empA1);
        assertThat(txCount).isEqualTo(2);

        BigDecimal latestDelta = jdbc.queryForObject("""
                SELECT amount FROM vacation_balance_transactions
                WHERE organization_id = ? AND employee_id = ? AND transaction_type = 'AJUSTE_ADMINISTRATIVO';
                """, BigDecimal.class, orgA, empA1);
        assertThat(latestDelta).isEqualByComparingTo("5.00");
    }

    @Test
    @Order(3)
    @DisplayName("Supervisor y Colaborador no tienen permiso para asignar ni ajustar saldo (403 ACCESS_DENIED)")
    void testSupervisorAndColaboradorCannotMutateBalance() throws Exception {
        String body = """
                {
                  "action": "ASSIGN",
                  "periodYear": 2026,
                  "totalDays": 20.00
                }
                """;

        // Supervisor intenta asignar: 403
        mockMvc.perform(post("/api/v1/employees/" + empA1 + "/vacation-balance")
                        .cookie(supervisorSessionA1.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisorSessionA1.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));

        // Colaborador intenta asignar: 403
        mockMvc.perform(post("/api/v1/employees/" + empA1 + "/vacation-balance")
                        .cookie(colaboradorSessionA1.sessionCookie())
                        .header("X-CSRF-TOKEN", colaboradorSessionA1.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS 2: CONSULTA DE SALDO PROPIO Y PRIVACIDAD MULTISEDE
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(4)
    @DisplayName("Colaborador consulta su propio saldo en /me/vacation-balance")
    void testColaboradorGetMyBalance() throws Exception {
        mockMvc.perform(get("/api/v1/me/vacation-balance?year=2026")
                        .cookie(colaboradorSessionA1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodYear", is(2026)))
                .andExpect(jsonPath("$.totalDaysAllocated", is(35.0)))
                .andExpect(jsonPath("$.availableDays", is(35.0)));
    }

    @Test
    @Order(5)
    @DisplayName("Usuario sin vincular a colaborador recibe 403 EMPLOYEE_LINK_REQUIRED en /me/vacation-balance")
    void testUnlinkedUserGetMyBalanceFails() throws Exception {
        mockMvc.perform(get("/api/v1/me/vacation-balance?year=2026")
                        .cookie(unlinkedColaboradorSessionA.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("EMPLOYEE_LINK_REQUIRED")));
    }

    @Test
    @Order(6)
    @DisplayName("Supervisor consulta colaborador de su sede autorizada exitosamente")
    void testSupervisorGetBalanceInScope() throws Exception {
        // supervisorSessionA1 tiene alcance sobre siteA1 (donde está empA1)
        mockMvc.perform(get("/api/v1/employees/" + empA1 + "/vacation-balance?year=2026")
                        .cookie(supervisorSessionA1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employeeId", is(empA1.toString())))
                .andExpect(jsonPath("$.totalDaysAllocated", is(35.0)));
    }

    @Test
    @Order(7)
    @DisplayName("Supervisor consulta colaborador fuera de su alcance y recibe 404 seguro (sin fuga de datos)")
    void testSupervisorGetBalanceOutOfScope() throws Exception {
        // supervisorSessionA1 tiene alcance en siteA1; empA2 está en siteA2
        mockMvc.perform(get("/api/v1/employees/" + empA2 + "/vacation-balance?year=2026")
                        .cookie(supervisorSessionA1.sessionCookie()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("EMPLOYEE_NOT_FOUND")));
    }

    @Test
    @Order(8)
    @DisplayName("Aislamiento Multi-Tenant: Admin de Org A no puede consultar empleado de Org B (404)")
    void testMultiTenantIsolation() throws Exception {
        mockMvc.perform(get("/api/v1/employees/" + empB1 + "/vacation-balance?year=2026")
                        .cookie(adminSessionA.sessionCookie()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("EMPLOYEE_NOT_FOUND")));
    }

    @Test
    @Order(9)
    @DisplayName("Colaborador no puede consultar el saldo de otro colaborador (403 ACCESS_DENIED)")
    void testColaboradorCannotAccessOtherEmployeeBalance() throws Exception {
        mockMvc.perform(get("/api/v1/employees/" + empA2 + "/vacation-balance?year=2026")
                        .cookie(colaboradorSessionA1.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS 3: HISTORIAL DEL LIBRO MAYOR
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(10)
    @DisplayName("Admin y supervisor autorizado consultan el libro mayor de movimientos")
    void testGetVacationTransactions() throws Exception {
        mockMvc.perform(get("/api/v1/employees/" + empA1 + "/vacation-balance/transactions?year=2026")
                        .cookie(adminSessionA.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].periodYear", is(2026)));

        // Supervisor de siteA1 también puede consultar
        mockMvc.perform(get("/api/v1/employees/" + empA1 + "/vacation-balance/transactions?year=2026")
                        .cookie(supervisorSessionA1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        // Supervisor de siteA2 recibe 404 (fuera de alcance)
        mockMvc.perform(get("/api/v1/employees/" + empA1 + "/vacation-balance/transactions?year=2026")
                        .cookie(supervisorSessionA2.sessionCookie()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("EMPLOYEE_NOT_FOUND")));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS 4: DESGLOSE DE VACACIONES EN SOLICITUDES DE AUSENCIA
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(11)
    @DisplayName("Solicitud de vacaciones incluye desglose anual vacationBreakdown en la respuesta")
    void testVacationBreakdownInAbsenceResponse() throws Exception {
        // Colaborador solicita 5 días de vacaciones para 2026
        String reqBody = """
                {
                  "startsAt": "2026-12-01T05:00:00Z",
                  "endsAt": "2026-12-06T05:00:00Z",
                  "reasonCode": "VACACIONES",
                  "explanation": "Vacaciones de fin de año"
                }
                """;

        MvcResult createRes = mockMvc.perform(post("/api/v1/me/absence-requests")
                        .cookie(colaboradorSessionA1.sessionCookie())
                        .header("X-CSRF-TOKEN", colaboradorSessionA1.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reasonCode", is("VACACIONES")))
                .andExpect(jsonPath("$.vacationBreakdown", hasSize(1)))
                .andExpect(jsonPath("$.vacationBreakdown[0].periodYear", is(2026)))
                .andExpect(jsonPath("$.vacationBreakdown[0].daysRequested", is(5.0)))
                .andReturn();

        String respJson = createRes.getResponse().getContentAsString();
        String absenceId = objectMapper.readTree(respJson).get("id").asString();

        // Consulta por ID también debe incluir el desglose
        mockMvc.perform(get("/api/v1/absence-requests/" + absenceId)
                        .cookie(colaboradorSessionA1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vacationBreakdown", hasSize(1)))
                .andExpect(jsonPath("$.vacationBreakdown[0].periodYear", is(2026)))
                .andExpect(jsonPath("$.vacationBreakdown[0].daysRequested", is(5.0)));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS 5: APROBACIÓN CON 409 PUBLISHED_ASSIGNMENT_CONFLICT SIN FUGA DE DATOS
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(12)
    @DisplayName("409 PUBLISHED_ASSIGNMENT_CONFLICT sin fuga de datos: solo revela sedes visibles para el actor")
    void testPublishedConflictWithoutDataLeakage() throws Exception {
        // Colaborador A1 solicita vacaciones para diciembre 2026
        Instant vacationStart = Instant.parse("2026-12-14T00:00:00Z");
        Instant vacationEnd = Instant.parse("2026-12-20T00:00:00Z");

        String reqBody = """
                {
                  "startsAt": "2026-12-14T00:00:00Z",
                  "endsAt": "2026-12-20T00:00:00Z",
                  "reasonCode": "VACACIONES",
                  "explanation": "Vacaciones diciembre"
                }
                """;

        MvcResult createRes = mockMvc.perform(post("/api/v1/me/absence-requests")
                        .cookie(colaboradorSessionA1.sessionCookie())
                        .header("X-CSRF-TOKEN", colaboradorSessionA1.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqBody))
                .andExpect(status().isCreated())
                .andReturn();

        UUID absenceId = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asString());

        // Crear 2 turnos publicados en conflicto:
        // Turno 1: en siteA1 (Sede Norte) -> VISIBLE para supervisorSessionA1
        Instant shift1Start = Instant.parse("2026-12-15T08:00:00Z");
        Instant shift1End = Instant.parse("2026-12-15T16:00:00Z");
        createPublishedShift(orgA, siteA1, posA, empA1, shift1Start, shift1End, policyA, adminSessionA.userId());

        // Turno 2: en siteA2 (Sede Sur) -> NO VISIBLE para supervisorSessionA1
        Instant shift2Start = Instant.parse("2026-12-16T08:00:00Z");
        Instant shift2End = Instant.parse("2026-12-16T16:00:00Z");
        createPublishedShift(orgA, siteA2, posA, empA1, shift2Start, shift2End, policyA, adminSessionA.userId());

        // Supervisor A1 intenta aprobar la solicitud
        // Tiene alcance en siteA1, pero el turno 2 pertenece a siteA2 (fuera de su alcance)
        MvcResult supervisorApprovalResult = mockMvc.perform(post("/api/v1/absence-requests/" + absenceId + "/approve")
                        .cookie(supervisorSessionA1.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisorSessionA1.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLISHED_ASSIGNMENT_CONFLICT")))
                .andExpect(jsonPath("$.hasExternalConflicts", is(true)))
                // IMPORTANTE: solo debe listar 1 turno (el de siteA1)
                .andExpect(jsonPath("$.conflictingShifts", hasSize(1)))
                .andExpect(jsonPath("$.conflictingShifts[0].siteName", is("Sede Norte")))
                .andReturn();

        String supervisorResp = supervisorApprovalResult.getResponse().getContentAsString();
        // Verificar categóricamente que NO se filtró el nombre de la sede no autorizada ni el horario del turno 2
        assertThat(supervisorResp).doesNotContain("Sede Sur");
        assertThat(supervisorResp).doesNotContain("2026-12-16T08:00:00Z");

        // Por el contrario, el ADMINISTRADOR intenta aprobar la misma solicitud:
        // El Administrador tiene alcance global, por lo que ve ambos turnos en conflicto
        MvcResult adminApprovalResult = mockMvc.perform(post("/api/v1/absence-requests/" + absenceId + "/approve")
                        .cookie(adminSessionA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminSessionA.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("PUBLISHED_ASSIGNMENT_CONFLICT")))
                .andExpect(jsonPath("$.hasExternalConflicts", is(false)))
                // El admin ve los 2 turnos en conflicto
                .andExpect(jsonPath("$.conflictingShifts", hasSize(2)))
                .andReturn();

        String adminResp = adminApprovalResult.getResponse().getContentAsString();
        assertThat(adminResp).contains("Sede Norte");
        assertThat(adminResp).contains("Sede Sur");
    }

    private void createPublishedShift(
            UUID orgId,
            UUID siteId,
            UUID posId,
            UUID employeeId,
            Instant shiftStart,
            Instant shiftEnd,
            UUID policyId,
            UUID adminUserId
    ) {
        LocalDate mondayWeekStart = shiftStart.atZone(ZoneOffset.UTC)
                .toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

        UUID scheduleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id)
                VALUES (?, ?, ?, ?, NULL);
                """, scheduleId, orgId, siteId, mondayWeekStart);

        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (
                    id, organization_id, schedule_id, base_publication_id, status, result_publication_id, created_by_user_id
                )
                VALUES (?, ?, ?, NULL, 'BORRADOR', NULL, ?);
                """, draftId, orgId, scheduleId, adminUserId);

        UUID changeSetId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint
                )
                VALUES (?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, NULL, 0, 0x01);
                """, changeSetId, orgId, scheduleId, adminUserId, policyId, draftId);

        UUID pubId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                )
                VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?);
                """, pubId, orgId, scheduleId, policyId, changeSetId);

        jdbc.update("""
                UPDATE schedules SET current_publication_id = ? WHERE organization_id = ? AND id = ?;
                """, pubId, orgId, scheduleId);

        UUID assignId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id) VALUES (?, ?, ?);
                """, assignId, orgId, scheduleId);

        UUID revId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number,
                    employee_id, position_id, starts_at, ends_at,
                    employee_name_snapshot, position_name_snapshot, created_by_user_id
                )
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Colaborador Test', 'Operador Logístico', ?);
                """, revId, orgId, scheduleId, assignId, employeeId, posId,
                OffsetDateTime.ofInstant(shiftStart, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(shiftEnd, ZoneOffset.UTC),
                adminUserId);

        jdbc.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, pubId, assignId, revId);
    }
}
