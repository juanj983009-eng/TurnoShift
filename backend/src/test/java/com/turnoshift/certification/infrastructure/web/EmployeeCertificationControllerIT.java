package com.turnoshift.certification.infrastructure.web;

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

import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: EmployeeCertificationController — Gestión de Acreditaciones Personales, Alcance Multisede e Idempotencia")
class EmployeeCertificationControllerIT {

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
            UUID userId,
            String email,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private UserSession createAndLoginUser(String role) throws Exception {
        return createAndLoginUserInOrg(role, UUID.randomUUID(), null);
    }

    private UserSession createAndLoginUserInOrg(String role, UUID orgId, String orgCodeParam) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = orgCodeParam != null ? orgCodeParam : "ORG-" + suffix;

        if (orgCodeParam == null) {
            jdbc.update("""
                    INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                        max_active_employees, max_active_sites)
                    VALUES (?, ?, 'Org Test', 'ACTIVA', 'America/Bogota', 50, 10)
                    """, orgId, orgCode);
        }

        UUID userId = UUID.randomUUID();
        String email = "user." + suffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version)
                VALUES (?, ?, ?, ?, 'Usuario Test', ?, ?, 1, 1)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role);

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

        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, userId, email, cookieToUse, authCsrf);
    }

    private UUID createSite(UUID orgId, String name) {
        String code = "SITE-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        return createSite(orgId, code, name, true);
    }

    private UUID createSite(UUID orgId, String code, String name, boolean isPrimary) {
        UUID siteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, siteId, orgId, code, name, isPrimary ? 1 : 0);
        return siteId;
    }

    private UUID createPosition(UUID orgId, String code, String name) {
        UUID posId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, posId, orgId, code, name);
        return posId;
    }

    private UUID createEmployee(UUID orgId, UUID siteId, String code, String displayName) {
        UUID posId = createPosition(orgId, "POS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT), "Puesto General");
        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id,
                    is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, employeeId, orgId, code, displayName, posId, siteId);
        return employeeId;
    }

    private void linkUserToEmployee(UUID userId, UUID employeeId) {
        jdbc.update("""
                UPDATE app_users SET employee_id = ? WHERE id = ?
                """, employeeId, userId);
    }

    private void assignSupervisorSiteScope(UUID orgId, UUID userId, UUID siteId) {
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_at)
                VALUES (?, ?, ?, SYSUTCDATETIME())
                """, orgId, userId, siteId);
    }

    private UUID createCertification(UUID orgId, String code, String name, boolean isActive) {
        UUID certId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, certId, orgId, code, name, isActive ? 1 : 0);
        return certId;
    }

    // =========================================================================
    // 1. Permisos de Roles y Control de Acceso
    // =========================================================================

    @Test
    @DisplayName("1. ADMINISTRADOR puede otorgar acreditaciones; SUPERVISOR y COLABORADOR reciben 403 en escritura")
    void permissions_grantAccreditation() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession supervisor = createAndLoginUserInOrg("SUPERVISOR", admin.orgId(), admin.orgCode());
        UserSession colaborador = createAndLoginUserInOrg("COLABORADOR", admin.orgId(), admin.orgCode());

        UUID siteId = createSite(admin.orgId(), "Sede Central");
        UUID employeeId = createEmployee(admin.orgId(), siteId, "EMP-01", "Ana García");
        UUID certId = createCertification(admin.orgId(), "BLS-01", "Soporte Vital Básico", true);

        String grantJson = """
                {
                  "certificationId": "%s",
                  "validFrom": "2026-01-01",
                  "validUntil": "2026-12-31"
                }
                """.formatted(certId);

        // SUPERVISOR -> 403
        mockMvc.perform(post("/api/v1/employees/" + employeeId + "/certifications")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(grantJson))
                .andExpect(status().isForbidden());

        // COLABORADOR -> 403
        mockMvc.perform(post("/api/v1/employees/" + employeeId + "/certifications")
                        .cookie(colaborador.sessionCookie())
                        .header("X-CSRF-TOKEN", colaborador.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(grantJson))
                .andExpect(status().isForbidden());

        // ADMINISTRADOR -> 201 Created
        mockMvc.perform(post("/api/v1/employees/" + employeeId + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(grantJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.employeeId").value(employeeId.toString()))
                .andExpect(jsonPath("$.certificationId").value(certId.toString()))
                .andExpect(jsonPath("$.certificationCode").value("BLS-01"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.validFrom").value("2026-01-01"))
                .andExpect(jsonPath("$.validUntil").value("2026-12-31"))
                .andExpect(jsonPath("$.lockVersion").value(0));
    }

    // =========================================================================
    // 2. Aislamiento Multisede y Privacidad de Colaboradores
    // =========================================================================

    @Test
    @DisplayName("2. SUPERVISOR consulta personal de su sede; recibe 404 al consultar empleado fuera de su alcance")
    void multisite_supervisorScopeIsolation() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession supervisor = createAndLoginUserInOrg("SUPERVISOR", admin.orgId(), admin.orgCode());

        UUID siteA = createSite(admin.orgId(), "SITE-N", "Sede Norte", true);
        UUID siteB = createSite(admin.orgId(), "SITE-S", "Sede Sur", false);

        // Supervisor solo tiene alcance sobre Sede Norte
        assignSupervisorSiteScope(admin.orgId(), supervisor.userId(), siteA);

        UUID empInScope = createEmployee(admin.orgId(), siteA, "EMP-N1", "Carlos Méndez");
        UUID empOutOfScope = createEmployee(admin.orgId(), siteB, "EMP-S1", "Diana Pérez");

        UUID certId = createCertification(admin.orgId(), "ACLS-01", "Soporte Cardiovascular Avanzado", true);

        // Crear acreditación para empInScope
        mockMvc.perform(post("/api/v1/employees/" + empInScope + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-01-01"
                                }
                                """.formatted(certId)))
                .andExpect(status().isCreated());

        // Supervisor consulta empInScope -> 200 OK
        mockMvc.perform(get("/api/v1/employees/" + empInScope + "/certifications")
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].certificationCode").value("ACLS-01"));

        // Supervisor consulta empOutOfScope -> 404 NOT_FOUND (sin revelar si existe en Sede Sur)
        mockMvc.perform(get("/api/v1/employees/" + empOutOfScope + "/certifications")
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NOT_FOUND"));
    }

    // =========================================================================
    // 3. Titularidad de Colaborador y Endpoint /my/certifications
    // =========================================================================

    @Test
    @DisplayName("3. COLABORADOR consulta sus propias acreditaciones y recibe 403 para colaboradores ajenos")
    void ownership_colaboradorAccess() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession colabUser1 = createAndLoginUserInOrg("COLABORADOR", admin.orgId(), admin.orgCode());
        UserSession colabUser2 = createAndLoginUserInOrg("COLABORADOR", admin.orgId(), admin.orgCode());

        UUID site = createSite(admin.orgId(), "Sede General");
        UUID emp1 = createEmployee(admin.orgId(), site, "EMP-C1", "Elena Ríos");
        UUID emp2 = createEmployee(admin.orgId(), site, "EMP-C2", "Fernando Castro");

        linkUserToEmployee(colabUser1.userId(), emp1);
        linkUserToEmployee(colabUser2.userId(), emp2);

        UUID cert = createCertification(admin.orgId(), "EPI-01", "Control de Infecciones", true);

        // Administrador otorga acreditación a emp1
        mockMvc.perform(post("/api/v1/employees/" + emp1 + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-01-01"
                                }
                                """.formatted(cert)))
                .andExpect(status().isCreated());

        // colabUser1 consulta sus propias acreditaciones vía /employees/{emp1}/certifications -> 200 OK
        mockMvc.perform(get("/api/v1/employees/" + emp1 + "/certifications")
                        .cookie(colabUser1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].certificationCode").value("EPI-01"));

        // colabUser1 consulta vía /api/v1/my/certifications -> 200 OK
        mockMvc.perform(get("/api/v1/my/certifications")
                        .cookie(colabUser1.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].certificationCode").value("EPI-01"));

        // colabUser1 intenta consultar acreditaciones de emp2 -> 403 Forbidden
        mockMvc.perform(get("/api/v1/employees/" + emp2 + "/certifications")
                        .cookie(colabUser1.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // Usuario sin empleado vinculado llama a /my/certifications -> 400 EMPLOYEE_LINK_REQUIRED
        UserSession unlinkedUser = createAndLoginUserInOrg("COLABORADOR", admin.orgId(), admin.orgCode());
        mockMvc.perform(get("/api/v1/my/certifications")
                        .cookie(unlinkedUser.sessionCookie()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_LINK_REQUIRED"));
    }

    // =========================================================================
    // 4. Renovación Futura e Historial sin Invalidación Anticipada
    // =========================================================================

    @Test
    @DisplayName("4. Renovación futura permitida mientras la actual sigue vigente; detecta colisión temporal (overlap)")
    void futureRenewal_andOverlapValidation() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID site = createSite(admin.orgId(), "Sede A");
        UUID emp = createEmployee(admin.orgId(), site, "EMP-REN", "Raúl Ortiz");
        UUID cert = createCertification(admin.orgId(), "RAD-01", "Protección Radiológica", true);

        // 1. Periodo actual: 2026-01-01 a 2026-12-31
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-01-01",
                                  "validUntil": "2026-12-31"
                                }
                                """.formatted(cert)))
                .andExpect(status().isCreated());

        // 2. Renovación futura: 2027-01-01 a 2027-12-31 (periodos disjuntos y consecutivos sin hueco) -> 201 Created
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2027-01-01",
                                  "validUntil": "2027-12-31"
                                }
                                """.formatted(cert)))
                .andExpect(status().isCreated());

        // 3. Consultar historial: ambas acreditaciones existen y están ACTIVE
        mockMvc.perform(get("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"));

        // 4. Intento de solapamiento: 2026-06-01 a 2026-08-31 se solapa con el periodo actual -> 409 Overlap
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-06-01",
                                  "validUntil": "2026-08-31"
                                }
                                """.formatted(cert)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_CERTIFICATION_OVERLAP"));
    }

    // =========================================================================
    // 5. Modificación de Vigencia y Concurrencia Optimista
    // =========================================================================

    @Test
    @DisplayName("5. Modificar vigencia actualiza fechas e incrementa versión; conflicto 409 en versión desactualizada")
    void updateValidity_andOptimisticLocking() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID site = createSite(admin.orgId(), "Sede Central");
        UUID emp = createEmployee(admin.orgId(), site, "EMP-VAL", "Sofía Luna");
        UUID cert = createCertification(admin.orgId(), "CPR-01", "RCP Adulto", true);

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-01-01",
                                  "validUntil": "2026-06-30"
                                }
                                """.formatted(cert)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode createdNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String accreditationId = createdNode.get("id").asString();
        long lockVersion = createdNode.get("lockVersion").asLong();
        assertThat(lockVersion).isEqualTo(0L);

        // 1. Actualización exitosa con expectedLockVersion = 0
        mockMvc.perform(put("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/validity")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "validFrom": "2026-01-01",
                                  "validUntil": "2026-08-31",
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validUntil").value("2026-08-31"))
                .andExpect(jsonPath("$.lockVersion").value(1));

        // 2. Actualización con versión obsoleta (esperaba 0 pero ahora es 1) -> 409 CONCURRENT_MODIFICATION
        mockMvc.perform(patch("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/validity")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "validFrom": "2026-01-01",
                                  "validUntil": "2026-09-30",
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    // =========================================================================
    // 6. Revocación con Motivo Obligatorio y Protección contra Modificación
    // =========================================================================

    @Test
    @DisplayName("6. Revocación exige motivo no vacío, congela estado y rechaza modificaciones posteriores con 409")
    void revoke_mandatoryReasonAndImmutable() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID site = createSite(admin.orgId(), "Sede Central");
        UUID emp = createEmployee(admin.orgId(), site, "EMP-REV", "Gabriel Vargas");
        UUID cert = createCertification(admin.orgId(), "TOX-01", "Manejo de Tóxicos", true);

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "certificationId": "%s",
                                  "validFrom": "2026-01-01"
                                }
                                """.formatted(cert)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode createdNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String accreditationId = createdNode.get("id").asString();

        // 1. Intento de revocación sin motivo o con motivo vacío -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/revoke")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "   ",
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 2. Revocación exitosa con motivo justificado -> 200 OK
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/revoke")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "Pérdida sobrevenida de acreditación oficial",
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.revocationReason").value("Pérdida sobrevenida de acreditación oficial"))
                .andExpect(jsonPath("$.revokedAt").isNotEmpty())
                .andExpect(jsonPath("$.revokedByUserId").value(admin.userId().toString()))
                .andExpect(jsonPath("$.lockVersion").value(1));

        // 3. Intento de re-revocar la misma acreditación -> 409 EMPLOYEE_CERTIFICATION_REVOKED
        mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/revoke")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "Segundo intento",
                                  "expectedLockVersion": 1
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_CERTIFICATION_REVOKED"));

        // 4. Intento de modificar la vigencia de la acreditación ya revocada -> 409 EMPLOYEE_CERTIFICATION_REVOKED
        mockMvc.perform(put("/api/v1/employees/" + emp + "/certifications/" + accreditationId + "/validity")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "validFrom": "2026-02-01",
                                  "expectedLockVersion": 1
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_CERTIFICATION_REVOKED"));
    }

    // =========================================================================
    // 7. Deduplicación e Idempotencia con Idempotency-Key
    // =========================================================================

    @Test
    @DisplayName("7. Replay determinista de creación y modificación con Idempotency-Key devuelve respuesta original con cabecera Idempotency-Replayed")
    void idempotency_replays() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID site = createSite(admin.orgId(), "Sede Central");
        UUID emp = createEmployee(admin.orgId(), site, "EMP-IDEM", "Marta Navarro");
        UUID cert = createCertification(admin.orgId(), "FAR-01", "Farmacología", true);

        String idemKey = UUID.randomUUID().toString();
        String payload = """
                {
                  "certificationId": "%s",
                  "validFrom": "2026-01-01"
                }
                """.formatted(cert);

        // Primer envío -> 201 Created
        MvcResult firstResult = mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        String firstId = objectMapper.readTree(firstResult.getResponse().getContentAsString()).get("id").asString();

        // Replay idéntico con la misma clave -> 200/201 con cabecera Idempotency-Replayed: true
        MvcResult replayResult = mockMvc.perform(post("/api/v1/employees/" + emp + "/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andReturn();

        String replayedId = objectMapper.readTree(replayResult.getResponse().getContentAsString()).get("id").asString();
        assertThat(replayedId).isEqualTo(firstId);

        // Verificar que en la base de datos sólo existe 1 registro
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employee_certifications WHERE organization_id = ? AND employee_id = ?",
                Integer.class,
                admin.orgId(),
                emp
        );
        assertThat(count).isEqualTo(1);
    }
}
