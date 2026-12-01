package com.turnoshift.team.application;

import com.turnoshift.identity.application.IssueInitialSetupToken;
import com.turnoshift.identity.domain.InitialSetupTokenEmission;
import com.turnoshift.operator.infrastructure.InitialSetupProperties;
import com.turnoshift.team.domain.AccountAlreadyExistsException;
import com.turnoshift.team.domain.EmployeeInactiveException;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import com.turnoshift.team.domain.InvalidAccountRoleException;
import com.turnoshift.team.domain.PasswordAlreadySetException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Unit: UseCases de Cuenta de Acceso — Transaccionalidad de Creación y Reemisión")
class EmployeeUserAccountInvitationUseCasesTest {

    private EmployeeUserAccountRepository repository;
    private IssueInitialSetupToken issueInitialSetupToken;
    private InitialSetupProperties initialSetupProperties;
    private Clock clock;

    private CreateEmployeeUserAccountUseCase createUseCase;
    private ReissueEmployeeUserAccountLinkUseCase reissueUseCase;

    private static final UUID ORG_ID = UUID.randomUUID();
    private static final UUID EMPLOYEE_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TOKEN_ID = UUID.randomUUID();
    private static final String EMAIL = "colaborador@empresa.com";
    private static final String DISPLAY_NAME = "Carlos Mendoza";
    private static final String ROLE = "COLABORADOR";
    private static final String RAW_TOKEN = "tok_test_abc123";
    private static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");
    private static final Instant EXPIRES_AT = NOW.plusSeconds(1800);

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(EmployeeUserAccountRepository.class);
        issueInitialSetupToken = Mockito.mock(IssueInitialSetupToken.class);
        initialSetupProperties = Mockito.mock(InitialSetupProperties.class);
        clock = Clock.fixed(NOW, ZoneOffset.UTC);

        when(initialSetupProperties.getInitialSetupBaseUrl()).thenReturn("https://app.turnoshift.example/setup");

        createUseCase = new CreateEmployeeUserAccountUseCase(
                repository,
                issueInitialSetupToken,
                initialSetupProperties,
                clock
        );

        reissueUseCase = new ReissueEmployeeUserAccountLinkUseCase(
                repository,
                issueInitialSetupToken,
                initialSetupProperties
        );
    }

    @Test
    @DisplayName("Creación exitosa: persiste cuenta, emite token y retorna emisión con enlace y displayName")
    void create_datosValidos_creaCuentaYRetornaEmision() {
        EmployeeUserAccountRepository.EmployeeTarget employee =
                new EmployeeUserAccountRepository.EmployeeTarget(EMPLOYEE_ID, ORG_ID, "EMP-001", DISPLAY_NAME, true, 0);
        when(repository.findEmployeeTarget(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(employee));
        when(repository.findByEmployeeId(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.empty());
        when(repository.existsByNormalizedEmail(ORG_ID, EMAIL)).thenReturn(false);

        EmployeeUserAccount account = new EmployeeUserAccount(
                USER_ID, ORG_ID, EMPLOYEE_ID, EMAIL, EMAIL, ROLE, true, false, 0L, NOW, NOW
        );
        when(repository.createAccount(eq(ORG_ID), eq(EMPLOYEE_ID), eq(EMAIL), eq(EMAIL), eq(DISPLAY_NAME), eq(ROLE), eq(NOW)))
                .thenReturn(account);

        when(issueInitialSetupToken.issue(ORG_ID, USER_ID))
                .thenReturn(Optional.of(new InitialSetupTokenEmission(TOKEN_ID, ORG_ID, USER_ID, RAW_TOKEN, EXPIRES_AT)));

        EmployeeUserAccountEmission emission = createUseCase.execute(ORG_ID, EMPLOYEE_ID, EMAIL, ROLE);

        assertThat(emission.userId()).isEqualTo(USER_ID);
        assertThat(emission.employeeId()).isEqualTo(EMPLOYEE_ID);
        assertThat(emission.email()).isEqualTo(EMAIL);
        assertThat(emission.displayName()).isEqualTo(DISPLAY_NAME);
        assertThat(emission.role()).isEqualTo(ROLE);
        assertThat(emission.setupLink()).isEqualTo("https://app.turnoshift.example/setup#token=" + RAW_TOKEN);
        assertThat(emission.expiresAt()).isEqualTo(EXPIRES_AT);

        verify(repository).createAccount(ORG_ID, EMPLOYEE_ID, EMAIL, EMAIL, DISPLAY_NAME, ROLE, NOW);
        verify(issueInitialSetupToken).issue(ORG_ID, USER_ID);
    }

    @Test
    @DisplayName("Creación rechaza rol no permitido")
    void create_rolInvalido_lanzaInvalidAccountRoleException() {
        assertThatThrownBy(() -> createUseCase.execute(ORG_ID, EMPLOYEE_ID, EMAIL, "ADMINISTRADOR"))
                .isInstanceOf(InvalidAccountRoleException.class)
                .hasMessageContaining("Solo se permite asignar los roles COLABORADOR o SUPERVISOR");
    }

    @Test
    @DisplayName("Creación rechaza empleado inactivo")
    void create_empleadoInactivo_lanzaEmployeeInactiveException() {
        EmployeeUserAccountRepository.EmployeeTarget employee =
                new EmployeeUserAccountRepository.EmployeeTarget(EMPLOYEE_ID, ORG_ID, "EMP-001", DISPLAY_NAME, false, 0);
        when(repository.findEmployeeTarget(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(employee));

        assertThatThrownBy(() -> createUseCase.execute(ORG_ID, EMPLOYEE_ID, EMAIL, ROLE))
                .isInstanceOf(EmployeeInactiveException.class);
    }

    @Test
    @DisplayName("Creación rechaza empleado con cuenta existente")
    void create_cuentaYaExiste_lanzaAccountAlreadyExistsException() {
        EmployeeUserAccountRepository.EmployeeTarget employee =
                new EmployeeUserAccountRepository.EmployeeTarget(EMPLOYEE_ID, ORG_ID, "EMP-001", DISPLAY_NAME, true, 0);
        when(repository.findEmployeeTarget(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(employee));
        when(repository.findByEmployeeId(ORG_ID, EMPLOYEE_ID))
                .thenReturn(Optional.of(new EmployeeUserAccount(USER_ID, ORG_ID, EMPLOYEE_ID, EMAIL, EMAIL, ROLE, true, false, 0L, NOW, NOW)));

        assertThatThrownBy(() -> createUseCase.execute(ORG_ID, EMPLOYEE_ID, EMAIL, ROLE))
                .isInstanceOf(AccountAlreadyExistsException.class);
    }

    @Test
    @DisplayName("Reemisión exitosa: emite nuevo token y retorna nueva emisión")
    void reissue_datosValidos_emiteNuevoTokenYEnlace() {
        EmployeeUserAccountRepository.EmployeeTarget employee =
                new EmployeeUserAccountRepository.EmployeeTarget(EMPLOYEE_ID, ORG_ID, "EMP-001", DISPLAY_NAME, true, 0);
        when(repository.findEmployeeTarget(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(employee));

        EmployeeUserAccount account = new EmployeeUserAccount(
                USER_ID, ORG_ID, EMPLOYEE_ID, EMAIL, EMAIL, ROLE, true, false, 0L, NOW, NOW
        );
        when(repository.findByEmployeeId(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(account));

        when(issueInitialSetupToken.issue(ORG_ID, USER_ID))
                .thenReturn(Optional.of(new InitialSetupTokenEmission(TOKEN_ID, ORG_ID, USER_ID, "tok_reissued_789", EXPIRES_AT)));

        EmployeeUserAccountEmission emission = reissueUseCase.execute(ORG_ID, EMPLOYEE_ID);

        assertThat(emission.setupLink()).isEqualTo("https://app.turnoshift.example/setup#token=tok_reissued_789");
        assertThat(emission.displayName()).isEqualTo(DISPLAY_NAME);
        assertThat(emission.email()).isEqualTo(EMAIL);
        verify(issueInitialSetupToken).issue(ORG_ID, USER_ID);
    }

    @Test
    @DisplayName("Reemisión rechaza cuenta que ya tiene contraseña establecida")
    void reissue_cuentaYaActivada_lanzaPasswordAlreadySetException() {
        EmployeeUserAccountRepository.EmployeeTarget employee =
                new EmployeeUserAccountRepository.EmployeeTarget(EMPLOYEE_ID, ORG_ID, "EMP-001", DISPLAY_NAME, true, 0);
        when(repository.findEmployeeTarget(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(employee));

        EmployeeUserAccount activatedAccount = new EmployeeUserAccount(
                USER_ID, ORG_ID, EMPLOYEE_ID, EMAIL, EMAIL, ROLE, true, true, 0L, NOW, NOW
        );
        when(repository.findByEmployeeId(ORG_ID, EMPLOYEE_ID)).thenReturn(Optional.of(activatedAccount));

        assertThatThrownBy(() -> reissueUseCase.execute(ORG_ID, EMPLOYEE_ID))
                .isInstanceOf(PasswordAlreadySetException.class);
    }
}
