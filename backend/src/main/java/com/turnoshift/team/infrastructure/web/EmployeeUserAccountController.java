package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.application.CreateEmployeeUserAccountUseCase;
import com.turnoshift.team.application.EmployeeUserAccountEmission;
import com.turnoshift.team.application.EmployeeUserAccountSummary;
import com.turnoshift.team.application.GetEmployeeUserAccountUseCase;
import com.turnoshift.team.application.ReissueEmployeeUserAccountLinkUseCase;
import com.turnoshift.team.domain.AccountAlreadyExistsException;
import com.turnoshift.team.domain.AccountNotFoundException;
import com.turnoshift.team.domain.EmailAlreadyExistsException;
import com.turnoshift.team.domain.EmployeeInactiveException;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.InvalidAccountEmailException;
import com.turnoshift.team.domain.InvalidAccountRoleException;
import com.turnoshift.team.domain.PasswordAlreadySetException;
import com.turnoshift.team.domain.UserInactiveException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
public class EmployeeUserAccountController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private static final java.util.regex.Pattern EMAIL_PATTERN =
            java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final CreateEmployeeUserAccountUseCase createEmployeeUserAccountUseCase;
    private final ReissueEmployeeUserAccountLinkUseCase reissueEmployeeUserAccountLinkUseCase;
    private final GetEmployeeUserAccountUseCase getEmployeeUserAccountUseCase;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final com.turnoshift.team.application.InvitationEmailSender invitationEmailSender;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public EmployeeUserAccountController(
            CreateEmployeeUserAccountUseCase createEmployeeUserAccountUseCase,
            ReissueEmployeeUserAccountLinkUseCase reissueEmployeeUserAccountLinkUseCase,
            GetEmployeeUserAccountUseCase getEmployeeUserAccountUseCase,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper,
            com.turnoshift.team.application.InvitationEmailSender invitationEmailSender
    ) {
        this.createEmployeeUserAccountUseCase = Objects.requireNonNull(createEmployeeUserAccountUseCase, "createEmployeeUserAccountUseCase no puede ser nulo");
        this.reissueEmployeeUserAccountLinkUseCase = Objects.requireNonNull(reissueEmployeeUserAccountLinkUseCase, "reissueEmployeeUserAccountLinkUseCase no puede ser nulo");
        this.getEmployeeUserAccountUseCase = Objects.requireNonNull(getEmployeeUserAccountUseCase, "getEmployeeUserAccountUseCase no puede ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.invitationEmailSender = Objects.requireNonNull(invitationEmailSender, "invitationEmailSender no puede ser nulo");
    }

    // =========================================================================
    // 1. GET /api/v1/employees/{employeeId}/user-account
    // =========================================================================

    @GetMapping("/api/v1/employees/{employeeId}/user-account")
    public ResponseEntity<?> getUserAccount(
            @PathVariable("employeeId") String employeeIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador del colaborador debe ser un UUID válido.");
        }

        try {
            EmployeeUserAccountSummary summary = getEmployeeUserAccountUseCase.execute(identity.organizationId(), employeeId);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(EmployeeUserAccountSummaryResponse.from(summary));
        } catch (EmployeeNotFoundException e) {
            return notFoundResponse(httpRequest, "/problems/employee-not-found", "Colaborador no encontrado",
                    "EMPLOYEE_NOT_FOUND", e.getMessage());
        } catch (AccountNotFoundException e) {
            return notFoundResponse(httpRequest, "/problems/account-not-found", "Cuenta no encontrada",
                    "ACCOUNT_NOT_FOUND", e.getMessage());
        }
    }

    // =========================================================================
    // 2. POST /api/v1/employees/{employeeId}/user-account
    // =========================================================================

    @PostMapping("/api/v1/employees/{employeeId}/user-account")
    public ResponseEntity<?> createUserAccount(
            @PathVariable("employeeId") String employeeIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador del colaborador debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        CreateEmployeeUserAccountRequest req;
        try {
            req = objectMapper.readValue(rawBody, CreateEmployeeUserAccountRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        String rawEmail = req.email() != null ? req.email().trim() : "";
        String rawRole = req.role() != null ? req.role().trim() : "";
        boolean sendEmail = req.sendEmail() == null || req.sendEmail();

        if (rawEmail.isBlank() || !EMAIL_PATTERN.matcher(rawEmail).matches() || rawEmail.length() > 255) {
            return validationFailedResponse(httpRequest, "El correo electrónico es obligatorio y debe tener un formato válido.");
        }

        if (!"COLABORADOR".equals(rawRole) && !"SUPERVISOR".equals(rawRole)) {
            return validationFailedResponse(httpRequest, "El rol es obligatorio y debe ser COLABORADOR o SUPERVISOR.");
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, rawEmail);
        BusinessFingerprintCalculator.appendField(sb, rawRole);
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(sendEmail));
        String canonicalPayload = sb.toString();

        EmployeeUserAccountIdempotentCommand command = new EmployeeUserAccountIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/employees/" + employeeId + "/user-account",
                canonicalPayload,
                true,
                objectMapper
        );

        Supplier<EmployeeUserAccountExecutionResult> effect = () -> {
            try {
                EmployeeUserAccountEmission emission = createEmployeeUserAccountUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        rawEmail,
                        rawRole
                );
                return new EmployeeUserAccountExecutionResult.Success(
                        EmployeeUserAccountResponse.from(emission),
                        emission.displayName(),
                        true
                );
            } catch (EmployeeNotFoundException e) {
                return new EmployeeUserAccountExecutionResult.EmployeeNotFound();
            } catch (EmployeeInactiveException e) {
                return new EmployeeUserAccountExecutionResult.EmployeeInactive();
            } catch (AccountAlreadyExistsException e) {
                return new EmployeeUserAccountExecutionResult.AccountAlreadyExists();
            } catch (EmailAlreadyExistsException e) {
                return new EmployeeUserAccountExecutionResult.EmailAlreadyExists();
            } catch (InvalidAccountRoleException e) {
                return new EmployeeUserAccountExecutionResult.InvalidRole(e.getMessage());
            } catch (InvalidAccountEmailException e) {
                return new EmployeeUserAccountExecutionResult.InvalidEmail(e.getMessage());
            }
        };

        BusinessIdempotencyResult<EmployeeUserAccountExecutionResult> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, httpRequest, sendEmail);
    }

    // =========================================================================
    // 3. POST /api/v1/employees/{employeeId}/user-account/reissue-setup-link
    // =========================================================================

    @PostMapping("/api/v1/employees/{employeeId}/user-account/reissue-setup-link")
    public ResponseEntity<?> reissueSetupLink(
            @PathVariable("employeeId") String employeeIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @org.springframework.web.bind.annotation.RequestParam(name = "sendEmail", required = false) Boolean sendEmailParam,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador del colaborador debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        boolean resolvedSendEmail = true;
        if (sendEmailParam != null) {
            resolvedSendEmail = sendEmailParam;
        } else if (rawBody != null && !rawBody.isBlank()) {
            try {
                ReissueEmployeeUserAccountLinkRequest req = objectMapper.readValue(rawBody, ReissueEmployeeUserAccountLinkRequest.class);
                if (req.sendEmail() != null) {
                    resolvedSendEmail = req.sendEmail();
                }
            } catch (Exception ignored) {
                // Si el cuerpo no contiene un formato compatible, se mantiene default true
            }
        }
        final boolean sendEmail = resolvedSendEmail;

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(sendEmail));
        String canonicalPayload = sb.toString();

        EmployeeUserAccountIdempotentCommand command = new EmployeeUserAccountIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/employees/" + employeeId + "/user-account/reissue-setup-link",
                canonicalPayload,
                false,
                objectMapper
        );

        Supplier<EmployeeUserAccountExecutionResult> effect = () -> {
            try {
                EmployeeUserAccountEmission emission = reissueEmployeeUserAccountLinkUseCase.execute(
                        identity.organizationId(),
                        employeeId
                );
                return new EmployeeUserAccountExecutionResult.Success(
                        EmployeeUserAccountResponse.from(emission),
                        emission.displayName(),
                        false
                );
            } catch (EmployeeNotFoundException e) {
                return new EmployeeUserAccountExecutionResult.EmployeeNotFound();
            } catch (EmployeeInactiveException e) {
                return new EmployeeUserAccountExecutionResult.EmployeeInactive();
            } catch (AccountNotFoundException e) {
                return new EmployeeUserAccountExecutionResult.AccountNotFound();
            } catch (PasswordAlreadySetException e) {
                return new EmployeeUserAccountExecutionResult.PasswordAlreadySet();
            } catch (UserInactiveException e) {
                return new EmployeeUserAccountExecutionResult.UserInactive();
            }
        };

        BusinessIdempotencyResult<EmployeeUserAccountExecutionResult> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, httpRequest, sendEmail);
    }

    // =========================================================================
    // Helpers de renderizado Problem Details y respuestas
    // =========================================================================

    private ResponseEntity<?> renderIdempotencyResult(
            BusinessIdempotencyResult<EmployeeUserAccountExecutionResult> result,
            HttpServletRequest request,
            boolean sendEmail
    ) {
        if (result instanceof BusinessIdempotencyResult.KeyReused<EmployeeUserAccountExecutionResult>) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/idempotency-key-reused",
                    "Clave de idempotencia reutilizada", "IDEMPOTENCY_KEY_REUSED",
                    "La cabecera Idempotency-Key ya fue utilizada para otra operación con diferente payload.",
                    request, false);
        } else if (result instanceof BusinessIdempotencyResult.Expired<EmployeeUserAccountExecutionResult>) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/idempotency-key-expired",
                    "Clave de idempotencia expirada", "IDEMPOTENCY_KEY_EXPIRED",
                    "La clave de idempotencia ha expirado (> 24h). Genere una nueva clave para continuar.",
                    request, false);
        } else if (result instanceof BusinessIdempotencyResult.Proceed(var execResult)) {
            if (execResult instanceof EmployeeUserAccountExecutionResult.Success(var resp, var displayName, var isCreate)) {
                // La transacción ha sido confirmada en BD exitosamente.
                // El envío por correo se despacha fuera de la transacción (post-commit).
                com.turnoshift.team.application.InvitationEmailDeliveryResult deliveryResult;
                if (sendEmail) {
                    deliveryResult = invitationEmailSender.sendInvitation(
                            resp.email(),
                            displayName,
                            resp.role(),
                            resp.setupLink(),
                            resp.expiresAt()
                    );
                } else {
                    deliveryResult = com.turnoshift.team.application.InvitationEmailDeliveryResult.notRequested();
                }

                HttpStatus status = isCreate ? HttpStatus.CREATED : HttpStatus.OK;
                return ResponseEntity.status(status)
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(resp.withDeliveryResult(deliveryResult));
            }
            return renderExecutionResult(execResult, request, false);
        } else if (result instanceof BusinessIdempotencyResult.Replay(var execResult)) {
            return renderExecutionResult(execResult, request, true);
        }
        return buildProblem(HttpStatus.INTERNAL_SERVER_ERROR, "/problems/internal-error",
                "Error interno", "INTERNAL_ERROR", "Estado de idempotencia inesperado.", request, false);
    }

    private ResponseEntity<?> renderExecutionResult(
            EmployeeUserAccountExecutionResult result,
            HttpServletRequest request,
            boolean isReplay
    ) {
        if (result instanceof EmployeeUserAccountExecutionResult.Success(var resp, var displayName, var isCreate)) {
            HttpStatus status = isCreate ? HttpStatus.CREATED : HttpStatus.OK;
            var builder = ResponseEntity.status(status)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON);
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.body(resp);
        } else if (result instanceof EmployeeUserAccountExecutionResult.AlreadyEmitted) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/initial-link-already-emitted",
                    "Enlace inicial ya emitido", "INITIAL_LINK_ALREADY_EMITTED",
                    "El enlace inicial de acceso ya fue emitido para esta operación. Por motivos de seguridad, el secreto no se almacena ni se reproduce. Para generar un nuevo enlace, realiza una solicitud de reemisión con una nueva Idempotency-Key.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.EmployeeNotFound) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                    "Colaborador no encontrado", "EMPLOYEE_NOT_FOUND",
                    "El colaborador especificado no existe o no pertenece a la organización.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.AccountNotFound) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/account-not-found",
                    "Cuenta no encontrada", "ACCOUNT_NOT_FOUND",
                    "El colaborador no tiene una cuenta de acceso creada en la organización.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.AccountAlreadyExists) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/account-already-exists",
                    "Cuenta ya existe", "ACCOUNT_ALREADY_EXISTS",
                    "El colaborador ya cuenta con un usuario de acceso vinculado en la organización.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.EmailAlreadyExists) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/email-already-exists",
                    "Correo electrónico ya registrado", "EMAIL_ALREADY_EXISTS",
                    "El correo electrónico especificado ya se encuentra registrado en la organización.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.EmployeeInactive) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/employee-inactive",
                    "Colaborador inactivo", "EMPLOYEE_INACTIVE",
                    "No es posible realizar esta acción para un colaborador inactivo.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.PasswordAlreadySet) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/password-already-set",
                    "Contraseña ya configurada", "PASSWORD_ALREADY_SET",
                    "La cuenta del colaborador ya fue activada y tiene contraseña configurada.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.UserInactive) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/user-inactive",
                    "Cuenta inactiva", "USER_INACTIVE",
                    "La cuenta de acceso del colaborador se encuentra inactiva.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.InvalidRole(var detail)) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/validation-failed",
                    "Error de validación", "VALIDATION_FAILED",
                    detail != null ? detail : "El rol de la cuenta es inválido.",
                    request, isReplay);
        } else if (result instanceof EmployeeUserAccountExecutionResult.InvalidEmail(var detail)) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/validation-failed",
                    "Error de validación", "VALIDATION_FAILED",
                    detail != null ? detail : "El formato del correo electrónico es inválido.",
                    request, isReplay);
        }
        return buildProblem(HttpStatus.INTERNAL_SERVER_ERROR, "/problems/internal-error",
                "Error interno", "INTERNAL_ERROR", "Resultado de ejecución no reconocido.", request, isReplay);
    }

    private ResponseEntity<?> buildProblem(
            HttpStatus status,
            String type,
            String title,
            String code,
            String detail,
            HttpServletRequest request,
            boolean isReplay
    ) {
        var builder = ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE);
        if (isReplay) {
            builder.header("Idempotency-Replayed", "true");
        }
        return builder.body(new ProblemDetailDto(
                type,
                title,
                status.value(),
                detail,
                request.getRequestURI(),
                code,
                UUID.randomUUID().toString(),
                List.of()
        ));
    }

    private ResponseEntity<?> validationFailedResponse(HttpServletRequest request, String detail) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/validation-failed",
                "Error de validación", "VALIDATION_FAILED", detail, request, false);
    }

    private ResponseEntity<?> notFoundResponse(HttpServletRequest request, String type, String title, String code, String detail) {
        return buildProblem(HttpStatus.NOT_FOUND, type, title, code, detail, request, false);
    }

    private ResponseEntity<?> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                "Sesión requerida", "SESSION_REQUIRED",
                "Se requiere una sesión activa para acceder a este recurso.", request, false);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private UUID parseUuid(String param) {
        if (param == null || param.isBlank()) return null;
        try {
            return UUID.fromString(param.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private UUID parseIdempotencyKey(String header) {
        if (header == null || header.isBlank()) return null;
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
