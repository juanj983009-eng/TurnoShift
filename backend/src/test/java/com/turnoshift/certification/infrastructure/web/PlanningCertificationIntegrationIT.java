package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.application.PendingRegularizationsResponse;
import com.turnoshift.certification.application.PublishedComplianceTrackingService;
import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import com.turnoshift.openshift.application.ApplyToOpenShiftUseCase;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.infrastructure.persistence.JdbcOpenShiftRepository;
import com.turnoshift.schedule.application.PublishScheduleCommand;
import com.turnoshift.schedule.application.PublishScheduleDraftUseCase;
import com.turnoshift.schedule.application.ValidateScheduleDraftUseCase;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.validation.BlockingErrorCode;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.swap.application.CreateSwapRequestUseCase;
import com.turnoshift.swap.domain.SwapParticipantIneligibleException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("IT: Integración de Certificaciones en Planificación, Operaciones Activas y Compliance Tracking")
class PlanningCertificationIntegrationIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    @DynamicPropertySource
    static void configureProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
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

    @Autowired
    private ValidateScheduleDraftUseCase validateUseCase;

    @Autowired
    private PublishScheduleDraftUseCase publishUseCase;

    @Autowired
    private PublishedComplianceTrackingService complianceTrackingService;

    @Autowired
    private JdbcScheduleDraftRepository draftRepository;

    @Autowired
    private JdbcScheduleRepository scheduleRepository;

    @Autowired
    private JdbcSchedulePublicationRepository publicationRepository;

    @Autowired
    private JdbcOpenShiftRepository openShiftRepository;

    @Autowired
    private ApplyToOpenShiftUseCase applyToOpenShiftUseCase;

    @Autowired
    private CreateSwapRequestUseCase createSwapRequestUseCase;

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
        Integer existingCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sites WHERE organization_id = ? AND is_primary = 1",
                Integer.class,
                orgId
        );
        boolean isPrimary = (existingCount == null || existingCount == 0);
        UUID siteId = UUID.randomUUID();
        String code = "SITE-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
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

    private UUID createEmployee(UUID orgId, UUID siteId, UUID positionId, String code, String displayName) {
        UUID employeeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id,
                    is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, employeeId, orgId, code, displayName, positionId, siteId);
        return employeeId;
    }

    private void linkUserToEmployee(UUID userId, UUID employeeId) {
        jdbc.update("UPDATE app_users SET employee_id = ? WHERE id = ?", employeeId, userId);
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

    private void addPositionRequirement(UUID orgId, UUID positionId, UUID certificationId, UUID createdByUserId) {
        jdbc.update("""
                INSERT INTO position_certification_requirements (organization_id, position_id, certification_id, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, SYSUTCDATETIME())
                """, orgId, positionId, certificationId, createdByUserId);
    }

    private UUID grantEmployeeCertification(UUID orgId, UUID employeeId, UUID certId, LocalDate validFrom, LocalDate validUntil) {
        UUID accreditationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employee_certifications (id, organization_id, employee_id, certification_id,
                    valid_from, valid_until, status, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, accreditationId, orgId, employeeId, certId, validFrom, validUntil);
        return accreditationId;
    }

    private UUID createPolicy(UUID orgId, UUID adminUserId) {
        UUID policyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes,
                    weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at)
                VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial test', SYSUTCDATETIME())
                """, policyId, orgId, adminUserId);
        jdbc.update("""
                UPDATE organizations SET current_policy_version_id = ? WHERE id = ?
                """, policyId, orgId);
        return policyId;
    }

    private UUID createSchedule(UUID orgId, UUID siteId, LocalDate weekStart) {
        UUID scheduleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id,
                    lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, NULL, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                """, scheduleId, orgId, siteId, weekStart);
        return scheduleId;
    }

    private ScheduleDraft createDraftWithAssignment(
            UUID orgId, UUID scheduleId, UUID employeeId, UUID positionId,
            Instant shiftStart, Instant shiftEnd, UUID createdByUserId
    ) {
        UUID draftId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID draftAssignId = UUID.randomUUID();

        DraftAssignment da = new DraftAssignment(
                draftAssignId,
                orgId,
                scheduleId,
                draftId,
                null,
                null,
                employeeId,
                positionId,
                ShiftInterval.of(shiftStart, shiftEnd),
                Instant.now(),
                Instant.now()
        );

        ScheduleDraft draft = new ScheduleDraft(
                draftId,
                orgId,
                scheduleId,
                null,
                DraftStatus.BORRADOR,
                null,
                null,
                createdByUserId,
                0L,
                Instant.now(),
                Instant.now(),
                List.of()
        );

        draftRepository.createDraft(draft);
        draftRepository.insertAssignment(da, 0L);
        return draftRepository.findById(orgId, draftId).orElseThrow();
    }

    @Test
    @DisplayName("Publicación bloqueada por motor determinista cuando colaborador asignado carece de certificación obligatoria")
    void publicacionBorrador_bloqueadaSiColaboradorNoTieneCertificacionObligatoria() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID orgId = admin.orgId();
        UUID siteId = createSite(orgId, "Sede Central");
        UUID posId = createPosition(orgId, "POS-CLINIC", "Enfermero de Turno");
        UUID empId = createEmployee(orgId, siteId, posId, "EMP-001", "Carlos Méndez");
        UUID certId = createCertification(orgId, "CERT-BLS", "Soporte Vital Básico", true);
        addPositionRequirement(orgId, posId, certId, admin.userId());
        createPolicy(orgId, admin.userId());

        LocalDate weekStart = LocalDate.now().plusWeeks(1);
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant shiftStart = weekStart.atTime(8, 0).atZone(zone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(zone).toInstant();

        UUID scheduleId = createSchedule(orgId, siteId, weekStart);
        ScheduleDraft draft = createDraftWithAssignment(orgId, scheduleId, empId, posId, shiftStart, shiftEnd, admin.userId());

        // 1. Evaluar borrador
        ScheduleValidationResult valResult = validateUseCase.execute(orgId, draft.id());
        assertThat(valResult.canPublish()).isFalse();
        assertThat(valResult.blockingErrors()).anyMatch(e -> e.code() == BlockingErrorCode.CERTIFICATION_MISSING);

        // 2. Intentar publicar atómicamente debe ser bloqueado por PublicationBlockedByErrorsException
        PublishScheduleCommand cmd = new PublishScheduleCommand(
                orgId, draft.id(), admin.userId(), draft.lockVersion(),
                valResult.validationFingerprintHex(), false, Set.of(),
                "Publicación inicial", UUID.randomUUID()
        );

        assertThatThrownBy(() -> publishUseCase.execute(cmd))
                .isInstanceOf(PublicationBlockedByErrorsException.class);
    }

    @Test
    @DisplayName("Publicación exitosa cuando colaborador cuenta con acreditación obligatoria vigente")
    void publicacionBorrador_exitosaCuandoColaboradorEstaAcreditado() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID orgId = admin.orgId();
        UUID siteId = createSite(orgId, "Sede Norte");
        UUID posId = createPosition(orgId, "POS-MED", "Médico General");
        UUID empId = createEmployee(orgId, siteId, posId, "EMP-002", "Dra. Sofía");
        UUID certId = createCertification(orgId, "CERT-ACLS", "Soporte Vital Avanzado", true);
        addPositionRequirement(orgId, posId, certId, admin.userId());
        createPolicy(orgId, admin.userId());

        LocalDate weekStart = LocalDate.now().plusWeeks(2);
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant shiftStart = weekStart.atTime(7, 0).atZone(zone).toInstant();
        Instant shiftEnd = weekStart.atTime(15, 0).atZone(zone).toInstant();

        // Otorgar acreditación activa cubriendo el turno
        grantEmployeeCertification(orgId, empId, certId, weekStart.minusMonths(1), weekStart.plusMonths(11));

        UUID scheduleId = createSchedule(orgId, siteId, weekStart);
        ScheduleDraft draft = createDraftWithAssignment(orgId, scheduleId, empId, posId, shiftStart, shiftEnd, admin.userId());

        ScheduleValidationResult valResult = validateUseCase.execute(orgId, draft.id());
        assertThat(valResult.canPublish()).isTrue();
        assertThat(valResult.blockingErrors()).isEmpty();

        PublishScheduleCommand cmd = new PublishScheduleCommand(
                orgId, draft.id(), admin.userId(), draft.lockVersion(),
                valResult.validationFingerprintHex(), false, Set.of(),
                "Publicación inicial", UUID.randomUUID()
        );

        SchedulePublication publication = publishUseCase.execute(cmd);
        assertThat(publication).isNotNull();
        assertThat(publication.publicationNumber()).isGreaterThanOrEqualTo(1);

        // Schedule tiene la publicación como currentPublicationId
        Schedule updatedSchedule = scheduleRepository.findById(orgId, scheduleId).orElseThrow();
        assertThat(updatedSchedule.currentPublicationId()).isEqualTo(publication.id());
    }

    @Test
    @DisplayName("Revocar acreditación calcula complianceImpact, preserva publicaciones oficiales y consulta pendientes")
    void revocacionAcreditacion_calculaComplianceImpact_yApareceEnCompromisosPendientes() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID orgId = admin.orgId();
        UUID siteId = createSite(orgId, "Sede Sur");
        UUID posId = createPosition(orgId, "POS-FARM", "Farmacéutico");
        UUID empId = createEmployee(orgId, siteId, posId, "EMP-003", "Farm. Andrea");
        UUID certId = createCertification(orgId, "CERT-FARMA", "Habilitación Farmacéutica", true);
        addPositionRequirement(orgId, posId, certId, admin.userId());
        createPolicy(orgId, admin.userId());

        LocalDate weekStart = LocalDate.now().plusWeeks(3);
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant shiftStart = weekStart.atTime(8, 0).atZone(zone).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(zone).toInstant();

        UUID accreditationId = grantEmployeeCertification(orgId, empId, certId, weekStart.minusMonths(1), weekStart.plusMonths(6));

        UUID scheduleId = createSchedule(orgId, siteId, weekStart);
        ScheduleDraft draft = createDraftWithAssignment(orgId, scheduleId, empId, posId, shiftStart, shiftEnd, admin.userId());

        ScheduleValidationResult valResult = validateUseCase.execute(orgId, draft.id());
        PublishScheduleCommand cmd = new PublishScheduleCommand(
                orgId, draft.id(), admin.userId(), draft.lockVersion(),
                valResult.validationFingerprintHex(), false, Set.of(),
                "Publicación inicial", UUID.randomUUID()
        );
        SchedulePublication publicationBeforeRevoke = publishUseCase.execute(cmd);
        UUID pubIdBeforeRevoke = publicationBeforeRevoke.id();

        // 1. Revocar la acreditación vía API HTTP
        String revokeJson = """
                {
                  "reason": "Retiro formal de habilitación por autoridad sanitaria",
                  "expectedLockVersion": 0
                }
                """;

        MvcResult revokeResult = mockMvc.perform(post("/api/v1/employees/" + empId + "/certifications/" + accreditationId + "/revoke")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(revokeJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.complianceImpact.hasAffectedPublishedShifts").value(true))
                .andExpect(jsonPath("$.complianceImpact.affectedPublishedShiftsCount").value(1))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].scheduleId").value(scheduleId.toString()))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].requiresRegularization").value(true))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].actionRequired").value("SUBSTITUTION_OR_RENEWAL_REQUIRED"))
                .andReturn();

        // 2. La publicación oficial original permanece intacta en base de datos
        SchedulePublication publicationAfterRevoke = publicationRepository.findById(orgId, pubIdBeforeRevoke).orElseThrow();
        assertThat(publicationAfterRevoke.id()).isEqualTo(pubIdBeforeRevoke);

        // 3. Consulta de regularizaciones pendientes como ADMINISTRADOR
        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPending").value(1))
                .andExpect(jsonPath("$.futureCount").value(1))
                .andExpect(jsonPath("$.items[0].scheduleId").value(scheduleId.toString()))
                .andExpect(jsonPath("$.items[0].violationCode").value("CERTIFICATION_MISSING"));

        // 4. Supervisor de esta sede consulta y ve el compromiso
        UserSession supervisorOk = createAndLoginUserInOrg("SUPERVISOR", orgId, admin.orgCode());
        assignSupervisorSiteScope(orgId, supervisorOk.userId(), siteId);

        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(supervisorOk.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPending").value(1))
                .andExpect(jsonPath("$.items[0].siteId").value(siteId.toString()));

        // 5. Supervisor de OTRA sede consulta y recibe lista vacía (aislamiento y privacidad multisede)
        UUID otherSiteId = createSite(orgId, "Sede Remota");
        UserSession supervisorOther = createAndLoginUserInOrg("SUPERVISOR", orgId, admin.orgCode());
        assignSupervisorSiteScope(orgId, supervisorOther.userId(), otherSiteId);

        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(supervisorOther.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPending").value(0))
                .andExpect(jsonPath("$.items").isEmpty());

        // 6. Colaborador recibe 403 Forbidden
        UserSession colaborador = createAndLoginUserInOrg("COLABORADOR", orgId, admin.orgCode());
        linkUserToEmployee(colaborador.userId(), empId);

        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(colaborador.sessionCookie()))
                .andExpect(status().isForbidden());

        // 7. Regularización Dinámica: Administrador otorga nueva acreditación válida
        grantEmployeeCertification(orgId, empId, certId, weekStart.minusDays(1), weekStart.plusMonths(12));

        // La consulta de pendientes se actualiza dinámicamente: la incidencia desaparece de inmediato
        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPending").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    @DisplayName("Turnos Abiertos: postulante sin certificación obligatoria es rechazado con error de validación")
    void postulacionTurnoAbierto_rechazaColaboradorSinAcreditacion() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID orgId = admin.orgId();
        UUID siteId = createSite(orgId, "Sede Urgencias");
        UUID posId = createPosition(orgId, "POS-TRAUMA", "Especialista en Trauma");
        UUID empId = createEmployee(orgId, siteId, posId, "EMP-004", "Dr. Ramos");
        UUID certId = createCertification(orgId, "CERT-TRAUMA", "Certificación Trauma", true);
        addPositionRequirement(orgId, posId, certId, admin.userId());

        LocalDate weekStart = LocalDate.now().plusWeeks(2);
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant shiftStart = weekStart.atTime(10, 0).atZone(zone).toInstant();
        Instant shiftEnd = weekStart.atTime(18, 0).atZone(zone).toInstant();

        UUID openShiftId = UUID.randomUUID();
        UUID scheduleId = createSchedule(orgId, siteId, weekStart);

        OpenShift openShift = new OpenShift(
                openShiftId,
                orgId,
                scheduleId,
                siteId,
                posId,
                shiftStart,
                shiftEnd,
                OpenShiftStatus.DISPONIBLE,
                "Turno de urgencia disponible",
                admin.userId(),
                0L,
                Instant.now(),
                Instant.now()
        );
        openShiftRepository.insert(openShift);

        UserSession colabSession = createAndLoginUserInOrg("COLABORADOR", orgId, admin.orgCode());
        linkUserToEmployee(colabSession.userId(), empId);

        // Sin acreditación, la postulación debe ser rechazada
        assertThatThrownBy(() -> applyToOpenShiftUseCase.execute(
                orgId, colabSession.userId(), "COLABORADOR", empId, openShiftId
        )).isInstanceOf(OpenShiftValidationException.class);
    }

    @Test
    @DisplayName("Alineación RN-031: revocación tras iniciar turno permite nueva revisión que lo conserva idéntico y bloquea turnos futuros sin acreditación")
    void revocacionTrasIniciarTurno_nuevaRevisionQueConservaTurnoIniciadoNoBloquea_yTurnoFuturoSinAcreditacionSigueBloqueado() throws Exception {
        UserSession admin = createAndLoginUser("ADMINISTRADOR");
        UUID orgId = admin.orgId();
        UUID siteId = createSite(orgId, "Sede Cuidados");
        UUID posId = createPosition(orgId, "POS-UCI", "Especialista UCI");
        UUID empIdA = createEmployee(orgId, siteId, posId, "EMP-UCI-1", "Dr. Andrés");
        UUID empIdB = createEmployee(orgId, siteId, posId, "EMP-UCI-2", "Dra. Beatriz");
        UUID empIdC = createEmployee(orgId, siteId, posId, "EMP-UCI-3", "Dr. Camilo");
        UUID certId = createCertification(orgId, "CERT-UCI", "Cuidados Intensivos", true);
        addPositionRequirement(orgId, posId, certId, admin.userId());
        createPolicy(orgId, admin.userId());

        LocalDate weekStart = LocalDate.now().plusWeeks(1);
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant shiftAStart = weekStart.atTime(8, 0).atZone(zone).toInstant();
        Instant shiftAEnd = weekStart.atTime(16, 0).atZone(zone).toInstant();
        Instant shiftBStart = weekStart.plusDays(2).atTime(8, 0).atZone(zone).toInstant();
        Instant shiftBEnd = weekStart.plusDays(2).atTime(16, 0).atZone(zone).toInstant();

        UUID accIdA = grantEmployeeCertification(orgId, empIdA, certId, weekStart.minusMonths(1), weekStart.plusMonths(6));
        grantEmployeeCertification(orgId, empIdB, certId, weekStart.minusMonths(1), weekStart.plusMonths(6));

        // 1. Crear y publicar la versión inicial (Publicación 1)
        UUID scheduleId = createSchedule(orgId, siteId, weekStart);
        UUID draft1Id = UUID.randomUUID();
        UUID da1Id = UUID.randomUUID();
        UUID da2Id = UUID.randomUUID();

        DraftAssignment da1 = new DraftAssignment(
                da1Id, orgId, scheduleId, draft1Id, null, null,
                empIdA, posId, ShiftInterval.of(shiftAStart, shiftAEnd),
                Instant.now(), Instant.now()
        );
        DraftAssignment da2 = new DraftAssignment(
                da2Id, orgId, scheduleId, draft1Id, null, null,
                empIdB, posId, ShiftInterval.of(shiftBStart, shiftBEnd),
                Instant.now(), Instant.now()
        );

        ScheduleDraft draft1 = new ScheduleDraft(
                draft1Id, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, admin.userId(), 0L, Instant.now(), Instant.now(), List.of()
        );
        draftRepository.createDraft(draft1);
        draftRepository.insertAssignment(da1, 0L);
        draftRepository.insertAssignment(da2, 1L);

        ScheduleValidationResult val1 = validateUseCase.execute(orgId, draft1Id);
        assertThat(val1.canPublish()).isTrue();

        PublishScheduleCommand cmd1 = new PublishScheduleCommand(
                orgId, draft1Id, admin.userId(), 2L,
                val1.validationFingerprintHex(), false, Set.of(),
                "Publicación inicial", UUID.randomUUID()
        );
        SchedulePublication pub1 = publishUseCase.execute(cmd1);
        assertThat(pub1).isNotNull();

        // Obtener asignaciones publicadas
        String getShiftsSql = """
                SELECT pa.assignment_id, pa.assignment_revision_id, ar.employee_id
                FROM publication_assignments pa
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE pa.organization_id = ? AND pa.publication_id = ?
                """;
        List<Map<String, Object>> pubShifts = jdbc.queryForList(getShiftsSql, orgId, pub1.id());
        UUID assignIdA = null;
        UUID revIdA = null;
        UUID assignIdB = null;
        UUID revIdB = null;
        for (Map<String, Object> row : pubShifts) {
            UUID emp = UUID.fromString(row.get("employee_id").toString());
            if (emp.equals(empIdA)) {
                assignIdA = UUID.fromString(row.get("assignment_id").toString());
                revIdA = UUID.fromString(row.get("assignment_revision_id").toString());
            } else if (emp.equals(empIdB)) {
                assignIdB = UUID.fromString(row.get("assignment_id").toString());
                revIdB = UUID.fromString(row.get("assignment_revision_id").toString());
            }
        }
        assertThat(assignIdA).isNotNull();
        assertThat(assignIdB).isNotNull();

        // 2. Simular que el Turno A ya comenzó (inició hace 2 horas y termina en 6 horas)
        Instant now = Instant.now();
        Instant startedShiftAStart = now.minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
        Instant startedShiftAEnd = now.plus(Duration.ofHours(6)).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("""
                UPDATE assignment_revisions
                SET starts_at = ?, ends_at = ?
                WHERE organization_id = ? AND id = ?
                """, OffsetDateTime.ofInstant(startedShiftAStart, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(startedShiftAEnd, ZoneOffset.UTC),
                orgId, revIdA);

        // 3. Revocar acreditación de Dr. Andrés (iniciada post-comienzo del turno)
        String revokeJson = """
                {
                  "reason": "Revocación médica sobreviniente",
                  "expectedLockVersion": 0
                }
                """;

        mockMvc.perform(post("/api/v1/employees/" + empIdA + "/certifications/" + accIdA + "/revoke")
                        .cookie(admin.sessionCookie())
                        .header("X-CSRF-TOKEN", admin.csrfToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(revokeJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.complianceImpact.hasAffectedPublishedShifts").value(true))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].isStarted").value(true))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].requiresRegularization").value(false))
                .andExpect(jsonPath("$.complianceImpact.affectedSchedules[0].actionRequired").value("INFORMATIVE_AUDIT_STARTED_SHIFT"));

        // 4. Crear nuevo borrador de revisión que conserva el Turno A idéntico y modifica Turno B futuro válido
        UUID draft2Id = UUID.randomUUID();
        DraftAssignment daRevA = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draft2Id,
                assignIdA, revIdA, empIdA, posId,
                ShiftInterval.of(startedShiftAStart, startedShiftAEnd),
                Instant.now(), Instant.now()
        );

        Instant shiftBModStart = weekStart.plusDays(2).atTime(9, 0).atZone(zone).toInstant();
        Instant shiftBModEnd = weekStart.plusDays(2).atTime(17, 0).atZone(zone).toInstant();
        DraftAssignment daRevB = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draft2Id,
                assignIdB, revIdB, empIdB, posId,
                ShiftInterval.of(shiftBModStart, shiftBModEnd),
                Instant.now(), Instant.now()
        );

        ScheduleDraft draft2 = new ScheduleDraft(
                draft2Id, orgId, scheduleId, pub1.id(), DraftStatus.BORRADOR,
                null, null, admin.userId(), 0L, Instant.now(), Instant.now(), List.of()
        );
        draftRepository.createDraft(draft2);
        draftRepository.insertAssignment(daRevA, 0L);
        draftRepository.insertAssignment(daRevB, 1L);

        // 5. Validar y publicar la revisión: NO se bloquea por el turno iniciado
        ScheduleValidationResult valRev2 = validateUseCase.execute(orgId, draft2Id);
        assertThat(valRev2.canPublish()).isTrue();
        assertThat(valRev2.blockingErrors()).isEmpty();

        PublishScheduleCommand cmd2 = new PublishScheduleCommand(
                orgId, draft2Id, admin.userId(), 2L,
                valRev2.validationFingerprintHex(), false, Set.of(),
                "Publicación de revisión 2 con ajuste futuro", UUID.randomUUID()
        );
        SchedulePublication pub2 = publishUseCase.execute(cmd2);
        assertThat(pub2).isNotNull();
        assertThat(pub2.publicationNumber()).isEqualTo(2);

        // 6. Consultar regularizaciones pendientes: el Turno A sigue apareciendo con su trazabilidad de auditoría
        mockMvc.perform(get("/api/v1/compliance/pending-regularizations")
                        .cookie(admin.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPending").value(1))
                .andExpect(jsonPath("$.items[0].assignmentId").value(assignIdA.toString()))
                .andExpect(jsonPath("$.items[0].isStarted").value(true))
                .andExpect(jsonPath("$.items[0].requiresRegularization").value(false))
                .andExpect(jsonPath("$.items[0].actionRequired").value("INFORMATIVE_AUDIT_STARTED_SHIFT"));

        // 7. Comprobar que un turno futuro sin acreditación en un borrador sigue estrictamente bloqueado
        UUID draft3Id = UUID.randomUUID();
        Instant shiftCFutureStart = weekStart.plusDays(3).atTime(8, 0).atZone(zone).toInstant();
        Instant shiftCFutureEnd = weekStart.plusDays(3).atTime(16, 0).atZone(zone).toInstant();
        DraftAssignment daRevC = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draft3Id,
                null, null, empIdC, posId,
                ShiftInterval.of(shiftCFutureStart, shiftCFutureEnd),
                Instant.now(), Instant.now()
        );

        ScheduleDraft draft3 = new ScheduleDraft(
                draft3Id, orgId, scheduleId, pub2.id(), DraftStatus.BORRADOR,
                null, null, admin.userId(), 0L, Instant.now(), Instant.now(), List.of()
        );
        draftRepository.createDraft(draft3);
        draftRepository.insertAssignment(daRevC, 0L);

        ScheduleValidationResult valRev3 = validateUseCase.execute(orgId, draft3Id);
        assertThat(valRev3.canPublish()).isFalse();
        assertThat(valRev3.blockingErrors()).anyMatch(e -> e.code() == BlockingErrorCode.CERTIFICATION_MISSING);

        PublishScheduleCommand cmd3 = new PublishScheduleCommand(
                orgId, draft3Id, admin.userId(), 1L,
                valRev3.validationFingerprintHex(), false, Set.of(),
                "Intento fallido de publicación con colaborador no acreditado", UUID.randomUUID()
        );
        assertThatThrownBy(() -> publishUseCase.execute(cmd3))
                .isInstanceOf(PublicationBlockedByErrorsException.class);
    }
}
