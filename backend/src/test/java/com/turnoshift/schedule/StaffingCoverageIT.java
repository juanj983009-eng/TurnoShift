package com.turnoshift.schedule;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.application.GetWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.coverage.CreateStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.DeleteStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.EvaluateOperationalCoverageUseCase;
import com.turnoshift.schedule.application.coverage.GetStaffingRequirementsUseCase;
import com.turnoshift.schedule.application.coverage.UpdateStaffingRequirementUseCase;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.coverage.CoverageSegment;
import com.turnoshift.schedule.domain.coverage.CoverageSource;
import com.turnoshift.schedule.domain.coverage.CoverageStatus;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageReport;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageStatus;
import com.turnoshift.schedule.domain.coverage.RequirementCoverageResult;
import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementConflictException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftScheduleMismatchException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningContextSnapshotAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcStaffingRequirementRepository;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.PositionRepository;
import com.turnoshift.team.infrastructure.JdbcEmployeeRepository;
import com.turnoshift.team.infrastructure.JdbcPositionRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Cobertura Operativa de Personal (SQL Server Real)")
class StaffingCoverageIT {

    private static final String DB_URL = "jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false";
    private static final String DB_USER = "sa";
    private static final String DB_PASS = "ST%2EF@97CDL@JRf2XkKupVb";

    private JdbcTemplate jdbcTemplate;
    private JdbcStaffingRequirementRepository requirementRepository;
    private PositionRepository positionRepository;
    private EmployeeRepository employeeRepository;
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    private ScheduleDraftRepository draftRepository;
    private SchedulePublicationRepository publicationRepository;
    private ScheduleRepository scheduleRepository;

    private CreateStaffingRequirementUseCase createUseCase;
    private UpdateStaffingRequirementUseCase updateUseCase;
    private DeleteStaffingRequirementUseCase deleteUseCase;
    private GetStaffingRequirementsUseCase getUseCase;
    private EvaluateOperationalCoverageUseCase evaluateUseCase;

    private final UUID orgA = UUID.randomUUID();
    private final UUID orgB = UUID.randomUUID();
    private final UUID siteA = UUID.randomUUID();
    private final UUID siteB = UUID.randomUUID();
    private final UUID posA = UUID.randomUUID();
    private final UUID posB = UUID.randomUUID();
    private final UUID emp1A = UUID.randomUUID();
    private final UUID emp2A = UUID.randomUUID();
    private final UUID userAdminA = UUID.randomUUID();

    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes
    private final ZoneId zoneBogota = ZoneId.of("America/Bogota");

    @BeforeAll
    static void applyMigrations() {
        Flyway.configure()
                .dataSource(DB_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl(DB_URL);
        dataSource.setUsername(DB_USER);
        dataSource.setPassword(DB_PASS);

        this.jdbcTemplate = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        this.requirementRepository = new JdbcStaffingRequirementRepository(jdbcTemplate);
        this.positionRepository = new JdbcPositionRepository(jdbcTemplate);
        this.employeeRepository = new JdbcEmployeeRepository(jdbcTemplate);
        this.organizationConfigurationRepository = new JdbcOrganizationConfigurationRepository(jdbcTemplate);
        this.draftRepository = new JdbcScheduleDraftRepository(jdbcTemplate);
        this.publicationRepository = new JdbcSchedulePublicationRepository(jdbcTemplate);
        this.scheduleRepository = new JdbcScheduleRepository(jdbcTemplate);

        PlanningContextSnapshotPort snapshotPort = new JdbcPlanningContextSnapshotAdapter(namedJdbcTemplate);

        GetWeeklyScheduleUseCase getWeeklyScheduleUseCase = new GetWeeklyScheduleUseCase(
                scheduleRepository, draftRepository, publicationRepository, snapshotPort, organizationConfigurationRepository
        );

        this.createUseCase = new CreateStaffingRequirementUseCase(
                requirementRepository, positionRepository, organizationConfigurationRepository
        );
        this.updateUseCase = new UpdateStaffingRequirementUseCase(
                requirementRepository, positionRepository
        );
        this.deleteUseCase = new DeleteStaffingRequirementUseCase(
                requirementRepository
        );
        this.getUseCase = new GetStaffingRequirementsUseCase(
                requirementRepository, organizationConfigurationRepository
        );
        this.evaluateUseCase = new EvaluateOperationalCoverageUseCase(
                requirementRepository,
                scheduleRepository,
                draftRepository,
                publicationRepository,
                getWeeklyScheduleUseCase,
                organizationConfigurationRepository,
                employeeRepository
        );

        // Sembrado de organizaciones aisladas
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Cobertura A', 'ACTIVA', 'America/Bogota', 10, 1);", orgA, "COV-A-" + orgA.toString().substring(0, 8).toUpperCase());
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Cobertura B', 'ACTIVA', 'America/Bogota', 10, 1);", orgB, "COV-B-" + orgB.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-A', 'Sede A', 1);", siteA, orgA);
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-B', 'Sede B', 1);", siteB, orgB);

        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-A', 'Cajero', 1);", posA, orgA);
        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-B', 'Vendedor', 1);", posB, orgB);

        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) " +
                "VALUES (?, ?, 'EMP-1-A', 'Carlos Gómez', ?, ?, 1);", emp1A, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) " +
                "VALUES (?, ?, 'EMP-2-A', 'María López', ?, ?, 1);", emp2A, orgA, posA, siteA);

        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'admin@cova.com', 'ADMIN@COVA.COM', 'Admin A', 'ADMINISTRADOR', 1, NULL);", userAdminA, orgA);
    }

    @AfterEach
    void tearDown() {
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM schedule_staffing_requirements WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM draft_assignments WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM schedule_drafts WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM schedules WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM app_users WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM employees WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM positions WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM sites WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM organizations WHERE id IN (?, ?)", orgA, orgB);
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    @DisplayName("CRUD de requisitos de dotación con persistencia y concurrencia optimista")
    void requirementCrudAndOptimisticLocking() {
        // 1. Crear requisito
        CreateStaffingRequirementUseCase.CreateStaffingRequirementCommand createCmd =
                new CreateStaffingRequirementUseCase.CreateStaffingRequirementCommand(
                        orgA, siteA, weekStart, weekStart, posA,
                        LocalTime.of(8, 0), LocalTime.of(16, 0), 2, userAdminA
                );

        StaffingRequirementWithPosition created = createUseCase.execute(createCmd);
        assertThat(created.requirement().id()).isNotNull();
        assertThat(created.requirement().lockVersion()).isZero();
        assertThat(created.positionName()).isEqualTo("Cajero");

        // 2. Consultar requisitos
        List<StaffingRequirementWithPosition> itemsA = getUseCase.execute(orgA, siteA, weekStart, null, null);
        assertThat(itemsA).hasSize(1);
        assertThat(itemsA.getFirst().requirement().id()).isEqualTo(created.requirement().id());

        // Aislamiento: Org B no ve los requisitos de Org A
        List<StaffingRequirementWithPosition> itemsB = getUseCase.execute(orgB, siteB, weekStart, null, null);
        assertThat(itemsB).isEmpty();

        // 3. Actualizar requisito con versión correcta (0) -> nueva versión (1)
        UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand updateCmd =
                new UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand(
                        orgA, created.requirement().id(), weekStart, posA,
                        LocalTime.of(9, 0), LocalTime.of(17, 0), 3, 0L
                );
        StaffingRequirementWithPosition updated = updateUseCase.execute(updateCmd);
        assertThat(updated.requirement().lockVersion()).isEqualTo(1L);
        assertThat(updated.requirement().minEmployees()).isEqualTo(3);
        assertThat(updated.requirement().startTime()).isEqualTo(LocalTime.of(9, 0));

        // 4. Intentar actualizar con versión obsoleta (0) -> StaffingRequirementConflictException
        UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand staleUpdateCmd =
                new UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand(
                        orgA, created.requirement().id(), weekStart, posA,
                        LocalTime.of(9, 0), LocalTime.of(17, 0), 4, 0L
                );
        assertThatThrownBy(() -> updateUseCase.execute(staleUpdateCmd))
                .isInstanceOf(StaffingRequirementConflictException.class);

        // 5. Intentar eliminar con versión obsoleta (0) -> StaffingRequirementConflictException
        assertThatThrownBy(() -> deleteUseCase.execute(orgA, created.requirement().id(), 0L))
                .isInstanceOf(StaffingRequirementConflictException.class);

        // 6. Eliminar con versión vigente (1) -> Éxito
        deleteUseCase.execute(orgA, created.requirement().id(), 1L);

        List<StaffingRequirementWithPosition> itemsAfterDelete = getUseCase.execute(orgA, siteA, weekStart, null, null);
        assertThat(itemsAfterDelete).isEmpty();
    }

    @Test
    @DisplayName("Evaluación de cobertura operativa: reporte NO_CONFIGURADA cuando no hay requisitos")
    void evaluateCoverageWithoutRequirementsReturnsNoConfigurada() {
        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        orgA, siteA, weekStart, CoverageSource.PUBLISHED, null, null, null, zoneBogota
                );

        OperationalCoverageReport report = evaluateUseCase.execute(query);

        assertThat(report.status()).isEqualTo(OperationalCoverageStatus.NO_CONFIGURADA);
        assertThat(report.statusMessage()).contains("Cobertura no configurada");
        assertThat(report.summary().requirementsCount()).isZero();
        assertThat(report.summary().coveragePercentage()).isNull();
        assertThat(report.items()).isEmpty();
    }

    @Test
    @DisplayName("Evaluación de cobertura operativa contra borrador: cálculo por intervalos con déficit y tramos cubiertos")
    void evaluateCoverageAgainstDraftWithPartialDeficit() {
        // Requisito: Lunes de 08:00 a 16:00, mínimo 2 personas en puesto POS-A
        createUseCase.execute(new CreateStaffingRequirementUseCase.CreateStaffingRequirementCommand(
                orgA, siteA, weekStart, weekStart, posA,
                LocalTime.of(8, 0), LocalTime.of(16, 0), 2, userAdminA
        ));

        // Crear schedule y borrador en orgA
        UUID scheduleId = UUID.randomUUID();
        UUID draftId = UUID.randomUUID();

        jdbcTemplate.update("INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, NULL, SYSUTCDATETIME(), SYSUTCDATETIME());", scheduleId, orgA, siteA, weekStart);

        jdbcTemplate.update("INSERT INTO schedule_drafts (id, organization_id, schedule_id, base_publication_id, status, created_by_user_id, lock_version) " +
                "VALUES (?, ?, ?, NULL, 'BORRADOR', ?, 0);", draftId, orgA, scheduleId, userAdminA);

        // Turno 1: Emp1 de 08:00 a 16:00 local (13:00 a 21:00 UTC en America/Bogota UTC-5)
        Instant emp1Start = weekStart.atTime(8, 0).atZone(zoneBogota).toInstant();
        Instant emp1End = weekStart.atTime(16, 0).atZone(zoneBogota).toInstant();

        jdbcTemplate.update("INSERT INTO draft_assignments (id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?);", UUID.randomUUID(), orgA, scheduleId, draftId, emp1A, posA,
                java.time.OffsetDateTime.ofInstant(emp1Start, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(emp1End, java.time.ZoneOffset.UTC));

        // Turno 2: Emp2 de 12:00 a 16:00 local (17:00 a 21:00 UTC)
        Instant emp2Start = weekStart.atTime(12, 0).atZone(zoneBogota).toInstant();
        Instant emp2End = weekStart.atTime(16, 0).atZone(zoneBogota).toInstant();

        jdbcTemplate.update("INSERT INTO draft_assignments (id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?);", UUID.randomUUID(), orgA, scheduleId, draftId, emp2A, posA,
                java.time.OffsetDateTime.ofInstant(emp2Start, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(emp2End, java.time.ZoneOffset.UTC));

        // Evaluar cobertura
        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        orgA, siteA, weekStart, CoverageSource.DRAFT, draftId, null, null, zoneBogota
                );

        OperationalCoverageReport report = evaluateUseCase.execute(query);

        assertThat(report.status()).isEqualTo(OperationalCoverageStatus.CONFIGURADA);
        assertThat(report.source()).isEqualTo(CoverageSource.DRAFT);
        assertThat(report.sourceIdentifier()).isEqualTo(draftId);
        assertThat(report.items()).hasSize(1);

        RequirementCoverageResult item = report.items().getFirst();
        assertThat(item.status()).isEqualTo(CoverageStatus.DEFICIT);
        assertThat(item.totalSeconds()).isEqualTo(8L * 3600); // 8 horas requeridas
        assertThat(item.coveredSeconds()).isEqualTo(4L * 3600);  // 4 horas cubiertas con 2 personas (12:00 a 16:00)
        assertThat(item.deficitSeconds()).isEqualTo(4L * 3600);  // 4 horas en déficit (08:00 a 12:00)
        assertThat(item.coveragePercentage()).isEqualTo(50.0);

        // Segmentos
        List<CoverageSegment> segments = item.segments();
        assertThat(segments).hasSize(2);

        // Tramo 1: 08:00 a 12:00 -> DEFICIT (1 empleado presente, requeridos 2)
        CoverageSegment seg1 = segments.get(0);
        assertThat(seg1.localStartTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(seg1.localEndTime()).isEqualTo(LocalTime.of(12, 0));
        assertThat(seg1.status()).isEqualTo(CoverageStatus.DEFICIT);
        assertThat(seg1.plannedCount()).isEqualTo(1);
        assertThat(seg1.requiredCount()).isEqualTo(2);
        assertThat(seg1.deficit()).isEqualTo(1);
        assertThat(seg1.employeeNames()).containsExactly("Carlos Gómez");

        // Tramo 2: 12:00 a 16:00 -> CUBIERTO (2 empleados presentes, requeridos 2)
        CoverageSegment seg2 = segments.get(1);
        assertThat(seg2.localStartTime()).isEqualTo(LocalTime.of(12, 0));
        assertThat(seg2.localEndTime()).isEqualTo(LocalTime.of(16, 0));
        assertThat(seg2.status()).isEqualTo(CoverageStatus.CUBIERTO);
        assertThat(seg2.plannedCount()).isEqualTo(2);
        assertThat(seg2.requiredCount()).isEqualTo(2);
        assertThat(seg2.deficit()).isZero();
        assertThat(seg2.employeeNames()).containsExactlyInAnyOrder("Carlos Gómez", "María López");
    }

    @Test
    @DisplayName("Evaluación con draftId de otra semana lanza DraftScheduleMismatchException")
    void evaluateCoverageFailsWhenDraftBelongsToAnotherWeek() {
        // Horario y borrador para weekStart (2026-11-09)
        UUID scheduleId = UUID.randomUUID();
        UUID draftId = UUID.randomUUID();

        jdbcTemplate.update("INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, NULL, SYSUTCDATETIME(), SYSUTCDATETIME());", scheduleId, orgA, siteA, weekStart);

        jdbcTemplate.update("INSERT INTO schedule_drafts (id, organization_id, schedule_id, base_publication_id, status, created_by_user_id, lock_version) " +
                "VALUES (?, ?, ?, NULL, 'BORRADOR', ?, 0);", draftId, orgA, scheduleId, userAdminA);

        // Consulta de cobertura para la semana siguiente (2026-11-16), pasando el borrador de 2026-11-09
        LocalDate nextWeek = weekStart.plusWeeks(1);
        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        orgA, siteA, nextWeek, CoverageSource.DRAFT, draftId, null, null, zoneBogota
                );

        assertThatThrownBy(() -> evaluateUseCase.execute(query))
                .isInstanceOf(DraftScheduleMismatchException.class)
                .hasMessageContaining(draftId.toString())
                .hasMessageContaining(weekStart.toString())
                .hasMessageContaining(nextWeek.toString());
    }

    @Test
    @DisplayName("Evaluación con draftId de otra sede lanza DraftScheduleMismatchException")
    void evaluateCoverageFailsWhenDraftBelongsToAnotherSite() {
        // Crear segunda sede (inactiva) en orgA
        UUID siteA2 = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-A2', 'Sede A2 Inactiva', 0);", siteA2, orgA);

        // Horario y borrador para siteA2 en orgA
        UUID scheduleIdA2 = UUID.randomUUID();
        UUID draftIdA2 = UUID.randomUUID();

        jdbcTemplate.update("INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, NULL, SYSUTCDATETIME(), SYSUTCDATETIME());", scheduleIdA2, orgA, siteA2, weekStart);

        jdbcTemplate.update("INSERT INTO schedule_drafts (id, organization_id, schedule_id, base_publication_id, status, created_by_user_id, lock_version) " +
                "VALUES (?, ?, ?, NULL, 'BORRADOR', ?, 0);", draftIdA2, orgA, scheduleIdA2, userAdminA);

        // Consulta de cobertura para siteA pasando draftIdA2
        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        orgA, siteA, weekStart, CoverageSource.DRAFT, draftIdA2, null, null, zoneBogota
                );

        assertThatThrownBy(() -> evaluateUseCase.execute(query))
                .isInstanceOf(DraftScheduleMismatchException.class)
                .hasMessageContaining("sede");
    }

    @Test
    @DisplayName("Evaluación con draftId de borrador cerrado lanza DraftNotEditableException")
    void evaluateCoverageFailsWhenDraftIsClosed() {
        // Horario y borrador en estado DESCARTADO
        UUID scheduleId = UUID.randomUUID();
        UUID closedDraftId = UUID.randomUUID();

        jdbcTemplate.update("INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, NULL, SYSUTCDATETIME(), SYSUTCDATETIME());", scheduleId, orgA, siteA, weekStart);

        jdbcTemplate.update("INSERT INTO schedule_drafts (id, organization_id, schedule_id, base_publication_id, status, created_by_user_id, lock_version) " +
                "VALUES (?, ?, ?, NULL, 'DESCARTADO', ?, 0);", closedDraftId, orgA, scheduleId, userAdminA);

        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        orgA, siteA, weekStart, CoverageSource.DRAFT, closedDraftId, null, null, zoneBogota
                );

        assertThatThrownBy(() -> evaluateUseCase.execute(query))
                .isInstanceOf(DraftNotEditableException.class)
                .hasMessageContaining("DESCARTADO");
    }
}
