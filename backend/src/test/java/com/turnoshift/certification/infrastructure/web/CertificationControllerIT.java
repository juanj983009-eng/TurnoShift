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
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;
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
@DisplayName("IT: CertificationController — HTTP Seguro, Concurrente e Idempotente del Catálogo y Requisitos")
class CertificationControllerIT {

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
                    VALUES (?, ?, 'Org Test', 'ACTIVA', 'America/Bogota', 10, 1)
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

    private UUID createPosition(UUID orgId, String code, String name) {
        UUID posId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, posId, orgId, code, name);
        return posId;
    }

    // =========================================================================
    // 1. Roles y Permisos
    // =========================================================================

    @Test
    @DisplayName("1. ADMINISTRADOR puede crear, editar y activar certificaciones; SUPERVISOR recibe 403; COLABORADOR recibe 403")
    void permissions_createAndModifyCertifications() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession supervisor = createAndLoginUserInOrg("SUPERVISOR", admin.orgId(), admin.orgCode());
        UserSession colaborador = createAndLoginUserInOrg("COLABORADOR", admin.orgId(), admin.orgCode());

        String createPayload = """
                {
                  "code": "BLS-01",
                  "name": "Soporte Vital Básico",
                  "description": "Curso básico de reanimación"
                }
                """;

        // SUPERVISOR intenta crear -> 403
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isForbidden());

        // COLABORADOR intenta consultar -> 403
        mockMvc.perform(get("/api/v1/organization/certifications")
                        .cookie(colaborador.sessionCookie()))
                .andExpect(status().isForbidden());

        // ADMINISTRADOR crea exitosamente -> 201
        MvcResult createResult = mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("BLS-01"))
                .andExpect(jsonPath("$.name").value("Soporte Vital Básico"))
                .andExpect(jsonPath("$.isActive").value(true))
                .andExpect(jsonPath("$.lockVersion").value(0))
                .andReturn();

        String certId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asString();

        // SUPERVISOR puede consultar el catálogo -> 200
        mockMvc.perform(get("/api/v1/organization/certifications")
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("BLS-01"));

        // SUPERVISOR puede consultar por ID -> 200
        mockMvc.perform(get("/api/v1/organization/certifications/" + certId)
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(certId));

        // SUPERVISOR intenta editar -> 403
        String updatePayload = """
                {
                  "name": "Soporte Vital Avanzado",
                  "description": "Actualizado",
                  "expectedLockVersion": 0
                }
                """;
        mockMvc.perform(put("/api/v1/organization/certifications/" + certId)
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isForbidden());

        // ADMINISTRADOR actualiza exitosamente -> 200
        mockMvc.perform(put("/api/v1/organization/certifications/" + certId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Soporte Vital Avanzado"))
                .andExpect(jsonPath("$.lockVersion").value(1));

        // SUPERVISOR intenta cambiar estado -> 403
        String statusPayload = """
                {
                  "isActive": false,
                  "expectedLockVersion": 1
                }
                """;
        mockMvc.perform(patch("/api/v1/organization/certifications/" + certId + "/status")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusPayload))
                .andExpect(status().isForbidden());

        // ADMINISTRADOR desactiva certificación -> 200
        mockMvc.perform(patch("/api/v1/organization/certifications/" + certId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false))
                .andExpect(jsonPath("$.lockVersion").value(2));
    }

    // =========================================================================
    // 2. Unicidad de Código y Aislamiento Multi-Tenant
    // =========================================================================

    @Test
    @DisplayName("2. Unicidad de código por organización y aislamiento entre organizaciones distintas")
    void codeUniquenessAndTenantIsolation() throws Exception {
        UserSession org1Admin = createAndLoginUser("ADMINISTRADOR");
        UserSession org2Admin = createAndLoginUser("ADMINISTRADOR");

        String payload = """
                {
                  "code": "ACLS-2026",
                  "name": "Soporte Cardiovascular Avanzado"
                }
                """;

        // Org 1 crea ACLS-2026 -> 201
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(org1Admin.sessionCookie())
                        .header("X-CSRF-TOKEN", org1Admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("ACLS-2026"));

        // Org 1 intenta duplicar código ACLS-2026 -> 409 CERTIFICATION_CODE_ALREADY_EXISTS
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(org1Admin.sessionCookie())
                        .header("X-CSRF-TOKEN", org1Admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CERTIFICATION_CODE_ALREADY_EXISTS"));

        // Org 2 puede crear el mismo código ACLS-2026 sin colisionar -> 201
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(org2Admin.sessionCookie())
                        .header("X-CSRF-TOKEN", org2Admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("ACLS-2026"));

        // Org 2 no ve las certificaciones de Org 1
        mockMvc.perform(get("/api/v1/organization/certifications")
                        .cookie(org2Admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    // =========================================================================
    // 3. Idempotencia de Creación y Modificación
    // =========================================================================

    @Test
    @DisplayName("3. Idempotencia: el replay exacto retorna respuesta previa con Idempotency-Replayed")
    void idempotencyReplay() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID idempotencyKey = UUID.randomUUID();

        String payload = """
                {
                  "code": "PALS-EXP",
                  "name": "Soporte Vital Avanzado Pediátrico"
                }
                """;

        // Primer intento: 201
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.code").value("PALS-EXP"));

        // Replay con misma clave: 201 con header Idempotency-Replayed
        mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("PALS-EXP"));

        // Confirma en BD que solo existe 1 fila
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM certifications WHERE organization_id = ? AND code = 'PALS-EXP'",
                Integer.class, admin.orgId());
        assertThat(count).isEqualTo(1);
    }

    // =========================================================================
    // 4. Concurrencia Optimista en Modificaciones
    // =========================================================================

    @Test
    @DisplayName("4. Concurrencia optimista: expectedLockVersion desactualizado produce 409 CONCURRENT_MODIFICATION")
    void optimisticLockingConflict() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        String createPayload = """
                {
                  "code": "LOCK-TEST",
                  "name": "Prueba de Bloqueo"
                }
                """;

        MvcResult createRes = mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andReturn();

        String certId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asString();

        // Actualización con versión 0 -> éxito, pasa a lockVersion = 1
        String updatePayload = """
                {
                  "name": "Prueba de Bloqueo Modificada",
                  "expectedLockVersion": 0
                }
                """;
        mockMvc.perform(put("/api/v1/organization/certifications/" + certId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockVersion").value(1));

        // Intento con versión 0 obsoleta -> 409 CONCURRENT_MODIFICATION
        mockMvc.perform(put("/api/v1/organization/certifications/" + certId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    // =========================================================================
    // 5. Requisitos por Puesto: Asignación, Reemplazo y Detección Concurrente
    // =========================================================================

    @Test
    @DisplayName("5. Gestión de requisitos por puesto: consulta, asignación, reemplazo atómico y concurrencia de puesto")
    void positionCertificationRequirementsFlow() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession supervisor = createAndLoginUserInOrg("SUPERVISOR", admin.orgId(), admin.orgCode());

        UUID positionId = createPosition(admin.orgId(), "ENF-UCI", "Enfermero UCI");

        // 5.1 Puesto sin requisitos devuelve lista vacía con 200 OK
        mockMvc.perform(get("/api/v1/organization/positions/" + positionId + "/certification-requirements")
                        .cookie(supervisor.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionId").value(positionId.toString()))
                .andExpect(jsonPath("$.positionCode").value("ENF-UCI"))
                .andExpect(jsonPath("$.requirements").isEmpty());

        // Crear 2 certificaciones activas
        MvcResult c1Res = mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REQ-01",
                                  "name": "Cuidados Críticos"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String c1Id = objectMapper.readTree(c1Res.getResponse().getContentAsString()).get("id").asString();

        MvcResult c2Res = mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REQ-02",
                                  "name": "Manejo de Vía Aérea"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String c2Id = objectMapper.readTree(c2Res.getResponse().getContentAsString()).get("id").asString();

        // 5.2 SUPERVISOR intenta asignar requisitos -> 403
        String assignPayload = """
                {
                  "certificationIds": ["%s", "%s"],
                  "expectedPositionLockVersion": 0
                }
                """.formatted(c1Id, c2Id);
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId + "/certification-requirements")
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignPayload))
                .andExpect(status().isForbidden());

        // 5.3 ADMINISTRADOR asigna [c1, c2] con expectedPositionLockVersion = 0 -> 200 OK y positionLockVersion = 1
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId + "/certification-requirements")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionLockVersion").value(1))
                .andExpect(jsonPath("$.requirements.length()").value(2));

        // 5.4 Intento de asignación concurrente con expectedPositionLockVersion = 0 obsoleto -> 409 CONCURRENT_MODIFICATION
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId + "/certification-requirements")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));

        // 5.5 Reemplazo atómico con solo [c1] incrementa versión de puesto a 2 y elimina c2 de requisitos
        String replacePayload = """
                {
                  "certificationIds": ["%s"],
                  "expectedPositionLockVersion": 1
                }
                """.formatted(c1Id);
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId + "/certification-requirements")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(replacePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionLockVersion").value(2))
                .andExpect(jsonPath("$.requirements.length()").value(1))
                .andExpect(jsonPath("$.requirements[0].certificationId").value(c1Id));

        // Confirma en BD que solo hay 1 requisito asociado al puesto
        Integer reqCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM position_certification_requirements WHERE organization_id = ? AND position_id = ?",
                Integer.class, admin.orgId(), positionId);
        assertThat(reqCount).isEqualTo(1);
    }

    // =========================================================================
    // 6. Desactivar Certificación Conserva Relaciones pero Impide Nuevas Asignaciones
    // =========================================================================

    @Test
    @DisplayName("6. Desactivar certificación conserva requisitos existentes pero bloquea nuevas asignaciones (409 CERTIFICATION_INACTIVE)")
    void deactivatingCertificationPreservesExistingAndBlocksNewAssignments() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        UUID positionId1 = createPosition(admin.orgId(), "POS-01", "Puesto Uno");
        UUID positionId2 = createPosition(admin.orgId(), "POS-02", "Puesto Dos");

        // Crear certificación activa
        MvcResult cRes = mockMvc.perform(post("/api/v1/organization/certifications")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "DEACT-TEST",
                                  "name": "Certificación para Desactivar"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String certId = objectMapper.readTree(cRes.getResponse().getContentAsString()).get("id").asString();

        // Asignar al puesto 1 mientras está activa
        String assignP1 = """
                {
                  "certificationIds": ["%s"],
                  "expectedPositionLockVersion": 0
                }
                """.formatted(certId);
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId1 + "/certification-requirements")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignP1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requirements.length()").value(1))
                .andExpect(jsonPath("$.requirements[0].certificationActive").value(true));

        // Desactivar la certificación
        mockMvc.perform(patch("/api/v1/organization/certifications/" + certId + "/status")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "isActive": false,
                                  "expectedLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        // 6.1 Puesto 1 sigue conservando el requisito, pero ahora certificationActive es false
        mockMvc.perform(get("/api/v1/organization/positions/" + positionId1 + "/certification-requirements")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requirements.length()").value(1))
                .andExpect(jsonPath("$.requirements[0].certificationCode").value("DEACT-TEST"))
                .andExpect(jsonPath("$.requirements[0].certificationActive").value(false));

        // Confirma en BD que la fila sigue existiendo
        Integer countInDb = jdbc.queryForObject(
                "SELECT COUNT(*) FROM position_certification_requirements WHERE organization_id = ? AND position_id = ? AND certification_id = ?",
                Integer.class, admin.orgId(), positionId1, UUID.fromString(certId));
        assertThat(countInDb).isEqualTo(1);

        // 6.2 Puesto 2 intenta asignar la certificación inactiva -> 409 CERTIFICATION_INACTIVE
        String assignP2 = """
                {
                  "certificationIds": ["%s"],
                  "expectedPositionLockVersion": 0
                }
                """.formatted(certId);
        mockMvc.perform(put("/api/v1/organization/positions/" + positionId2 + "/certification-requirements")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignP2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CERTIFICATION_INACTIVE"));
    }
}
