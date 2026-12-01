package com.turnoshift.team.infrastructure.web;

import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Comando idempotente empresarial para creación y reemisión de cuentas de acceso de colaboradores.
 *
 * <p>El secreto o enlace en texto plano NUNCA se persiste en api_operations.
 * En reintentos idempotentes exitosos (replay), retorna AlreadyEmitted() para responder 409
 * INITIAL_LINK_ALREADY_EMITTED conforme a DEC-09.
 */
public class EmployeeUserAccountIdempotentCommand implements BusinessIdempotentCommand<EmployeeUserAccountExecutionResult> {

    private final UUID organizationId;
    private final UUID actorUserId;
    private final UUID idempotencyKey;
    private final String method;
    private final String path;
    private final String canonicalPayload;
    private final boolean isCreate;
    private final ObjectMapper objectMapper;

    public EmployeeUserAccountIdempotentCommand(
            UUID organizationId,
            UUID actorUserId,
            UUID idempotencyKey,
            String method,
            String path,
            String canonicalPayload,
            boolean isCreate,
            ObjectMapper objectMapper
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.actorUserId = Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey no puede ser nulo");
        this.method = Objects.requireNonNull(method, "method no puede ser nulo");
        this.path = Objects.requireNonNull(path, "path no puede ser nulo");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload no puede ser nulo");
        this.isCreate = isCreate;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @Override
    public UUID organizationId() {
        return organizationId;
    }

    @Override
    public UUID actorUserId() {
        return actorUserId;
    }

    @Override
    public UUID idempotencyKey() {
        return idempotencyKey;
    }

    @Override
    public String method() {
        return method;
    }

    @Override
    public String path() {
        return path;
    }

    @Override
    public String schemaVersion() {
        return "1.0";
    }

    @Override
    public String canonicalPayload() {
        return canonicalPayload;
    }

    @Override
    public int httpStatus(EmployeeUserAccountExecutionResult response) {
        if (response instanceof EmployeeUserAccountExecutionResult.Success) {
            return isCreate ? 201 : 200;
        } else if (response instanceof EmployeeUserAccountExecutionResult.EmployeeNotFound
                || response instanceof EmployeeUserAccountExecutionResult.AccountNotFound) {
            return 404;
        } else if (response instanceof EmployeeUserAccountExecutionResult.InvalidRole
                || response instanceof EmployeeUserAccountExecutionResult.InvalidEmail) {
            return 400;
        } else if (response instanceof EmployeeUserAccountExecutionResult.AccountAlreadyExists
                || response instanceof EmployeeUserAccountExecutionResult.EmailAlreadyExists
                || response instanceof EmployeeUserAccountExecutionResult.EmployeeInactive
                || response instanceof EmployeeUserAccountExecutionResult.PasswordAlreadySet
                || response instanceof EmployeeUserAccountExecutionResult.UserInactive
                || response instanceof EmployeeUserAccountExecutionResult.AlreadyEmitted) {
            return 409;
        }
        return 500;
    }

    @Override
    public String outcome(EmployeeUserAccountExecutionResult response) {
        return (response instanceof EmployeeUserAccountExecutionResult.Success) ? "SUCCEEDED" : "REJECTED";
    }

    @Override
    public String responseContentType(EmployeeUserAccountExecutionResult response) {
        return (response instanceof EmployeeUserAccountExecutionResult.Success) ? "application/json" : "application/problem+json";
    }

    private record SanitizedSuccessMetadata(
            UUID userId,
            UUID employeeId,
            String email,
            String role,
            Instant expiresAt,
            boolean emailSent,
            String emailDeliveryStatus,
            String emailDeliveryMessage,
            boolean isCreate,
            boolean secretRedacted
    ) {}

    private record PersistedProblemDetail(
            String type,
            String title,
            int status,
            String detail,
            String code,
            List<String> errors
    ) {}

    @Override
    public String sanitizeResponseBody(EmployeeUserAccountExecutionResult response) {
        if (response instanceof EmployeeUserAccountExecutionResult.Success(var res, var displayName, var createFlag)) {
            SanitizedSuccessMetadata metadata = new SanitizedSuccessMetadata(
                    res.userId(),
                    res.employeeId(),
                    res.email(),
                    res.role(),
                    res.expiresAt(),
                    res.emailSent(),
                    res.emailDeliveryStatus(),
                    res.emailDeliveryMessage(),
                    createFlag,
                    true
            );
            try {
                return objectMapper.writeValueAsString(metadata);
            } catch (Exception e) {
                throw new RuntimeException("Error sanitizando respuesta de cuenta de usuario", e);
            }
        }

        PersistedProblemDetail problem;
        if (response instanceof EmployeeUserAccountExecutionResult.EmployeeNotFound) {
            problem = new PersistedProblemDetail(
                    "/problems/employee-not-found",
                    "Colaborador no encontrado",
                    404,
                    "El colaborador especificado no existe o no pertenece a la organización.",
                    "EMPLOYEE_NOT_FOUND",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.AccountNotFound) {
            problem = new PersistedProblemDetail(
                    "/problems/account-not-found",
                    "Cuenta no encontrada",
                    404,
                    "El colaborador no tiene una cuenta de acceso creada en la organización.",
                    "ACCOUNT_NOT_FOUND",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.AccountAlreadyExists) {
            problem = new PersistedProblemDetail(
                    "/problems/account-already-exists",
                    "Cuenta ya existe",
                    409,
                    "El colaborador ya cuenta con un usuario de acceso vinculado en la organización.",
                    "ACCOUNT_ALREADY_EXISTS",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.EmailAlreadyExists) {
            problem = new PersistedProblemDetail(
                    "/problems/email-already-exists",
                    "Correo electrónico ya registrado",
                    409,
                    "El correo electrónico especificado ya se encuentra registrado en la organización.",
                    "EMAIL_ALREADY_EXISTS",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.EmployeeInactive) {
            problem = new PersistedProblemDetail(
                    "/problems/employee-inactive",
                    "Colaborador inactivo",
                    409,
                    "No es posible realizar esta acción para un colaborador inactivo.",
                    "EMPLOYEE_INACTIVE",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.PasswordAlreadySet) {
            problem = new PersistedProblemDetail(
                    "/problems/password-already-set",
                    "Contraseña ya configurada",
                    409,
                    "La cuenta del colaborador ya fue activada y tiene contraseña configurada.",
                    "PASSWORD_ALREADY_SET",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.UserInactive) {
            problem = new PersistedProblemDetail(
                    "/problems/user-inactive",
                    "Cuenta inactiva",
                    409,
                    "La cuenta de acceso del colaborador se encuentra inactiva.",
                    "USER_INACTIVE",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.InvalidRole(var detail)) {
            problem = new PersistedProblemDetail(
                    "/problems/validation-failed",
                    "Error de validación",
                    400,
                    detail != null ? detail : "El rol de la cuenta es inválido.",
                    "VALIDATION_FAILED",
                    List.of()
            );
        } else if (response instanceof EmployeeUserAccountExecutionResult.InvalidEmail(var detail)) {
            problem = new PersistedProblemDetail(
                    "/problems/validation-failed",
                    "Error de validación",
                    400,
                    detail != null ? detail : "El formato del correo electrónico es inválido.",
                    "VALIDATION_FAILED",
                    List.of()
            );
        } else {
            throw new IllegalStateException("Resultado de ejecución no reconocido: " + response);
        }

        try {
            return objectMapper.writeValueAsString(problem);
        } catch (Exception e) {
            throw new RuntimeException("Error sanitizando rechazo persistido de cuenta", e);
        }
    }

    @Override
    public EmployeeUserAccountExecutionResult deserializeResponseBody(String responseBody) {
        try {
            JsonNode rootNode = objectMapper.readTree(responseBody);
            if (rootNode != null && rootNode.isObject()) {
                if (rootNode.has("secretRedacted") && rootNode.get("secretRedacted").asBoolean()) {
                    return new EmployeeUserAccountExecutionResult.AlreadyEmitted();
                }

                JsonNode codeNode = rootNode.get("code");
                if (codeNode != null && codeNode.isTextual()) {
                    String code = codeNode.asText();
                    String detail = rootNode.has("detail") ? rootNode.get("detail").asText() : "";
                    switch (code) {
                        case "EMPLOYEE_NOT_FOUND" -> {
                            return new EmployeeUserAccountExecutionResult.EmployeeNotFound();
                        }
                        case "ACCOUNT_NOT_FOUND" -> {
                            return new EmployeeUserAccountExecutionResult.AccountNotFound();
                        }
                        case "ACCOUNT_ALREADY_EXISTS" -> {
                            return new EmployeeUserAccountExecutionResult.AccountAlreadyExists();
                        }
                        case "EMAIL_ALREADY_EXISTS" -> {
                            return new EmployeeUserAccountExecutionResult.EmailAlreadyExists();
                        }
                        case "EMPLOYEE_INACTIVE" -> {
                            return new EmployeeUserAccountExecutionResult.EmployeeInactive();
                        }
                        case "PASSWORD_ALREADY_SET" -> {
                            return new EmployeeUserAccountExecutionResult.PasswordAlreadySet();
                        }
                        case "USER_INACTIVE" -> {
                            return new EmployeeUserAccountExecutionResult.UserInactive();
                        }
                        case "VALIDATION_FAILED" -> {
                            return new EmployeeUserAccountExecutionResult.InvalidRole(detail);
                        }
                    }
                }
            }
            throw new IllegalArgumentException("Estructura JSON no reconocida para respuesta de cuenta de usuario");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Error deserializando respuesta persistida de cuenta", e);
        }
    }
}
