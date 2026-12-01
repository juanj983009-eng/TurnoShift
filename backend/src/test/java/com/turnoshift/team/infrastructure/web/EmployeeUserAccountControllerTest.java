package com.turnoshift.team.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.TurnoShiftWebMvcProblemAdvice;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.application.CreateEmployeeUserAccountUseCase;
import com.turnoshift.team.application.EmployeeUserAccountEmission;
import com.turnoshift.team.application.EmployeeUserAccountSummary;
import com.turnoshift.team.application.GetEmployeeUserAccountUseCase;
import com.turnoshift.team.application.InvitationEmailDeliveryResult;
import com.turnoshift.team.application.InvitationEmailSender;
import com.turnoshift.team.application.ReissueEmployeeUserAccountLinkUseCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Unit: EmployeeUserAccountController — Validaciones HTTP y Manejo de Errores Problem Details")
class EmployeeUserAccountControllerTest {

    private CreateEmployeeUserAccountUseCase createUseCase;
    private ReissueEmployeeUserAccountLinkUseCase reissueUseCase;
    private GetEmployeeUserAccountUseCase getUseCase;
    private BusinessIdempotentOperationExecutor executor;
    private InvitationEmailSender invitationEmailSender;
    private ObjectMapper objectMapper;
    private MockMvc mockMvc;

    private static final UUID ORG_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID EMPLOYEE_ID = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        createUseCase = Mockito.mock(CreateEmployeeUserAccountUseCase.class);
        reissueUseCase = Mockito.mock(ReissueEmployeeUserAccountLinkUseCase.class);
        getUseCase = Mockito.mock(GetEmployeeUserAccountUseCase.class);
        executor = Mockito.mock(BusinessIdempotentOperationExecutor.class);
        invitationEmailSender = Mockito.mock(InvitationEmailSender.class);
        objectMapper = new ObjectMapper();

        EmployeeUserAccountController controller = new EmployeeUserAccountController(
                createUseCase,
                reissueUseCase,
                getUseCase,
                executor,
                objectMapper,
                invitationEmailSender
        );

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new TurnoShiftWebMvcProblemAdvice())
                .build();

        authenticateAs("ADMINISTRADOR");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                ADMIN_ID,
                ORG_ID,
                "admin@empresa.example",
                "Admin Prueba",
                role,
                null,
                1L,
                "Empresa Prueba",
                "America/Bogota"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("GET /employees/{id}/user-account con UUID inválido responde 400 VALIDATION_FAILED")
    void get_uuidInvalido_responde400() throws Exception {
        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", "no-es-un-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.type").value("/problems/validation-failed"));
    }

    @Test
    @DisplayName("GET /employees/{id}/user-account devuelve resumen con hasAccount false cuando no tiene cuenta")
    void get_sinCuenta_devuelve200ConHasAccountFalse() throws Exception {
        when(getUseCase.execute(eq(ORG_ID), eq(EMPLOYEE_ID)))
                .thenReturn(EmployeeUserAccountSummary.notCreated(EMPLOYEE_ID));

        mockMvc.perform(get("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.hasAccount").value(false))
                .andExpect(jsonPath("$.employeeId").value(EMPLOYEE_ID.toString()))
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account sin Idempotency-Key responde 400 VALIDATION_FAILED")
    void post_sinIdempotencyKey_responde400() throws Exception {
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "COLABORADOR"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account con email inválido responde 400 VALIDATION_FAILED")
    void post_emailInvalido_responde400() throws Exception {
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "correo-no-valido",
                                  "role": "COLABORADOR"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account con rol no permitido responde 400 VALIDATION_FAILED")
    void post_rolNoPermitido_responde400() throws Exception {
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "ADMINISTRADOR"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account/reissue-setup-link sin Idempotency-Key responde 400 VALIDATION_FAILED")
    void reissue_sinIdempotencyKey_responde400() throws Exception {
        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link", EMPLOYEE_ID))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account exitoso: confirma transacción y despacha correo post-commit")
    void post_creacionExitosa_responde201ConEmailDelivery() throws Exception {
        EmployeeUserAccountEmission emission = new EmployeeUserAccountEmission(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                "colab@empresa.com",
                "Carlos Mendoza",
                "COLABORADOR",
                "https://app.turnoshift.example/setup#token=tok_test_123",
                Instant.parse("2026-11-08T15:00:00Z")
        );

        when(executor.execute(any(), any())).thenAnswer(invocation -> {
            var effect = (java.util.function.Supplier<EmployeeUserAccountExecutionResult>) invocation.getArgument(1);
            when(createUseCase.execute(eq(ORG_ID), eq(EMPLOYEE_ID), eq("colab@empresa.com"), eq("COLABORADOR")))
                    .thenReturn(emission);
            return new com.turnoshift.security.idempotency.BusinessIdempotencyResult.Proceed<>(effect.get());
        });

        when(invitationEmailSender.sendInvitation(
                eq("colab@empresa.com"),
                eq("Carlos Mendoza"),
                eq("COLABORADOR"),
                eq("https://app.turnoshift.example/setup#token=tok_test_123"),
                any()
        )).thenReturn(InvitationEmailDeliveryResult.sent("Invitación enviada por correo electrónico a colab@empresa.com."));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "COLABORADOR",
                                  "sendEmail": true
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.email").value("colab@empresa.com"))
                .andExpect(jsonPath("$.role").value("COLABORADOR"))
                .andExpect(jsonPath("$.setupLink").value("https://app.turnoshift.example/setup#token=tok_test_123"))
                .andExpect(jsonPath("$.emailSent").value(true))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("SENT"))
                .andExpect(jsonPath("$.emailDeliveryMessage").value("Invitación enviada por correo electrónico a colab@empresa.com."));

        verify(invitationEmailSender).sendInvitation(
                eq("colab@empresa.com"),
                eq("Carlos Mendoza"),
                eq("COLABORADOR"),
                eq("https://app.turnoshift.example/setup#token=tok_test_123"),
                any()
        );
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account con sendEmail = false: no invoca sender y retorna NOT_REQUESTED")
    void post_sendEmailFalse_noInvocaSenderYRetornaNotRequested() throws Exception {
        EmployeeUserAccountEmission emission = new EmployeeUserAccountEmission(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                "colab@empresa.com",
                "Carlos Mendoza",
                "COLABORADOR",
                "https://app.turnoshift.example/setup#token=tok_test_123",
                Instant.parse("2026-11-08T15:00:00Z")
        );

        when(executor.execute(any(), any())).thenAnswer(invocation -> {
            var effect = (java.util.function.Supplier<EmployeeUserAccountExecutionResult>) invocation.getArgument(1);
            when(createUseCase.execute(eq(ORG_ID), eq(EMPLOYEE_ID), eq("colab@empresa.com"), eq("COLABORADOR")))
                    .thenReturn(emission);
            return new com.turnoshift.security.idempotency.BusinessIdempotencyResult.Proceed<>(effect.get());
        });

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "COLABORADOR",
                                  "sendEmail": false
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.emailSent").value(false))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("NOT_REQUESTED"));

        verify(invitationEmailSender, never()).sendInvitation(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Fallo transaccional en BD revierte la operación y NUNCA envía correo de invitación")
    void post_falloTransaccional_noEnviaCorreo() {
        when(executor.execute(any(), any()))
                .thenThrow(new DataIntegrityViolationException("Fallo simulado de transacción en base de datos"));

        assertThatThrownBy(() ->
                mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "COLABORADOR",
                                  "sendEmail": true
                                }
                                """))
        ).hasRootCauseInstanceOf(DataIntegrityViolationException.class);

        // Verificación estricta: ¡NUNCA se invoca el servicio de envío de correos si falla la transacción!
        verify(invitationEmailSender, never()).sendInvitation(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /employees/{id}/user-account/reissue-setup-link con fallo SMTP: responde 200, enlace manual disponible y emailSent = false")
    void reissue_falloCorreo_responde200ConEmailSentFalseYEnlaceManual() throws Exception {
        EmployeeUserAccountEmission emission = new EmployeeUserAccountEmission(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                "colab@empresa.com",
                "Carlos Mendoza",
                "COLABORADOR",
                "https://app.turnoshift.example/setup#token=tok_reissue_456",
                Instant.parse("2026-11-08T15:00:00Z")
        );

        when(executor.execute(any(), any())).thenAnswer(invocation -> {
            var effect = (java.util.function.Supplier<EmployeeUserAccountExecutionResult>) invocation.getArgument(1);
            when(reissueUseCase.execute(eq(ORG_ID), eq(EMPLOYEE_ID)))
                    .thenReturn(emission);
            return new com.turnoshift.security.idempotency.BusinessIdempotencyResult.Proceed<>(effect.get());
        });

        when(invitationEmailSender.sendInvitation(
                eq("colab@empresa.com"),
                eq("Carlos Mendoza"),
                eq("COLABORADOR"),
                eq("https://app.turnoshift.example/setup#token=tok_reissue_456"),
                any()
        )).thenReturn(InvitationEmailDeliveryResult.failed("No se pudo entregar el correo de invitación: SMTP Connection timed out"));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account/reissue-setup-link?sendEmail=true", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.setupLink").value("https://app.turnoshift.example/setup#token=tok_reissue_456"))
                .andExpect(jsonPath("$.emailSent").value(false))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("FAILED"))
                .andExpect(jsonPath("$.emailDeliveryMessage").value("No se pudo entregar el correo de invitación: SMTP Connection timed out"));

        verify(invitationEmailSender).sendInvitation(
                eq("colab@empresa.com"),
                eq("Carlos Mendoza"),
                eq("COLABORADOR"),
                eq("https://app.turnoshift.example/setup#token=tok_reissue_456"),
                any()
        );
    }

    @Test
    @DisplayName("Replay de creación (DEC-09): responde 409 INITIAL_LINK_ALREADY_EMITTED y NUNCA reenvía correo")
    void post_replayIdempotente_responde409AlreadyEmitted() throws Exception {
        when(executor.execute(any(), any()))
                .thenReturn(new com.turnoshift.security.idempotency.BusinessIdempotencyResult.Replay<>(
                        new EmployeeUserAccountExecutionResult.AlreadyEmitted()
                ));

        mockMvc.perform(post("/api/v1/employees/{employeeId}/user-account", EMPLOYEE_ID)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "colab@empresa.com",
                                  "role": "COLABORADOR"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("INITIAL_LINK_ALREADY_EMITTED"))
                .andExpect(jsonPath("$.type").value("/problems/initial-link-already-emitted"));

        verify(invitationEmailSender, never()).sendInvitation(any(), any(), any(), any(), any());
    }
}
