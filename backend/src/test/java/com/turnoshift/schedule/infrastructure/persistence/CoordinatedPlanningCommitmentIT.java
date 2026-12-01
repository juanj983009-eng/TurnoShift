package com.turnoshift.schedule.infrastructure.persistence;

import com.turnoshift.schedule.application.AddDraftAssignmentUseCase;
import com.turnoshift.schedule.application.CreateScheduleDraftUseCase;
import com.turnoshift.schedule.application.GetMyWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.GetWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.MyWeeklyScheduleView;
import com.turnoshift.schedule.application.PublishScheduleCommand;
import com.turnoshift.schedule.application.PublishScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.application.ValidateScheduleDraftUseCase;
import com.turnoshift.schedule.application.WeeklyScheduleStateView;
import com.turnoshift.schedule.domain.Assignment;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PlanningChangeSet;
import com.turnoshift.schedule.domain.PlanningChangeType;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedAssignmentRef;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.EmptyScheduleConfirmationRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningOperationBusyException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.team.application.DeactivateEmployeeUseCase;
import com.turnoshift.team.application.UpdateEmployeeUseCase;
import com.turnoshift.team.domain.DeactivationPreview;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.unavailability.application.CreateUnavailabilityUseCase;
import com.turnoshift.unavailability.domain.EmployeeUnavailability;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@DisplayName("IT: Integración Coordinada Planificación (I3.1-c) y Módulos I2")
class CoordinatedPlanningCommitmentIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    @DynamicPropertySource
    static void configurarDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL_SERVER::getJdbcUrl);
        registry.add("spring.datasource.username", SQL_SERVER::getUsername);
        registry.add("spring.datasource.password", SQL_SERVER::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
    }

    private static final ZoneId ORG_ZONE = ZoneId.of("America/Bogota");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ScheduleRepository scheduleRepository;

    @Autowired
    private ScheduleDraftRepository draftRepository;

    @Autowired
    private SchedulePublicationRepository publicationRepository;

    @Autowired
    private CreateScheduleDraftUseCase createScheduleDraftUseCase;

    @Autowired
    private PublishScheduleDraftUseCase publishScheduleDraftUseCase;

    @Autowired
    private ValidateScheduleDraftUseCase validateScheduleDraftUseCase;

    @Autowired
    private AddDraftAssignmentUseCase addDraftAssignmentUseCase;

    @Autowired
    private GetWeeklyScheduleUseCase getWeeklyScheduleUseCase;

    @Autowired
    private GetMyWeeklyScheduleUseCase getMyWeeklyScheduleUseCase;

    @Autowired
    private DeactivateEmployeeUseCase deactivateEmployeeUseCase;

    @Autowired
    private UpdateEmployeeUseCase updateEmployeeUseCase;

    @Autowired
    private CreateUnavailabilityUseCase createUnavailabilityUseCase;

    @Autowired
    private PlanningOperationalLockPort planningOperationalLockPort;

    @Autowired
    private PublishedAssignmentCommitmentQueryPort commitmentQueryPort;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private record OrgFixture(
            UUID orgId,
            UUID siteId,
            UUID userId,
            UUID policyId,
            UUID employeeId,
            UUID secondaryEmployeeId,
            UUID positionId,
            UUID secondaryPositionId
    ) {}

    private OrgFixture createOrgFixture(String codeSuffix) {
        UUID orgId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID policyId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        UUID secondaryEmployeeId = UUID.randomUUID();
        UUID positionId = UUID.randomUUID();
        UUID secondaryPositionId = UUID.randomUUID();

        // 1. Organización
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, ?, 'ACTIVA', 'America/Bogota', 20, 1);
                """, orgId, "ORG-" + codeSuffix, "Org " + codeSuffix);

        // 2. Usuario Administrador
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, ?, 'ADMINISTRADOR', NULL);
                """, userId, orgId, "admin-" + codeSuffix + "@test.com", "admin-" + codeSuffix + "@test.com", "Admin " + codeSuffix);

        // 3. Política operativa (descanso mín 660 min = 11h, límite semanal 2400 min = 40h)
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica inicial', SYSUTCDATETIME());
                """, policyId, orgId, userId);
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        // 4. Sede
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, ?, 1);
                """, siteId, orgId, "SITE-" + codeSuffix, "Sede " + codeSuffix);

        // 5. Puestos
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Cajero', 1);
                """, positionId, orgId, "POS-CAJ-" + codeSuffix);

        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Supervisor', 1);
                """, secondaryPositionId, orgId, "POS-SUP-" + codeSuffix);

        // 6. Colaboradores
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Juan Pérez', ?, ?, 1);
                """, employeeId, orgId, "EMP-1-" + codeSuffix, positionId, siteId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'María Gómez', ?, ?, 1);
                """, secondaryEmployeeId, orgId, "EMP-2-" + codeSuffix, secondaryPositionId, siteId);

        return new OrgFixture(orgId, siteId, userId, policyId, employeeId, secondaryEmployeeId, positionId, secondaryPositionId);
    }

    private byte[] dummyFingerprint() throws Exception {
        return MessageDigest.getInstance("SHA-256").digest("dummy-fp".getBytes(StandardCharsets.UTF_8));
    }

    private SchedulePublication publishSingleShiftDirect(
            OrgFixture fix,
            LocalDate weekStart,
            Instant shiftStart,
            Instant shiftEnd
    ) throws Exception {
        Schedule schedule = scheduleRepository.findBySiteAndWeek(fix.orgId(), fix.siteId(), weekStart)
                .orElseGet(() -> scheduleRepository.createSchedule(Schedule.initial(fix.orgId(), fix.siteId(), weekStart)));

        ScheduleDraft draft = draftRepository.createDraft(
                ScheduleDraft.initial(fix.orgId(), schedule.id(), fix.userId(), List.of())
        );

        UUID pubId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID revisionId = UUID.randomUUID();

        PlanningChangeSet changeSet = new PlanningChangeSet(
                changeSetId, fix.orgId(), schedule.id(), PlanningChangeType.PUBLICACION_BORRADOR,
                fix.userId(), fix.policyId(), draft.id(), "Publicación inicial", false,
                dummyFingerprint(), 1, UUID.randomUUID(), Instant.now()
        );

        Assignment assignment = new Assignment(assignmentId, fix.orgId(), schedule.id(), Instant.now());
        AssignmentRevision revision = new AssignmentRevision(
                revisionId, fix.orgId(), schedule.id(), assignmentId, 1,
                fix.employeeId(), fix.positionId(), ShiftInterval.of(shiftStart, shiftEnd),
                "Juan Pérez", "Cajero", fix.userId(), Instant.now()
        );

        PublishedAssignmentRef pubRef = new PublishedAssignmentRef(assignmentId, revisionId);

        SchedulePublication pub = new SchedulePublication(
                pubId, fix.orgId(), schedule.id(), 1, null, fix.policyId(),
                ORG_ZONE, PublicationOrigin.INICIAL, changeSetId, Instant.now(), List.of(pubRef)
        );

        return publicationRepository.createPublicationAtomic(
                pub, changeSet, List.of(), List.of(assignment), List.of(revision), List.of(pubRef),
                draft.lockVersion(), schedule.lockVersion()
        );
    }

    // =========================================================================
    // a) Borrador vacío sobre semana publicada y detección de borrador obsoleto (RN-030)
    // =========================================================================

    @Test
    @DisplayName("a) Borrador vacío sobre semana publicada conserva basePublicationId y detecta obsolescencia RN-030")
    void testBorradorVacioYDeteccionBorradorObsoletoRN030() throws Exception {
        OrgFixture fix = createOrgFixture("RN030");
        LocalDate weekStart = LocalDate.of(2026, 11, 2); // Lunes
        Instant shiftStart = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(8)).toInstant();
        Instant shiftEnd = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(16)).toInstant();

        // 1. Publicar versión inicial (P1)
        SchedulePublication p1 = publishSingleShiftDirect(fix, weekStart, shiftStart, shiftEnd);
        Schedule schedule = scheduleRepository.findById(fix.orgId(), p1.scheduleId()).orElseThrow();
        assertThat(schedule.isPublished()).isTrue();
        assertThat(schedule.currentPublicationId()).isEqualTo(p1.id());

        // 2. Crear borrador con initializeFromCurrentPublication = false (Borrador vacío pero ligado a P1)
        ScheduleDraftView draftVacio = createScheduleDraftUseCase.execute(
                fix.orgId(), fix.siteId(), fix.userId(), weekStart, false
        );
        assertThat(draftVacio.assignments()).isEmpty();
        assertThat(draftVacio.basePublicationId()).isEqualTo(p1.id());
        assertThat(draftVacio.isOutdated()).isFalse();

        // 3. Simular que concurrencia publica una revisión intermedia P2 (por ejemplo, vía intercambio aprobado)
        UUID p2Id = UUID.randomUUID();
        UUID cs2Id = UUID.randomUUID();
        PlanningChangeSet cs2 = new PlanningChangeSet(
                cs2Id, fix.orgId(), schedule.id(), PlanningChangeType.APROBACION_INTERCAMBIO,
                fix.userId(), fix.policyId(), null, "Intercambio concurrente aprobado", false,
                dummyFingerprint(), 1, UUID.randomUUID(), Instant.now()
        );
        SchedulePublication p2 = new SchedulePublication(
                p2Id, fix.orgId(), schedule.id(), 2, p1.id(), fix.policyId(),
                ORG_ZONE, PublicationOrigin.INTERCAMBIO, cs2Id, Instant.now(), List.of()
        );
        publicationRepository.createPublicationAtomic(
                p2, cs2, List.of(), List.of(), List.of(), List.of(),
                0L, schedule.lockVersion()
        );

        // 4. Intentar publicar el borrador vacío creado sobre P1 -> Debe rechazar por RN-030 (obsoleto)
        ScheduleValidationResult valResult = validateScheduleDraftUseCase.execute(fix.orgId(), draftVacio.id());
        PublishScheduleCommand cmdObsoleto = new PublishScheduleCommand(
                fix.orgId(),
                draftVacio.id(),
                fix.userId(),
                draftVacio.lockVersion(),
                valResult.validationFingerprintHex(),
                true,
                Set.of(),
                "Motivo de intento",
                UUID.randomUUID()
        );

        assertThatThrownBy(() -> publishScheduleDraftUseCase.execute(cmdObsoleto))
                .isInstanceOf(DraftOutdatedException.class)
                .hasMessageContaining("RN-030");

        // 5. Crear ahora un nuevo borrador vacío sobre la versión vigente P2
        // Descartar el borrador obsoleto para permitir crear uno nuevo
        draftRepository.updateDraftStatus(fix.orgId(), draftVacio.id(), DraftStatus.DESCARTADO, null, draftVacio.lockVersion());

        ScheduleDraftView draftVacioActual = createScheduleDraftUseCase.execute(
                fix.orgId(), fix.siteId(), fix.userId(), weekStart, false
        );
        assertThat(draftVacioActual.basePublicationId()).isEqualTo(p2Id);

        // Intentar publicar sin confirmEmptySchedule = true -> DEC-03 debe rechazar
        ScheduleValidationResult valResult2 = validateScheduleDraftUseCase.execute(fix.orgId(), draftVacioActual.id());
        PublishScheduleCommand cmdSinConfirmar = new PublishScheduleCommand(
                fix.orgId(),
                draftVacioActual.id(),
                fix.userId(),
                draftVacioActual.lockVersion(),
                valResult2.validationFingerprintHex(),
                false, // no confirmEmptySchedule
                Set.of(),
                null,
                UUID.randomUUID()
        );

        assertThatThrownBy(() -> publishScheduleDraftUseCase.execute(cmdSinConfirmar))
                .isInstanceOf(EmptyScheduleConfirmationRequiredException.class);

        // Publicar con confirmEmptySchedule = true y motivo -> Éxito, crea publicación vacía válida
        PublishScheduleCommand cmdConfirmado = new PublishScheduleCommand(
                fix.orgId(),
                draftVacioActual.id(),
                fix.userId(),
                draftVacioActual.lockVersion(),
                valResult2.validationFingerprintHex(),
                true, // confirmEmptySchedule
                Set.of(),
                "Cierre temporal autorizado por gerencia",
                UUID.randomUUID()
        );

        SchedulePublication pubVaciaResult = publishScheduleDraftUseCase.execute(cmdConfirmado);
        assertThat(pubVaciaResult.assignments()).isEmpty();
        assertThat(pubVaciaResult.publicationNumber()).isEqualTo(3);
        assertThat(pubVaciaResult.previousPublicationId()).isEqualTo(p2Id);

        Schedule scheduleActualizado = scheduleRepository.findById(fix.orgId(), schedule.id()).orElseThrow();
        assertThat(scheduleActualizado.currentPublicationId()).isEqualTo(pubVaciaResult.id());
    }

    // =========================================================================
    // b) Turno nocturno en frontera entre dos semanas
    // =========================================================================

    @Test
    @DisplayName("b) Turno nocturno en frontera: aislado en vista de semana según PROP-I3-01/02 y visible en solapamiento")
    void testTurnoNocturnoEnFronteraEntreDosSemanas() throws Exception {
        OrgFixture fix = createOrgFixture("FRONTERA");
        // Semana 1: 2026-11-02 (Lunes) a 2026-11-08 (Domingo)
        LocalDate week1Start = LocalDate.of(2026, 11, 2);
        // Semana 2: 2026-11-09 (Lunes) a 2026-11-15 (Domingo)
        LocalDate week2Start = LocalDate.of(2026, 11, 9);

        // Turno nocturno de Domingo noche: Inicia Domingo 2026-11-08 22:00 Bogota, finaliza Lunes 2026-11-09 06:00 Bogota
        Instant nightShiftStart = LocalDate.of(2026, 11, 8).atTime(22, 0).atZone(ORG_ZONE).toInstant();
        Instant nightShiftEnd = LocalDate.of(2026, 11, 9).atTime(6, 0).atZone(ORG_ZONE).toInstant();

        // 1. Publicar Semana 1 con el turno nocturno de domingo
        SchedulePublication pubW1 = publishSingleShiftDirect(fix, week1Start, nightShiftStart, nightShiftEnd);

        // 2. Comprobar que findPublishedShiftsByPublicationId de Semana 1 devuelve el turno nocturno
        List<PublishedShiftRecord> shiftsW1 = publicationRepository.findPublishedShiftsByPublicationId(fix.orgId(), pubW1.id());
        assertThat(shiftsW1).hasSize(1);
        assertThat(shiftsW1.get(0).interval().startsAt()).isEqualTo(nightShiftStart);
        assertThat(shiftsW1.get(0).interval().endsAt()).isEqualTo(nightShiftEnd);

        // 3. Crear horario para Semana 2
        Schedule scheduleW2 = scheduleRepository.createSchedule(Schedule.initial(fix.orgId(), fix.siteId(), week2Start));

        // 4. Consulta integral de Semana 2 (GetWeeklyScheduleUseCase):
        // NO debe contener el turno nocturno de la semana anterior porque pertenece a la publicación de la Semana 1
        WeeklyScheduleStateView stateW2 = getWeeklyScheduleUseCase.execute(fix.orgId(), fix.siteId(), week2Start);
        assertThat(stateW2.publishedShifts()).isEmpty();

        // 5. Consulta personal del colaborador en Semana 1 y Semana 2 (GetMyWeeklyScheduleUseCase)
        // Semana 1: contiene el turno nocturno asignado
        MyWeeklyScheduleView myScheduleW1 = getMyWeeklyScheduleUseCase.execute(
                fix.orgId(), fix.userId(), fix.employeeId(), week1Start
        );
        assertThat(myScheduleW1.shifts()).hasSize(1);
        assertThat(myScheduleW1.shifts().get(0).startsAt()).isEqualTo(nightShiftStart);

        // Semana 2: todavía sin publicar, no debe incluir el turno nocturno de la semana 1
        MyWeeklyScheduleView myScheduleW2 = getMyWeeklyScheduleUseCase.execute(
                fix.orgId(), fix.userId(), fix.employeeId(), week2Start
        );
        assertThat(myScheduleW2.shifts()).isEmpty();

        // 6. Validación de frontera: findFuturePublishedAssignmentsOverlapping para Semana 2
        // Debe capturar el turno nocturno de la semana anterior para verificar descansos o solapamientos
        Instant mondayW2Start = week2Start.atStartOfDay(ORG_ZONE).toInstant();
        List<PublishedShiftRecord> overlapping = commitmentQueryPort.findFuturePublishedAssignmentsOverlapping(
                fix.orgId(), fix.employeeId(), mondayW2Start, mondayW2Start.plus(Duration.ofHours(12))
        );
        assertThat(overlapping).hasSize(1);
        assertThat(overlapping.get(0).interval().startsAt()).isEqualTo(nightShiftStart);
    }

    // =========================================================================
    // c) Publicación concurrente vs mutación I2 que la invalidaría
    // =========================================================================

    @Test
    @DisplayName("c) Mutaciones de I2 (desactivación, cambio de puesto, indisponibilidad) bloqueadas por turnos publicados futuros")
    void testPublicacionConcurrenteVsMutacionI2() throws Exception {
        OrgFixture fix = createOrgFixture("MUT-I2");
        LocalDate weekStart = LocalDate.now(ORG_ZONE).plusDays(7);
        // Asegurar que sea lunes
        weekStart = weekStart.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.MONDAY));

        Instant shiftStart = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(8)).toInstant();
        Instant shiftEnd = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(16)).toInstant();

        // Publicar turno futuro para Juan Pérez
        publishSingleShiftDirect(fix, weekStart, shiftStart, shiftEnd);

        // --- Verificación 1: Desactivación de Colaborador ---
        // Preview informa canDeactivate = false y contiene blockers
        DeactivationPreview preview = deactivateEmployeeUseCase.preview(fix.orgId(), fix.employeeId());
        assertThat(preview.canDeactivate()).isFalse();
        assertThat(preview.blockers()).hasSize(1);

        // Execute lanza PublishedAssignmentConflictException
        assertThatThrownBy(() -> deactivateEmployeeUseCase.execute(fix.orgId(), fix.employeeId(), 0L))
                .isInstanceOf(PublishedAssignmentConflictException.class)
                .hasMessageContaining("turnos publicados vigentes");

        // --- Verificación 2: Modificación de Puesto del Colaborador ---
        // Cambiar nombre únicamente es permitido
        Employee empUpdated = updateEmployeeUseCase.execute(fix.orgId(), fix.employeeId(), "Juan Pérez Actualizado", null, 0L);
        assertThat(empUpdated.displayName()).isEqualTo("Juan Pérez Actualizado");

        // Cambiar posición teniendo turnos futuros con la posición anterior está bloqueado
        long lockVer = empUpdated.lockVersion();
        assertThatThrownBy(() -> updateEmployeeUseCase.execute(
                fix.orgId(), fix.employeeId(), null, fix.secondaryPositionId(), lockVer
        ))
                .isInstanceOf(PublishedAssignmentConflictException.class)
                .hasMessageContaining("turnos publicados vigentes");

        // --- Verificación 3: Registro de Indisponibilidad que solapa ---
        // Intento de registrar indisponibilidad en la ventana del turno publicado
        assertThatThrownBy(() -> createUnavailabilityUseCase.execute(
                fix.orgId(),
                fix.employeeId(),
                shiftStart.minus(Duration.ofHours(1)),
                shiftEnd.plus(Duration.ofHours(1)),
                UnavailabilityReason.MEDICO,
                "Consulta médica programada",
                fix.userId()
        ))
                .isInstanceOf(PublishedAssignmentConflictException.class)
                .hasMessageContaining("turnos ya publicados");

        // --- Verificación 4: Exclusión mutua de candado exclusivo de planificación (Lock L2) ---
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        AtomicBoolean held = new AtomicBoolean(false);

        Future<?> f1 = executor.submit(() -> {
            transactionTemplate.execute(status -> {
                planningOperationalLockPort.acquirePlanningLock(fix.orgId());
                held.set(true);
                lockAcquired.countDown();
                try {
                    releaseLock.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return null;
            });
        });

        assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(held.get()).isTrue();

        Future<?> f2 = executor.submit(() -> {
            transactionTemplate.execute(status -> {
                planningOperationalLockPort.acquirePlanningLock(fix.orgId(), 300);
                return null;
            });
        });

        assertThatThrownBy(f2::get)
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PlanningOperationBusyException.class);

        releaseLock.countDown();
        f1.get(5, TimeUnit.SECONDS);
        executor.shutdown();
    }

    // =========================================================================
    // d) Conservación de publicaciones históricas y rollback ante fallo
    // =========================================================================

    @Test
    @DisplayName("d) Preservación de publicaciones históricas inmutables y atomicidad con rollback total ante fallo")
    void testConservacionPublicacionesHistoricasYRollbackAnteFallo() throws Exception {
        OrgFixture fix = createOrgFixture("HIST-ROLL");
        LocalDate weekStart = LocalDate.of(2026, 11, 2);

        Instant monStart = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(8)).toInstant();
        Instant monEnd = weekStart.atStartOfDay(ORG_ZONE).plus(Duration.ofHours(16)).toInstant();

        // 1. Crear y publicar Versión 1 (P1) con 1 turno (Lunes)
        Schedule schedule = scheduleRepository.createSchedule(Schedule.initial(fix.orgId(), fix.siteId(), weekStart));
        ScheduleDraft draft1 = draftRepository.createDraft(
                ScheduleDraft.initial(fix.orgId(), schedule.id(), fix.userId(), List.of())
        );

        UUID p1Id = UUID.randomUUID();
        UUID cs1Id = UUID.randomUUID();
        UUID a1Id = UUID.randomUUID();
        UUID r1Id = UUID.randomUUID();

        PlanningChangeSet cs1 = new PlanningChangeSet(
                cs1Id, fix.orgId(), schedule.id(), PlanningChangeType.PUBLICACION_BORRADOR,
                fix.userId(), fix.policyId(), draft1.id(), "Versión 1 oficial", false,
                dummyFingerprint(), 1, UUID.randomUUID(), Instant.now()
        );
        Assignment a1 = new Assignment(a1Id, fix.orgId(), schedule.id(), Instant.now());
        AssignmentRevision r1 = new AssignmentRevision(
                r1Id, fix.orgId(), schedule.id(), a1Id, 1,
                fix.employeeId(), fix.positionId(), ShiftInterval.of(monStart, monEnd),
                "Juan Pérez", "Cajero", fix.userId(), Instant.now()
        );
        PublishedAssignmentRef ref1 = new PublishedAssignmentRef(a1Id, r1Id);
        SchedulePublication p1 = new SchedulePublication(
                p1Id, fix.orgId(), schedule.id(), 1, null, fix.policyId(),
                ORG_ZONE, PublicationOrigin.INICIAL, cs1Id, Instant.now(), List.of(ref1)
        );

        publicationRepository.createPublicationAtomic(
                p1, cs1, List.of(), List.of(a1), List.of(r1), List.of(ref1),
                draft1.lockVersion(), schedule.lockVersion()
        );

        // 2. Crear y publicar Revisión Versión 2 (P2) con 2 turnos (Lunes + Martes)
        Schedule scheduleAfterP1 = scheduleRepository.findById(fix.orgId(), schedule.id()).orElseThrow();
        ScheduleDraft draft2 = draftRepository.createDraft(
                ScheduleDraft.initial(fix.orgId(), schedule.id(), fix.userId(), List.of())
        );

        Instant tueStart = weekStart.plusDays(1).atStartOfDay(ORG_ZONE).plus(Duration.ofHours(8)).toInstant();
        Instant tueEnd = weekStart.plusDays(1).atStartOfDay(ORG_ZONE).plus(Duration.ofHours(16)).toInstant();

        UUID p2Id = UUID.randomUUID();
        UUID cs2Id = UUID.randomUUID();
        UUID a2Id = UUID.randomUUID();
        UUID r2Id = UUID.randomUUID();

        PlanningChangeSet cs2 = new PlanningChangeSet(
                cs2Id, fix.orgId(), schedule.id(), PlanningChangeType.PUBLICACION_BORRADOR,
                fix.userId(), fix.policyId(), draft2.id(), "Versión 2 revisión", false,
                dummyFingerprint(), 2, UUID.randomUUID(), Instant.now()
        );
        Assignment a2 = new Assignment(a2Id, fix.orgId(), schedule.id(), Instant.now());
        AssignmentRevision r2 = new AssignmentRevision(
                r2Id, fix.orgId(), schedule.id(), a2Id, 1,
                fix.secondaryEmployeeId(), fix.secondaryPositionId(), ShiftInterval.of(tueStart, tueEnd),
                "María Gómez", "Supervisor", fix.userId(), Instant.now()
        );
        PublishedAssignmentRef ref2 = new PublishedAssignmentRef(a2Id, r2Id);
        SchedulePublication p2 = new SchedulePublication(
                p2Id, fix.orgId(), schedule.id(), 2, p1Id, fix.policyId(),
                ORG_ZONE, PublicationOrigin.REVISION, cs2Id, Instant.now(), List.of(ref1, ref2)
        );

        publicationRepository.createPublicationAtomic(
                p2, cs2, List.of(), List.of(a2), List.of(r2), List.of(ref1, ref2),
                draft2.lockVersion(), scheduleAfterP1.lockVersion()
        );

        // --- Verificación Histórica: Inmutabilidad de P1 y contenido de P2 ---
        // P1 sigue existiendo y sus turnos son exactamente 1
        List<PublishedShiftRecord> shiftsP1 = publicationRepository.findPublishedShiftsByPublicationId(fix.orgId(), p1Id);
        assertThat(shiftsP1).hasSize(1);
        assertThat(shiftsP1.get(0).employeeNameSnapshot()).isEqualTo("Juan Pérez");

        // P2 contiene 2 turnos
        List<PublishedShiftRecord> shiftsP2 = publicationRepository.findPublishedShiftsByPublicationId(fix.orgId(), p2Id);
        assertThat(shiftsP2).hasSize(2);

        // Registro de publicaciones en BD: ambas existen
        Integer totalPubs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE schedule_id = ?;",
                Integer.class,
                schedule.id()
        );
        assertThat(totalPubs).isEqualTo(2);

        // --- Verificación Rollback: Fallo en transacción no deja estado inconsistente ---
        Schedule scheduleBeforeRollback = scheduleRepository.findById(fix.orgId(), schedule.id()).orElseThrow();
        long lockVersionBefore = scheduleBeforeRollback.lockVersion();

        UUID p3Id = UUID.randomUUID();
        UUID cs3Id = UUID.randomUUID();
        PlanningChangeSet cs3 = new PlanningChangeSet(
                cs3Id, fix.orgId(), schedule.id(), PlanningChangeType.PUBLICACION_BORRADOR,
                fix.userId(), fix.policyId(), UUID.randomUUID(), "Versión 3 que fallará", false,
                dummyFingerprint(), 3, UUID.randomUUID(), Instant.now()
        );
        SchedulePublication p3 = new SchedulePublication(
                p3Id, fix.orgId(), schedule.id(), 3, p2Id, fix.policyId(),
                ORG_ZONE, PublicationOrigin.REVISION, cs3Id, Instant.now(), List.of()
        );

        // Pasamos expectedScheduleLockVersion erróneo (999L) para provocar fallo de concurrencia optimista
        assertThatThrownBy(() -> publicationRepository.createPublicationAtomic(
                p3, cs3, List.of(), List.of(), List.of(), List.of(),
                0L, 999L
        )).isNotNull();

        // Confirmar rollback total: P3 NO se guardó, current_publication_id sigue siendo P2 y lock_version intacto
        Schedule scheduleAfterFailedPub = scheduleRepository.findById(fix.orgId(), schedule.id()).orElseThrow();
        assertThat(scheduleAfterFailedPub.currentPublicationId()).isEqualTo(p2Id);
        assertThat(scheduleAfterFailedPub.lockVersion()).isEqualTo(lockVersionBefore);

        Integer totalPubsAfterFail = jdbc.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE schedule_id = ?;",
                Integer.class,
                schedule.id()
        );
        assertThat(totalPubsAfterFail).isEqualTo(2);

        Integer changeSetsCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM planning_change_sets WHERE id = ?;",
                Integer.class,
                cs3Id
        );
        assertThat(changeSetsCount).isEqualTo(0);
    }
}
