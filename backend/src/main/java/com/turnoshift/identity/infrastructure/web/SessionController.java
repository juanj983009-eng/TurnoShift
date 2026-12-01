package com.turnoshift.identity.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Controlador de sesión empresarial (GET /api/v1/auth/session y POST /api/v1/auth/logout).
 *
 * <p>Responsabilidades:
 * <ul>
 *   <li>Consultar el estado de la sesión activa derivando la identidad exclusivamente del SecurityContext (GET).</li>
 *   <li>Garantizar que la consulta de sesión no crea, rota ni renueva sesiones (sin getSession(true)).</li>
 *   <li>Invalidar la sesión del servidor y limpiar el SecurityContext al cerrar sesión (POST).</li>
 *   <li>Revocar la cookie TSESSIONID con Max-Age=0, Path=/api, HttpOnly, SameSite=Lax y Secure dinámico.</li>
 *   <li>Validar que el cuerpo de logout esté vacío (o {}), rechazando campos adicionales con 400 VALIDATION_FAILED.</li>
 *   <li>Respuestas uniformes con Cache-Control: no-store y RFC 9457 Problem Details para errores.</li>
 * </ul>
 */
@RestController
public class SessionController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final ObjectMapper objectMapper;
    private final boolean cookieSecure;
    private final JdbcTemplate jdbcTemplate;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public SessionController(
            ObjectMapper objectMapper,
            @Value("${server.servlet.session.cookie.secure:true}") boolean cookieSecure) {
        this(objectMapper, cookieSecure, null);
    }

    @Autowired
    public SessionController(
            ObjectMapper objectMapper,
            @Value("${server.servlet.session.cookie.secure:true}") boolean cookieSecure,
            JdbcTemplate jdbcTemplate) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.cookieSecure = cookieSecure;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Devuelve el usuario y la organización asociados a la sesión activa.
     * Si no existe sesión activa o no está autenticada, responde 401 SESSION_REQUIRED.
     * Este endpoint no crea ni renueva una sesión en el servidor.
     */
    @GetMapping("/api/v1/auth/session")
    public ResponseEntity<?> getSession(HttpServletRequest httpRequest) {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();

        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AuthenticatedIdentity identity)) {
            return sessionRequiredResponse(httpRequest);
        }

        SessionResponse responseBody = buildSessionResponse(identity);

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(responseBody);
    }

    private SessionResponse buildSessionResponse(AuthenticatedIdentity identity) {
        if (jdbcTemplate == null) {
            return SessionResponse.from(identity);
        }
        String orgCode = jdbcTemplate.query(
                "SELECT code FROM organizations WHERE id = ?",
                rs -> rs.next() ? rs.getString("code") : null,
                identity.organizationId()
        );
        String primarySiteName = null;
        List<String> authorizedSites = List.of();
        if (identity.employeeId() != null) {
            primarySiteName = jdbcTemplate.query(
                    "SELECT s.name FROM employees e JOIN sites s ON s.id = e.site_id WHERE e.organization_id = ? AND e.id = ?",
                    rs -> rs.next() ? rs.getString("name") : null,
                    identity.organizationId(), identity.employeeId()
            );
            authorizedSites = jdbcTemplate.query(
                    "SELECT s.name FROM employee_site_authorizations esa JOIN sites s ON s.id = esa.site_id WHERE s.organization_id = ? AND esa.employee_id = ? AND s.is_active = 1 ORDER BY s.is_primary DESC, s.name ASC",
                    (rs, rowNum) -> rs.getString("name"),
                    identity.organizationId(), identity.employeeId()
            );
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            primarySiteName = jdbcTemplate.query(
                    "SELECT TOP 1 s.name FROM supervisor_site_scopes sss JOIN sites s ON s.id = sss.site_id WHERE sss.organization_id = ? AND sss.user_id = ? AND s.is_active = 1 AND s.is_primary = 1",
                    rs -> rs.next() ? rs.getString("name") : null,
                    identity.organizationId(), identity.userId()
            );
            authorizedSites = jdbcTemplate.query(
                    "SELECT s.name FROM supervisor_site_scopes sss JOIN sites s ON s.id = sss.site_id WHERE sss.organization_id = ? AND sss.user_id = ? AND s.is_active = 1 ORDER BY s.is_primary DESC, s.name ASC",
                    (rs, rowNum) -> rs.getString("name"),
                    identity.organizationId(), identity.userId()
            );
        } else if ("ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            primarySiteName = jdbcTemplate.query(
                    "SELECT TOP 1 name FROM sites WHERE organization_id = ? AND is_active = 1 AND is_primary = 1",
                    rs -> rs.next() ? rs.getString("name") : null,
                    identity.organizationId()
            );
            authorizedSites = jdbcTemplate.query(
                    "SELECT name FROM sites WHERE organization_id = ? AND is_active = 1 ORDER BY is_primary DESC, name ASC",
                    (rs, rowNum) -> rs.getString("name"),
                    identity.organizationId()
            );
        }
        return SessionResponse.from(identity, orgCode, primarySiteName, authorizedSites);
    }

    /**
     * Invalida la sesión activa en el servidor, limpia el SecurityContext y revoca la cookie TSESSIONID.
     * Requiere sesión activa y CSRF válido. Responde 204 No Content sin cuerpo.
     * Si el cuerpo contiene propiedades o estructura inválida, responde 400 VALIDATION_FAILED.
     */
    @PostMapping("/api/v1/auth/logout")
    public ResponseEntity<?> logout(
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        // 1. Verificar autenticación
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AuthenticatedIdentity)) {
            return sessionRequiredResponse(httpRequest);
        }

        // 2. Validar cuerpo de la petición (cuerpo ausente, en blanco o "{}" permitido; campos adicionales prohibidos)
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(rawBody);
                if (!node.isObject() || !node.isEmpty()) {
                    return validationFailedResponse(httpRequest, "El cuerpo de la petición debe estar vacío.");
                }
            } catch (JacksonException e) {
                return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
            }
        }

        // 3. Invalidar la sesión del servidor (si existe)
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }

        // 4. Limpiar el SecurityContext
        securityContextHolderStrategy.clearContext();

        // 5. Revocar la cookie de sesión TSESSIONID
        ResponseCookie clearCookie = ResponseCookie.from("TSESSIONID", "")
                .path("/api")
                .maxAge(0)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .build();

        return ResponseEntity.noContent()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .build();
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(new ProblemDetailDto(
                        "/problems/session-required",
                        "Sesión requerida",
                        HttpStatus.UNAUTHORIZED.value(),
                        "No existe sesión activa. Inicia sesión para continuar.",
                        httpRequest.getRequestURI(),
                        "SESSION_REQUIRED",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest httpRequest, String detail) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(new ProblemDetailDto(
                        "/problems/validation-failed",
                        "Error de validación",
                        HttpStatus.BAD_REQUEST.value(),
                        detail,
                        httpRequest.getRequestURI(),
                        "VALIDATION_FAILED",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }
}
