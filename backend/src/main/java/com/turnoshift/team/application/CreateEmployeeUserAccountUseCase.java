package com.turnoshift.team.application;

import com.turnoshift.identity.application.IssueInitialSetupToken;
import com.turnoshift.identity.domain.CapacidadEmailExcedidaException;
import com.turnoshift.identity.domain.EmailNormalizer;
import com.turnoshift.identity.domain.InitialSetupTokenEmission;
import com.turnoshift.operator.infrastructure.InitialSetupProperties;
import com.turnoshift.team.domain.AccountAlreadyExistsException;
import com.turnoshift.team.domain.EmailAlreadyExistsException;
import com.turnoshift.team.domain.EmployeeInactiveException;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import com.turnoshift.team.domain.InvalidAccountEmailException;
import com.turnoshift.team.domain.InvalidAccountRoleException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Caso de uso transaccional para la creación de cuenta de acceso (app_users) vinculada a un colaborador
 * y generación de su primer enlace de activación (INITIAL_SETUP).
 *
 * <p>Este caso de uso es puramente transaccional de base de datos; no ejecuta efectos secundarios
 * externos (como SMTP) antes de confirmar la cuenta y el token en SQL Server.
 */
@Service
public class CreateEmployeeUserAccountUseCase {

    private static final Set<String> ALLOWED_ROLES = Set.of("COLABORADOR", "SUPERVISOR");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final EmployeeUserAccountRepository repository;
    private final IssueInitialSetupToken issueInitialSetupToken;
    private final InitialSetupProperties initialSetupProperties;
    private final Clock clock;

    public CreateEmployeeUserAccountUseCase(
            EmployeeUserAccountRepository repository,
            IssueInitialSetupToken issueInitialSetupToken,
            InitialSetupProperties initialSetupProperties,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.issueInitialSetupToken = Objects.requireNonNull(issueInitialSetupToken, "issueInitialSetupToken no puede ser nulo");
        this.initialSetupProperties = Objects.requireNonNull(initialSetupProperties, "initialSetupProperties no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public EmployeeUserAccountEmission execute(
            UUID organizationId,
            UUID employeeId,
            String rawEmail,
            String rawRole
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        // 1. Validar rol permitido (COLABORADOR o SUPERVISOR únicamente)
        if (rawRole == null || rawRole.isBlank()) {
            throw new InvalidAccountRoleException("El rol de la cuenta es obligatorio.");
        }
        String role = rawRole.trim().toUpperCase();
        if (!ALLOWED_ROLES.contains(role)) {
            throw new InvalidAccountRoleException("Solo se permite asignar los roles COLABORADOR o SUPERVISOR.");
        }

        // 2. Validar sintaxis y normalizar correo electrónico
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new InvalidAccountEmailException("El correo electrónico es obligatorio.");
        }
        String normalizedEmail;
        try {
            normalizedEmail = EmailNormalizer.normalizar(rawEmail);
            EmailNormalizer.validarCapacidadUtf16(normalizedEmail, "email");
        } catch (CapacidadEmailExcedidaException e) {
            throw new InvalidAccountEmailException("El correo electrónico supera la capacidad permitida.");
        } catch (Exception e) {
            throw new InvalidAccountEmailException("El formato del correo electrónico es inválido.");
        }
        if (normalizedEmail.isEmpty() || !EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new InvalidAccountEmailException("El formato del correo electrónico es inválido.");
        }

        // 3. Validar existencia y pertenencia del colaborador en la organización
        EmployeeUserAccountRepository.EmployeeTarget employee = repository.findEmployeeTarget(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        if (!employee.isActive()) {
            throw new EmployeeInactiveException("No es posible crear una cuenta de acceso para un colaborador inactivo.");
        }

        // 4. Validar que el colaborador no tenga ya una cuenta vinculada
        if (repository.findByEmployeeId(organizationId, employeeId).isPresent()) {
            throw new AccountAlreadyExistsException("El colaborador ya cuenta con un usuario de acceso vinculado en la organización.");
        }

        // 5. Validar unicidad del correo dentro de la organización
        if (repository.existsByNormalizedEmail(organizationId, normalizedEmail)) {
            throw new EmailAlreadyExistsException("El correo electrónico especificado ya se encuentra registrado en la organización.");
        }

        Instant now = clock.instant();

        // 6. Crear cuenta en app_users con password_hash = NULL
        EmployeeUserAccount account = repository.createAccount(
                organizationId,
                employeeId,
                rawEmail.trim(),
                normalizedEmail,
                employee.displayName(),
                role,
                now
        );

        // 7. Emitir token INITIAL_SETUP
        InitialSetupTokenEmission emission = issueInitialSetupToken.issue(organizationId, account.userId())
                .orElseThrow(() -> new IllegalStateException("Fallo al emitir el token de activación inicial."));

        String setupLink = initialSetupProperties.getInitialSetupBaseUrl() + "#token=" + emission.rawToken();

        return new EmployeeUserAccountEmission(
                account.userId(),
                employeeId,
                account.email(),
                employee.displayName(),
                account.roleCode(),
                setupLink,
                emission.expiresAt()
        );
    }
}
