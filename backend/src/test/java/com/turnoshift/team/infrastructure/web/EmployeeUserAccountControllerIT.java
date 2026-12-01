package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.domain.PasswordBlocklist;
import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@Import(EmployeeUserAccountControllerIT.TestBlocklistConfig.class)
@DisplayName("IT: EmployeeUserAccountController — Acceso Inicial de Colaboradores y Supervisores")
class EmployeeUserAccountControllerIT {

    @TestConfiguration
    static class TestBlocklistConfig {
        @Bean
        @Primary
        PasswordBlocklist testPasswordBlocklist() {
            PasswordBlocklist mock = Mockito.mock(PasswordBlocklist.class);
            Mockito.when(mock.estaBloquada(Mockito.anyString())).thenReturn(false);
            return mock;
        }
    }

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense()
                    .withStartupTimeout(Duration.ofMinutes(5));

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
            String csrfToken,
            UUID siteId,
            UUID positionId
    ) {}

    private record OperatorSession(
            UUID operatorId,
            Cookie sessionCookie,
            String csrfToken
    ) {}

    private record CsrfPair(Cookie cookie, String token) {}

    private CsrfPair getAnonymousCsrf() throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = csrfResult.getResponse().getCookie("TSESSIONID");
        String token = objectMapper.readTree(csrfResult.getResponse().getContentAsString()).get("token").asString();
        return new CsrfPair(cookie, token);
    }

    private UserSession createAndLoginUser(String role) throws Exception {
        UUID orgId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String orgCode = "ORG-" + suffix;

        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test', 'ACTIVA', 'America/Bogota', 50, 1)
                """, orgId, orgCode);

        UUID siteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Principal', 1)
                """, siteId, orgId, "SEDE-" + suffix);

        UUID positionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto General', 1)
                """, positionId, orgId, "POS-" + suffix);

        UUID userId = UUID.randomUUID();
        String email = "admin." + suffix.toLowerCase(Locale.ROOT) + "@empresa.example";
        String plainPassword = "PasswordSegura2026!";
        String passwordHash = passwordService.codificar(plainPassword);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name,
                    password_hash, role_code, is_active, auth_version)
                VALUES (?, ?, ?, ?, 'Admin Test', ?, ?, 1, 1)
                """, userId, orgId, email, email.toLowerCase(Locale.ROOT), passwordHash, role);

        CsrfPair csrf = getAnonymousCsrf();

        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(orgCode, email, plainPassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-CSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        Cookie authCookie = loginResult.getResponse().getCookie("TSESSIONID");
        Cookie cookieToUse = authCookie != null ? authCookie : csrf.cookie();

        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new UserSession(orgId, orgCode, userId, email, cookieToUse, authCsrf, siteId, positionId);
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

        CsrfPair csrf = getAnonymousCsrf();

        String loginJson = """
                {
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(email, plainPassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/operator/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-CSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        Cookie authCookie = loginResult.getResponse().getCookie("TSESSIONID");
        Cookie cookieToUse = authCookie != null ? authCookie : csrf.cookie();

        MvcResult authCsrfResult = mockMvc.perform(get("/api/v1/auth/csrf").cookie(cookieToUse))
                .andExpect(status().isOk())
                .andReturn();
        String authCsrf = objectMapper.readTree(authCsrfResult.getResponse().getContentAsString()).get("token").asString();

        return new OperatorSession(opId, cookieToUse, authCsrf);
    }

    private UUID createEmployee(UUID orgId, UUID siteId, UUID positionId, String code, String displayName, boolean active) {
        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, site_id, position_id, code, display_name, is_active, lock_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 0)
                """, employeeId, orgId, siteId, positionId, code, displayName, active ? 1 : 0);
        return employeeId;
    }

    private String extractRawToken(String setupLink) {
        int tokenIdx = setupLink.indexOf("#token=");
        assertThat(tokenIdx).isGreaterThan(0);
        return setupLink.substring(tokenIdx + "#token=".length());
    }

    @Test
    @DisplayName("Flujo completo COLABORADOR: crear cuenta -> emitir enlace -> inspect 200 -> complete 204 -> login 200 con rol COLABORADOR")
    void flujoCompleto_colaborador_activacionYLogin() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-COLAB-1", "Carlos Mendoza", true);

        // 1. Resumen inicial: sin cuenta vinculada
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.hasAccount").value(false))
                .andExpect(jsonPath("$.employeeId").value(employeeId.toString()))
                .andExpect(jsonPath("$.userId").doesNotExist());

        // 2. Administrador crea la cuenta con rol COLABORADOR
        String targetEmail = "carlos.mendoza." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        String createJson = """
                {
                  "email": "%s",
                  "role": "COLABORADOR"
                }
                """.formatted(targetEmail);

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.employeeId").value(employeeId.toString()))
                .andExpect(jsonPath("$.email").value(targetEmail))
                .andExpect(jsonPath("$.role").value("COLABORADOR"))
                .andExpect(jsonPath("$.setupLink").isString())
                .andExpect(jsonPath("$.expiresAt").isString())
                .andReturn();

        JsonNode createdNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID newUserId = UUID.fromString(createdNode.get("userId").asString());
        String setupLink = createdNode.get("setupLink").asString();
        String rawToken = extractRawToken(setupLink);

        // 3. Resumen tras creación: cuenta vinculada pero pendiente de activación
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasAccount").value(true))
                .andExpect(jsonPath("$.userId").value(newUserId.toString()))
                .andExpect(jsonPath("$.email").value(targetEmail))
                .andExpect(jsonPath("$.role").value("COLABORADOR"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.hasPasswordSet").value(false));

        // 4. Colaborador inspecciona el token vía endpoint público
        CsrfPair anonCsrf = getAnonymousCsrf();
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(rawToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.purpose").value("INITIAL_SETUP"));

        // 5. Colaborador completa el establecimiento de su contraseña
        String employeePassword = "PasswordColaborador2026!";
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "%s"
                                }
                                """.formatted(rawToken, employeePassword)))
                .andExpect(status().isNoContent());

        // 6. Colaborador inicia sesión con su contraseña recién configurada
        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(admin.orgCode(), targetEmail, employeePassword);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(newUserId.toString()))
                .andExpect(jsonPath("$.user.role").value("COLABORADOR"))
                .andExpect(jsonPath("$.user.employeeId").value(employeeId.toString()))
                .andReturn();

        Cookie colabSessionCookie = loginResult.getResponse().getCookie("TSESSIONID");
        assertThat(colabSessionCookie).isNotNull();

        // 7. Resumen ahora indica contraseña configurada
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasAccount").value(true))
                .andExpect(jsonPath("$.hasPasswordSet").value(true));
    }

    @Test
    @DisplayName("Flujo completo SUPERVISOR: crear cuenta -> emitir enlace -> completar -> login con rol SUPERVISOR")
    void flujoCompleto_supervisor_activacionYLogin() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-SUP-1", "Lucia Fernandez", true);

        String targetEmail = "lucia.fernandez." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        String createJson = """
                {
                  "email": "%s",
                  "role": "SUPERVISOR"
                }
                """.formatted(targetEmail);

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("SUPERVISOR"))
                .andReturn();

        JsonNode createdNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID newUserId = UUID.fromString(createdNode.get("userId").asString());
        String rawToken = extractRawToken(createdNode.get("setupLink").asString());

        CsrfPair anonCsrf = getAnonymousCsrf();
        String supervisorPassword = "PasswordSupervisor2026!";
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "%s"
                                }
                                """.formatted(rawToken, supervisorPassword)))
                .andExpect(status().isNoContent());

        String loginJson = """
                {
                  "organizationCode": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(admin.orgCode(), targetEmail, supervisorPassword);

        mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(newUserId.toString()))
                .andExpect(jsonPath("$.user.role").value("SUPERVISOR"))
                .andExpect(jsonPath("$.user.employeeId").value(employeeId.toString()));
    }

    @Test
    @DisplayName("Token de un solo uso: segundo intento de completar contraseña es rechazado con 422 RESET_LINK_INVALID")
    void tokenEsDeUnSoloUso_reintentoFalla() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-SINGLE-1", "Raul Gomez", true);

        String createJson = """
                {
                  "email": "raul.gomez@empresa.example",
                  "role": "COLABORADOR"
                }
                """;

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isCreated())
                .andReturn();

        String rawToken = extractRawToken(objectMapper.readTree(createResult.getResponse().getContentAsString()).get("setupLink").asString());

        CsrfPair anonCsrf = getAnonymousCsrf();
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordSegura2026!"
                                }
                                """.formatted(rawToken)))
                .andExpect(status().isNoContent());

        // Reintento con el mismo token consumido
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "OtraPasswordSegura2026!"
                                }
                                """.formatted(rawToken)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID"));
    }

    @Test
    @DisplayName("Reemisión de enlace: revoca token pendiente previo y emite uno nuevo funcional")
    void reemision_revocaTokenAnteriorYEmiteNuevo() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-REISSUE-1", "Diana Prince", true);

        String targetEmail = "diana.prince." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        String createJson = """
                {
                  "email": "%s",
                  "role": "COLABORADOR"
                }
                """.formatted(targetEmail);

        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isCreated())
                .andReturn();

        String token1 = extractRawToken(objectMapper.readTree(createResult.getResponse().getContentAsString()).get("setupLink").asString());

        // Reemitir enlace
        MvcResult reissueResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.setupLink").isString())
                .andReturn();

        String token2 = extractRawToken(objectMapper.readTree(reissueResult.getResponse().getContentAsString()).get("setupLink").asString());
        assertThat(token2).isNotEqualTo(token1);

        CsrfPair anonCsrf = getAnonymousCsrf();

        // Token 1 fue revocado
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(token1)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID"));

        // Token 2 es plenamente válido
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(token2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        // Completar contraseña con Token 2 funciona exitosamente
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordDiana2026!"
                                }
                                """.formatted(token2)))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("Seguridad: endpoints restringidos a ADMINISTRADOR; anónimo, CSRF inválido, SUPERVISOR, COLABORADOR y operador son rechazados")
    void seguridad_soloAdministradorPermitido() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UserSession supervisor = createAndLoginUser("SUPERVISOR");
        UserSession colab = createAndLoginUser("COLABORADOR");
        OperatorSession operator = createAndLoginOperator();

        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-SEC-1", "Security Test", true);
        String createJson = """
                {
                  "email": "sec.test@empresa.example",
                  "role": "COLABORADOR"
                }
                """;

        // 1. Sin sesión -> 401 SESSION_REQUIRED
        CsrfPair anonCsrf = getAnonymousCsrf();
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(anonCsrf.cookie()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));

        // 2. Con sesión de Admin pero sin CSRF -> 403 CSRF_INVALID
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        // 3. Con sesión de Admin pero CSRF inválido -> 403 CSRF_INVALID
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", "token-invalido-12345")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        // 4. SUPERVISOR intentando acceder -> 403 ACCESS_DENIED
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(supervisor.sessionCookie())
                        .header("X-CSRF-TOKEN", supervisor.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // 5. COLABORADOR intentando acceder -> 403 ACCESS_DENIED
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(colab.sessionCookie())
                        .header("X-CSRF-TOKEN", colab.csrfToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // 6. PLATFORM OPERATOR intentando acceder -> 403 ACCESS_DENIED
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(operator.sessionCookie())
                        .header("X-CSRF-TOKEN", operator.csrfToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Aislamiento multi-tenant: Admin de Org A no puede consultar ni crear cuenta para colaborador de Org B")
    void aislamientoMultitenant() throws Exception {
        UserSession adminA = createAndLoginUser("ADMINISTRADOR");
        UserSession adminB = createAndLoginUser("ADMINISTRADOR");

        UUID employeeBId = createEmployee(adminB.orgId(), adminB.siteId(), adminB.positionId(), "EMP-B-1", "Colaborador Org B", true);

        // Admin A intenta consultar cuenta de Colaborador B -> 404 EMPLOYEE_NOT_FOUND
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeBId)
                        .cookie(adminA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminA.csrfToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NOT_FOUND"));

        // Admin A intenta crear cuenta para Colaborador B -> 404 EMPLOYEE_NOT_FOUND
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeBId)
                        .cookie(adminA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminA.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "hacker@empresa.example",
                                  "role": "COLABORADOR"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NOT_FOUND"));

        // Admin A intenta reemitir enlace para Colaborador B -> 404 EMPLOYEE_NOT_FOUND
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeBId)
                        .cookie(adminA.sessionCookie())
                        .header("X-CSRF-TOKEN", adminA.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NOT_FOUND"));
    }

    @Test
    @DisplayName("Validaciones de negocio: colaborador inactivo, cuenta ya existente y reemisión con contraseña ya configurada")
    void validacionesDeNegocio() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");

        // 1. Colaborador inactivo
        UUID inactiveEmpId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-INACT", "Inactivo Test", false);
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", inactiveEmpId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "inactivo@empresa.example",
                                  "role": "COLABORADOR"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_INACTIVE"));

        // 2. Colaborador activo -> crear cuenta
        UUID activeEmpId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-ACT", "Activo Test", true);
        String activeEmail = "activo." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        MvcResult createResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", activeEmpId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "COLABORADOR"
                                }
                                """.formatted(activeEmail)))
                .andExpect(status().isCreated())
                .andReturn();

        // 3. Intentar crear segunda cuenta para el mismo colaborador -> 409 ACCOUNT_ALREADY_EXISTS
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", activeEmpId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "otro.correo@empresa.example",
                                  "role": "SUPERVISOR"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_ALREADY_EXISTS"));

        // 4. Intentar usar el mismo correo para otro colaborador de la misma org -> 409 EMAIL_ALREADY_EXISTS
        UUID otherEmpId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-OTHER", "Otro Test", true);
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", otherEmpId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "COLABORADOR"
                                }
                                """.formatted(activeEmail)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));

        // 5. Pero el mismo correo en OTRA organización sí está permitido (multi-tenant)
        UserSession adminB = createAndLoginUser("ADMINISTRADOR");
        UUID empOrgB = createEmployee(adminB.orgId(), adminB.siteId(), adminB.positionId(), "EMP-B-EMAIL", "Emp Org B", true);
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", empOrgB)
                        .cookie(adminB.sessionCookie())
                        .header("X-CSRF-TOKEN", adminB.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "COLABORADOR"
                                }
                                """.formatted(activeEmail)))
                .andExpect(status().isCreated());

        // 6. Reemisión rechaza si la contraseña ya fue configurada
        String rawToken = extractRawToken(objectMapper.readTree(createResult.getResponse().getContentAsString()).get("setupLink").asString());
        CsrfPair anonCsrf = getAnonymousCsrf();
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordFinal2026!"
                                }
                                """.formatted(rawToken)))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", activeEmpId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PASSWORD_ALREADY_SET"));
    }

    @Test
    @DisplayName("Idempotencia y seguridad de enlaces: replay exacto responde 409 INITIAL_LINK_ALREADY_EMITTED, protege secretos en api_operations y rechaza reutilización")
    void idempotenciaYSeguridadDeEnlaces() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-IDEMP-1", "Idempotente Test", true);

        String idempotencyKey = UUID.randomUUID().toString();
        String targetEmail = "idemp." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        String payload = """
                {
                  "email": "%s",
                  "role": "COLABORADOR"
                }
                """.formatted(targetEmail);

        // 1. Primera ejecución exitosa
        MvcResult firstResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andReturn();

        String rawToken = extractRawToken(objectMapper.readTree(firstResult.getResponse().getContentAsString()).get("setupLink").asString());

        // 2. Replay exacto de la misma clave y payload: NO reexpone el token confidencial, responde 409 INITIAL_LINK_ALREADY_EMITTED
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("INITIAL_LINK_ALREADY_EMITTED"))
                .andExpect(jsonPath("$.setupLink").doesNotExist());

        // 3. Comprobar que en api_operations NO se guardó el enlace ni el secreto
        String opResponseBody = jdbc.queryForObject(
                "SELECT response_body FROM api_operations WHERE idempotency_key = ?",
                String.class,
                idempotencyKey
        );
        assertThat(opResponseBody).isNotNull();
        assertThat(opResponseBody).doesNotContain(rawToken);
        assertThat(opResponseBody).doesNotContain("setupLink");
        assertThat(opResponseBody).contains("secretRedacted");

        // 4. Reutilización de la misma clave con payload diferente -> 409 IDEMPOTENCY_KEY_REUSED
        String differentPayload = """
                {
                  "email": "otro@empresa.example",
                  "role": "SUPERVISOR"
                }
                """;
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    @DisplayName("Respuesta de creación perdida -> replay devuelve 409 INITIAL_LINK_ALREADY_EMITTED -> recuperación por reemisión consciente con clave nueva -> enlace anterior revocado (422) y nuevo utilizable (204)")
    void respuestaCreacionPerdida_replayDevuelve409_recuperacionPorReemisionConsciente() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-LOST-1", "Marcos Ruiz", true);

        String createKey = UUID.randomUUID().toString();
        String targetEmail = "marcos.ruiz." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        String createPayload = """
                {
                  "email": "%s",
                  "role": "COLABORADOR"
                }
                """.formatted(targetEmail);

        // 1. Petición inicial de creación: procesada por el servidor (201 Created)
        MvcResult initialResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", createKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andReturn();

        String rawToken1 = extractRawToken(objectMapper.readTree(initialResult.getResponse().getContentAsString()).get("setupLink").asString());

        // 2. Simulación de fallo de red: cliente reintenta con la MISMA clave createKey y mismo payload
        // El servidor detecta replay de secreto redactado (DEC-09) y responde 409 INITIAL_LINK_ALREADY_EMITTED
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", createKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("INITIAL_LINK_ALREADY_EMITTED"))
                .andExpect(jsonPath("$.setupLink").doesNotExist());

        // 3. Cliente consulta el estado real del servidor ante la respuesta perdida
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasAccount").value(true))
                .andExpect(jsonPath("$.hasPasswordSet").value(false))
                .andExpect(jsonPath("$.email").value(targetEmail));

        // 4. Administrador realiza solicitud CONSCIENTE de un nuevo enlace con clave DISTINTA
        String reissueKey = UUID.randomUUID().toString();
        assertThat(reissueKey).isNotEqualTo(createKey);

        MvcResult reissueResult = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", reissueKey))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.setupLink").isString())
                .andReturn();

        String rawToken2 = extractRawToken(objectMapper.readTree(reissueResult.getResponse().getContentAsString()).get("setupLink").asString());
        assertThat(rawToken2).isNotEqualTo(rawToken1);

        CsrfPair anonCsrf = getAnonymousCsrf();

        // 5. El enlace previo (token1) está INVALIDADO: inspect y complete fallan con 422 RESET_LINK_INVALID
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(rawToken1)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID"));

        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordNueva2026!"
                                }
                                """.formatted(rawToken1)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID"));

        // 6. El nuevo enlace (token2) es plenamente válido (inspect 200) y utilizable (complete 204)
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(rawToken2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordNueva2026!"
                                }
                                """.formatted(rawToken2)))
                .andExpect(status().isNoContent());

        // 7. Colaborador inicia sesión con su contraseña
        mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "organizationCode": "%s",
                                  "email": "%s",
                                  "password": "PasswordNueva2026!"
                                }
                                """.formatted(admin.orgCode(), targetEmail)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("COLABORADOR"));
    }

    @Test
    @DisplayName("Respuesta de reemisión perdida -> replay devuelve 409 INITIAL_LINK_ALREADY_EMITTED -> nueva solicitud consciente -> enlace anterior revocado (422) y nuevo utilizable (204)")
    void respuestaReemisionPerdida_replayDevuelve409_nuevaSolicitudConsciente() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID employeeId = createEmployee(admin.orgId(), admin.siteId(), admin.positionId(), "EMP-LOST-REISSUE", "Elena Vega", true);

        // Crear cuenta inicialmente
        String createKey = UUID.randomUUID().toString();
        String targetEmail = "elena.vega." + UUID.randomUUID().toString().substring(0, 6) + "@empresa.example";
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", createKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "COLABORADOR"
                                }
                                """.formatted(targetEmail)))
                .andExpect(status().isCreated());

        // 1. Primera reemisión con keyReissue1 (la respuesta se perderá en la red)
        String keyReissue1 = UUID.randomUUID().toString();
        MvcResult reissue1Result = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", keyReissue1))
                .andExpect(status().isOk())
                .andReturn();

        String rawToken2 = extractRawToken(objectMapper.readTree(reissue1Result.getResponse().getContentAsString()).get("setupLink").asString());

        // 2. Reintento de la reemisión con la MISMA clave keyReissue1 (replay)
        // El servidor devuelve 409 INITIAL_LINK_ALREADY_EMITTED
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", keyReissue1))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("INITIAL_LINK_ALREADY_EMITTED"))
                .andExpect(jsonPath("$.setupLink").doesNotExist());

        // 3. Cliente consulta estado real: sigue pendiente de activación
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasAccount").value(true))
                .andExpect(jsonPath("$.hasPasswordSet").value(false));

        // 4. Nueva solicitud CONSCIENTE con clave NUEVA keyReissue2 (keyReissue2 != keyReissue1)
        String keyReissue2 = UUID.randomUUID().toString();
        assertThat(keyReissue2).isNotEqualTo(keyReissue1);

        MvcResult reissue2Result = mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", keyReissue2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.setupLink").isString())
                .andReturn();

        String rawToken3 = extractRawToken(objectMapper.readTree(reissue2Result.getResponse().getContentAsString()).get("setupLink").asString());
        assertThat(rawToken3).isNotEqualTo(rawToken2);

        CsrfPair anonCsrf = getAnonymousCsrf();

        // 5. El enlace de la primera reemisión (token2) fue REVOCADO
        mockMvc.perform(post("/api/v1/auth/password-reset/inspect")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s"
                                }
                                """.formatted(rawToken2)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID"));

        // 6. El enlace de la nueva solicitud consciente (token3) completa la contraseña exitosamente
        mockMvc.perform(post("/api/v1/auth/password-reset/complete")
                        .cookie(anonCsrf.cookie())
                        .header("X-CSRF-TOKEN", anonCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "token": "%s",
                                  "newPassword": "PasswordElena2026!"
                                }
                                """.formatted(rawToken3)))
                .andExpect(status().isNoContent());

        // 7. Estado del servidor: cuenta ahora tiene contraseña configurada
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPasswordSet").value(true));

        // 8. Reemisión posterior rechazada con 409 PASSWORD_ALREADY_SET
        String keyReissue3 = UUID.randomUUID().toString();
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", employeeId)
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", keyReissue3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PASSWORD_ALREADY_SET"));
    }
}
