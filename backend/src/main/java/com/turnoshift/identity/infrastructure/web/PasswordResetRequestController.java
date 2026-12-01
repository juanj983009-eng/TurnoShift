package com.turnoshift.identity.infrastructure.web;

import com.turnoshift.identity.application.IssuePasswordResetToken;
import com.turnoshift.identity.domain.LoginInputValidator;
import com.turnoshift.identity.domain.PasswordResetTokenEmission;
import com.turnoshift.identity.domain.TokenDataAccessException;
import com.turnoshift.identity.infrastructure.security.PasswordResetRateLimiter;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Endpoint de recuperación. La respuesta es genérica; el enlace local solo existe en perfil local. */
@RestController
@Profile("local")
public class PasswordResetRequestController {
    private static final MediaType PROBLEM_JSON = MediaType.parseMediaType("application/problem+json;charset=UTF-8");
    private final IssuePasswordResetToken issueToken;
    private final PasswordResetRateLimiter rateLimiter;
    private final String setupBaseUrl;
    private final boolean localLinkEnabled;

    public PasswordResetRequestController(
            IssuePasswordResetToken issueToken,
            PasswordResetRateLimiter rateLimiter,
            @Value("${turnoshift.auth.initial-setup-base-url:https://app.turnoshift.example/setup}") String setupBaseUrl,
            @Value("${turnoshift.auth.local-reset-link-enabled:false}") boolean localLinkEnabled) {
        this.issueToken = issueToken;
        this.rateLimiter = rateLimiter;
        this.setupBaseUrl = setupBaseUrl;
        this.localLinkEnabled = localLinkEnabled;
    }

    @PostMapping("/api/v1/auth/password-reset/request")
    public ResponseEntity<?> request(@RequestBody(required = false) PasswordResetRequest body,
                                     HttpServletRequest request) {
        String ip = request.getRemoteAddr() == null ? "UNKNOWN" : request.getRemoteAddr();
        PasswordResetRateLimiter.RateLimitResult rate = rateLimiter.tryAcquireRequest(ip);
        if (rate instanceof PasswordResetRateLimiter.RateLimitResult.Rejected rejected) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(rejected.retryAfterSeconds()))
                    .header("Cache-Control", "no-store")
                    .body(problem(request, 429, "RATE_LIMITED", "Límite de solicitudes alcanzado"));
        }

        List<Object> errors = LoginInputValidator.validate(
                body == null ? null : body.organizationCode(),
                body == null ? null : body.email(), "x").stream()
                .filter(error -> !"password".equals(error.field()))
                .map(error -> (Object) new FieldErrorDto(error.field(), error.code(), error.message()))
                .toList();
        if (!errors.isEmpty()) {
            return ResponseEntity.badRequest().header("Cache-Control", "no-store")
                    .contentType(PROBLEM_JSON).body(problem(request, 400, "VALIDATION_FAILED", "Revisa los datos ingresados."));
        }

        String resetLink = null;
        if (localLinkEnabled) {
            try {
                Optional<PasswordResetTokenEmission> emission = issueToken.issue(body.organizationCode(), body.email());
                if (emission.isPresent()) {
                    resetLink = setupBaseUrl + "#token=" + emission.get().rawToken();
                }
            } catch (TokenDataAccessException e) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Cache-Control", "no-store")
                        .contentType(PROBLEM_JSON).body(problem(request, 503, "SERVICE_UNAVAILABLE", "El servicio no está disponible temporalmente."));
            }
        }

        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
                .body(new PasswordResetRequestResponse(
                        "Si la cuenta está habilitada, recibirás instrucciones para restablecer la contraseña.", resetLink));
    }

    private ProblemDetailDto problem(HttpServletRequest request, int status, String code, String detail) {
        return new ProblemDetailDto("/problems/" + code.toLowerCase().replace('_', '-'), code, status,
                detail, request.getRequestURI(), code, UUID.randomUUID().toString(), List.of());
    }
}
