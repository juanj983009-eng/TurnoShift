package com.turnoshift.openshift;

import com.turnoshift.openshift.application.ApplyToOpenShiftUseCase;
import com.turnoshift.openshift.application.ApproveOpenShiftClaimCommand;
import com.turnoshift.openshift.application.ApproveOpenShiftClaimUseCase;
import com.turnoshift.openshift.application.GetOpenShiftClaimsUseCase;
import com.turnoshift.openshift.application.OpenShiftAdjudicationPreviewResult;
import com.turnoshift.openshift.application.OpenShiftAdjudicationResult;
import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.application.PreviewOpenShiftAdjudicationUseCase;
import com.turnoshift.openshift.application.RejectOpenShiftClaimUseCase;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.infrastructure.persistence.JdbcOpenShiftClaimRepository;
import com.turnoshift.openshift.infrastructure.persistence.JdbcOpenShiftRepository;
import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftResponse;
import com.turnoshift.schedule.domain.Assignment;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.PlanningChangeSet;
import com.turnoshift.schedule.domain.PlanningChangeType;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedAssignmentRef;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotentCommand;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@Transactional
@Rollback
@DisplayName("IT: Turnos Abiertos — Idempotencia y Aislamiento Multi-tenant en SQL Server Real")
class OpenShiftIntegrationIT {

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

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BusinessIdempotentOperationExecutor idempotentExecutor;

    @Autowired
    private JdbcOpenShiftRepository openShiftRepository;

    @Autowired
    private JdbcOpenShiftClaimRepository openShiftClaimRepository;

    @Autowired
    private ScheduleRepository scheduleRepository;

    @Autowired
    private ScheduleDraftRepository draftRepository;

    @Autowired
    private SchedulePublicationRepository publicationRepository;

    @Autowired
    private PreviewOpenShiftAdjudicationUseCase previewOpenShiftAdjudicationUseCase;

    @Autowired
    private ApproveOpenShiftClaimUseCase approveOpenShiftClaimUseCase;

    @Autowired
    private RejectOpenShiftClaimUseCase rejectOpenShiftClaimUseCase;

    @Autowired
    private GetOpenShiftClaimsUseCase getOpenShiftClaimsUseCase;

    @Autowired
    private ApplyToOpenShiftUseCase applyToOpenShiftUseCase;

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().build();

    private UUID orgA;
    private UUID siteA;
    private UUID posA;
    private UUID scheduleA;
    private UUID userA;
    private UUID employeeA;

    private UUID orgB;
    private UUID siteB;
    private UUID posB;
    private UUID scheduleB;
    private UUID userB;

    private final Instant now = Instant.parse("2026-11-09T10:00:00Z");
    private final Instant startsAt = Instant.parse("2026-11-10T08:00:00Z");
    private final Instant endsAt = Instant.parse("2026-11-10T16:00:00Z");

    @BeforeEach
    void setUpIsolatedData() {
        orgA = UUID.randomUUID();
        siteA = UUID.randomUUID();
        posA = UUID.randomUUID();
        scheduleA = UUID.randomUUID();
        userA = UUID.randomUUID();
        employeeA = UUID.randomUUID();

        orgB = UUID.randomUUID();
        siteB = UUID.randomUUID();
        posB = UUID.randomUUID();
        scheduleB = UUID.randomUUID();
        userB = UUID.randomUUID();

        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);

        // 1. Organismos aislados
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org A', 'ACTIVA', 'UTC', 10, 1)
                """, orgA, "ORG-A-" + suffix);
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B', 'ACTIVA', 'UTC', 10, 1)
                """, orgB, "ORG-B-" + suffix);

        // 2. Sedes aisladas (tabla sites)
        jdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, created_at, updated_at)
                VALUES (?, ?, 'SEDE-A', 'Sede A', 1, ?, ?)
                """, orgA, siteA, nowOdt, nowOdt);
        jdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, created_at, updated_at)
                VALUES (?, ?, 'SEDE-B', 'Sede B', 1, ?, ?)
                """, orgB, siteB, nowOdt, nowOdt);

        // 3. Puestos de trabajo
        jdbc.update("""
                INSERT INTO positions (organization_id, id, code, name, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, 'ENF-A', 'Enfermería A', 1, 0, ?, ?)
                """, orgA, posA, nowOdt, nowOdt);
        jdbc.update("""
                INSERT INTO positions (organization_id, id, code, name, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, 'ENF-B', 'Enfermería B', 1, 0, ?, ?)
                """, orgB, posB, nowOdt, nowOdt);

        // 4. Horarios semanales
        LocalDate weekStart = LocalDate.parse("2026-11-09");
        jdbc.update("""
                INSERT INTO schedules (organization_id, id, site_id, week_start, current_publication_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, NULL, 0, ?, ?)
                """, orgA, scheduleA, siteA, weekStart, nowOdt, nowOdt);
        jdbc.update("""
                INSERT INTO schedules (organization_id, id, site_id, week_start, current_publication_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, NULL, 0, ?, ?)
                """, orgB, scheduleB, siteB, weekStart, nowOdt, nowOdt);

        // 5. Usuarios supervisores
        jdbc.update("""
                INSERT INTO app_users (organization_id, id, email, normalized_email, display_name, password_hash, role_code)
                VALUES (?, ?, 'supA@test.com', 'supa@test.com', 'Supervisor A', 'hash', 'SUPERVISOR')
                """, orgA, userA);
        jdbc.update("""
                INSERT INTO app_users (organization_id, id, email, normalized_email, display_name, password_hash, role_code)
                VALUES (?, ?, 'supB@test.com', 'supb@test.com', 'Supervisor B', 'hash', 'SUPERVISOR')
                """, orgB, userB);

        // 6. Colaborador en Org A
        jdbc.update("""
                INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, 'EMP-A', 'Carlos Emp A', ?, ?, 1, 0, ?, ?)
                """, orgA, employeeA, posA, siteA, nowOdt, nowOdt);
    }

    @Test
    @DisplayName("Reintento idempotente real: segunda ejecución con misma clave no duplica turnos en SQL Server")
    void idempotentCreation_andReplay_againstRealSqlServer() {
        UUID idempotencyKey = UUID.randomUUID();
        UUID shiftId = UUID.randomUUID();

        TestOpenShiftIdempotentCommand command = new TestOpenShiftIdempotentCommand(
                orgA, userA, idempotencyKey, shiftId, scheduleA, siteA, posA, startsAt, endsAt, "Turno abierto prueba idempotencia"
        );

        // 1. Primera ejecución: crea la oferta y la registra en api_operations
        BusinessIdempotencyResult<OpenShiftResponse> result1 = idempotentExecutor.execute(
                command,
                () -> {
                    OpenShift shiftToInsert = new OpenShift(
                            shiftId, orgA, scheduleA, siteA, posA, startsAt, endsAt,
                            OpenShiftStatus.DISPONIBLE, "Turno abierto prueba idempotencia",
                            userA, 0L, now, now
                    );
                    openShiftRepository.insert(shiftToInsert);
                    return new OpenShiftResponse(
                            shiftId, orgA, scheduleA, siteA, "Sede A", posA, "ENF-A", "Enfermería A",
                            startsAt, endsAt, 480L, OpenShiftStatus.DISPONIBLE, "Turno abierto prueba idempotencia",
                            userA, "Supervisor A", 0L, now, now
                    );
                }
        );

        assertThat(result1).isInstanceOf(BusinessIdempotencyResult.Proceed.class);
        OpenShiftResponse resp1 = ((BusinessIdempotencyResult.Proceed<OpenShiftResponse>) result1).response();
        assertThat(resp1.id()).isEqualTo(shiftId);

        // Verificar persistencia real en open_shifts y api_operations
        Integer countInDb1 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM open_shifts WHERE organization_id = ? AND id = ?",
                Integer.class, orgA, shiftId
        );
        assertThat(countInDb1).isEqualTo(1);

        Integer opsCount1 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM api_operations WHERE organization_id = ? AND idempotency_key = ?",
                Integer.class, orgA, idempotencyKey
        );
        assertThat(opsCount1).isEqualTo(1);

        // 2. Segunda ejecución: reintento exacto con la misma clave y payload
        BusinessIdempotencyResult<OpenShiftResponse> result2 = idempotentExecutor.execute(
                command,
                () -> {
                    // Este supplier NO debe ser invocado
                    throw new AssertionError("El supplier no debe ser invocado en un reintento idempotente exitoso");
                }
        );

        assertThat(result2).isInstanceOf(BusinessIdempotencyResult.Replay.class);
        OpenShiftResponse resp2 = ((BusinessIdempotencyResult.Replay<OpenShiftResponse>) result2).response();
        assertThat(resp2.id()).isEqualTo(shiftId);

        // Verificar que NO se crearon registros duplicados en SQL Server
        Integer countInDb2 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM open_shifts WHERE organization_id = ? AND id = ?",
                Integer.class, orgA, shiftId
        );
        assertThat(countInDb2).isEqualTo(1);

        Integer totalShiftsOrgA = jdbc.queryForObject(
                "SELECT COUNT(*) FROM open_shifts WHERE organization_id = ?",
                Integer.class, orgA
        );
        assertThat(totalShiftsOrgA).isEqualTo(1);
    }

    @Test
    @DisplayName("Aislamiento multi-tenant en SQL Server: repositorio y claves foráneas impiden acceso y referencias cruzadas")
    void organizationIsolation_enforcedInRepositoryAndForeignKeys() {
        UUID shiftIdA = UUID.randomUUID();
        OpenShift shiftA = new OpenShift(
                shiftIdA, orgA, scheduleA, siteA, posA, startsAt, endsAt,
                OpenShiftStatus.DISPONIBLE, "Turno Org A",
                userA, 0L, now, now
        );
        openShiftRepository.insert(shiftA);

        // 1. Aislamiento en consulta por ID: Org B no ve el turno de Org A
        Optional<OpenShiftView> viewFromOrgB = openShiftRepository.findViewById(orgB, shiftIdA);
        assertThat(viewFromOrgB).isEmpty();

        // 2. Aislamiento en consulta de lista: Org B no tiene ofertas en su catálogo
        List<OpenShiftView> listFromOrgB = openShiftRepository.findAllByOrganization(orgB, null);
        assertThat(listFromOrgB).noneMatch(s -> s.id().equals(shiftIdA));

        // 3. Clave foránea multi-tenant en SQL Server: intentar insertar en Org B referenciando el horario de Org A
        // debe ser bloqueado por la BD (fk_open_shifts_schedule)
        UUID maliciousShiftId = UUID.randomUUID();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime startsOdt = java.time.OffsetDateTime.ofInstant(startsAt, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime endsOdt = java.time.OffsetDateTime.ofInstant(endsAt, java.time.ZoneOffset.UTC);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO open_shifts (
                    organization_id, id, schedule_id, site_id, position_id,
                    starts_at, ends_at, status, note, created_by_user_id,
                    lock_version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Cruce prohibido', ?, 0, ?, ?)
                """, orgB, maliciousShiftId, scheduleA, siteB, posB, startsOdt, endsOdt, userB, nowOdt, nowOdt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("IT Bloque 2: Postulación, cancelación y re-postulación en SQL Server real con aislamiento y restricciones")
    void claimLifecycle_andOrganizationIsolation_inRealSqlServer() {
        // 1. Insertamos un turno abierto en Org A
        UUID shiftA = UUID.randomUUID();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, java.time.ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Para cobertura', ?, 0, ?, ?)
                """, orgA, shiftA, scheduleA, siteA, posA, startsAtOdt, endsAtOdt, userA, nowOdt, nowOdt);

        // 2. Insertamos postulación inicial en estado PENDIENTE
        UUID claimId1 = UUID.randomUUID();
        OpenShiftClaim claim1 = new OpenShiftClaim(
                claimId1, orgA, shiftA, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        openShiftClaimRepository.insert(claim1);

        // 3. Verificamos que se persiste en SQL Server
        Optional<OpenShiftClaim> loaded1 = openShiftClaimRepository.findById(orgA, claimId1);
        assertThat(loaded1).isPresent();
        assertThat(loaded1.get().status()).isEqualTo(OpenShiftClaimStatus.PENDIENTE);

        // 4. Intentar insertar una segunda postulación PENDIENTE concurrente debe violar el índice único uix_open_shift_claims_pending
        // y traducirse en OpenShiftClaimConflictException
        UUID duplicateClaimId = UUID.randomUUID();
        OpenShiftClaim duplicatePending = new OpenShiftClaim(
                duplicateClaimId, orgA, shiftA, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        assertThatThrownBy(() -> openShiftClaimRepository.insert(duplicatePending))
                .isInstanceOf(OpenShiftClaimConflictException.class);

        // 5. Cancelamos la primera postulación (PENDIENTE -> CANCELADA)
        OpenShiftClaim cancelled = claim1.cancel("Imprevisto", now);
        openShiftClaimRepository.update(cancelled);

        Optional<OpenShiftClaim> loadedCancelled = openShiftClaimRepository.findById(orgA, claimId1);
        assertThat(loadedCancelled).isPresent();
        assertThat(loadedCancelled.get().status()).isEqualTo(OpenShiftClaimStatus.CANCELADA);
        assertThat(loadedCancelled.get().cancellationReason()).isEqualTo("Imprevisto");

        // 6. Ahora que la anterior está CANCELADA, se permite insertar una nueva postulación PENDIENTE
        UUID claimId2 = UUID.randomUUID();
        OpenShiftClaim claim2 = new OpenShiftClaim(
                claimId2, orgA, shiftA, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        openShiftClaimRepository.insert(claim2);

        Optional<OpenShiftClaim> loaded2 = openShiftClaimRepository.findById(orgA, claimId2);
        assertThat(loaded2).isPresent();
        assertThat(loaded2.get().status()).isEqualTo(OpenShiftClaimStatus.PENDIENTE);

        // 7. Aislamiento multi-tenant: Org B no puede ver la postulación de Org A
        assertThat(openShiftClaimRepository.findById(orgB, claimId2)).isEmpty();
        assertThat(openShiftClaimRepository.findClaimsByEmployee(orgB, employeeA)).isEmpty();

        // 8. Integridad referencial: intentar crear una postulación en Org B referenciando turno de Org A es rechazada por fk compuesta
        UUID crossOrgClaimId = UUID.randomUUID();
        OpenShiftClaim crossOrgClaim = new OpenShiftClaim(
                crossOrgClaimId, orgB, shiftA, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        assertThatThrownBy(() -> openShiftClaimRepository.insert(crossOrgClaim))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("IT Concurrencia real SQL Server: Choque del índice único uix_open_shift_claims_pending se traduce a OpenShiftClaimConflictException")
    void concurrentApplication_collisionTranslatesToConflictException() {
        UUID shiftId = UUID.randomUUID();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, java.time.ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Para concurrencia', ?, 0, ?, ?)
                """, orgA, shiftId, scheduleA, siteA, posA, startsAtOdt, endsAtOdt, userA, nowOdt, nowOdt);

        UUID claimId1 = UUID.randomUUID();
        OpenShiftClaim claim1 = new OpenShiftClaim(
                claimId1, orgA, shiftId, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        openShiftClaimRepository.insert(claim1);

        // Segundo intento de postulación pendiente concurrente para el mismo empleado y turno
        UUID claimId2 = UUID.randomUUID();
        OpenShiftClaim claim2 = new OpenShiftClaim(
                claimId2, orgA, shiftId, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );

        // Debe lanzar OpenShiftClaimConflictException directamente desde el repositorio
        assertThatThrownBy(() -> openShiftClaimRepository.insert(claim2))
                .isInstanceOf(OpenShiftClaimConflictException.class)
                .hasMessageContaining("Ya existe una postulación pendiente para este turno.");
    }

    @Test
    @DisplayName("IT Bloque 2: Comprobación secuencial de bloqueo optimista en updateStatusWithOptimisticLock (no simultánea)")
    void concurrentCancellation_optimisticLockingInRealSqlServer() {
        UUID shiftId = UUID.randomUUID();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, java.time.ZoneOffset.UTC);
        java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, java.time.ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Para cancel concurrente', ?, 0, ?, ?)
                """, orgA, shiftId, scheduleA, siteA, posA, startsAtOdt, endsAtOdt, userA, nowOdt, nowOdt);

        UUID claimId = UUID.randomUUID();
        OpenShiftClaim claim = new OpenShiftClaim(
                claimId, orgA, shiftId, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        openShiftClaimRepository.insert(claim);

        // Primera cancelación con version 0: debe tener éxito (1 fila modificada)
        boolean firstWinner = openShiftClaimRepository.updateStatusWithOptimisticLock(
                orgA, claimId, OpenShiftClaimStatus.PENDIENTE, OpenShiftClaimStatus.CANCELADA,
                "Cancelación 1", null, null, 0L, now
        );
        assertThat(firstWinner).isTrue();

        // Segunda cancelación secuencial con version 0 (o cuando ya no está PENDIENTE): debe devolver false (0 filas modificadas)
        boolean secondLoser = openShiftClaimRepository.updateStatusWithOptimisticLock(
                orgA, claimId, OpenShiftClaimStatus.PENDIENTE, OpenShiftClaimStatus.CANCELADA,
                "Cancelación 2", null, null, 0L, now
        );
        assertThat(secondLoser).isFalse();

        // Verificar estado final y lock_version incrementado a 1 en SQL Server
        OpenShiftClaim finalClaim = openShiftClaimRepository.findById(orgA, claimId).orElseThrow();
        assertThat(finalClaim.status()).isEqualTo(OpenShiftClaimStatus.CANCELADA);
        assertThat(finalClaim.lockVersion()).isEqualTo(1L);
        assertThat(finalClaim.cancellationReason()).isEqualTo("Cancelación 1");
    }

    @Test
    @DisplayName("IT Bloque 3: Flujo completo de adjudicación supervisada en SQL Server: previsualización, nueva publicación inmutable y descarte de competidoras")
    void adjudicationEndToEnd_createsImmutablePublicationAndUpdatesOpenShiftAndClaims_inRealSqlServer() {
        // 1. Configurar política operativa activa en Org A
        UUID policyIdA = UUID.randomUUID();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 720, 2880, SYSUTCDATETIME(), ?, 'Politica inicial Org A', SYSUTCDATETIME())
                """, policyIdA, orgA, userA);
        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyIdA, orgA);

        // 2. Crear segundo colaborador elegible en Org A
        UUID employeeA2 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                VALUES (?, ?, 'EMP-A2', 'María Emp A2', ?, ?, 1, 0, ?, ?)
                """, orgA, employeeA2, posA, siteA, nowOdt, nowOdt);

        // 3. Crear publicación inicial oficial (P1) para la semana
        LocalDate weekStart = LocalDate.parse("2026-11-09");
        SchedulePublication p1 = publishInitialSingleShift(
                orgA, siteA, scheduleA, userA, policyIdA,
                employeeA, posA, weekStart,
                Instant.parse("2026-11-09T08:00:00Z"), Instant.parse("2026-11-09T16:00:00Z")
        );
        assertThat(p1.publicationNumber()).isEqualTo(1);
        assertThat(p1.origin()).isEqualTo(PublicationOrigin.INICIAL);

        // 4. Crear turno abierto en estado DISPONIBLE para el martes 10
        UUID shiftId = UUID.randomUUID();
        java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC);
        java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Turno abierto para adjudicación', ?, 0, ?, ?)
                """, orgA, shiftId, scheduleA, siteA, posA, startsAtOdt, endsAtOdt, userA, nowOdt, nowOdt);

        // 5. Registrar dos postulaciones PENDIENTES
        UUID claimId1 = UUID.randomUUID();
        OpenShiftClaim claim1 = new OpenShiftClaim(
                claimId1, orgA, shiftId, employeeA, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now, now
        );
        openShiftClaimRepository.insert(claim1);

        UUID claimId2 = UUID.randomUUID();
        OpenShiftClaim claim2 = new OpenShiftClaim(
                claimId2, orgA, shiftId, employeeA2, OpenShiftClaimStatus.PENDIENTE,
                null, null, null, 0L, now.plusSeconds(10), now.plusSeconds(10)
        );
        openShiftClaimRepository.insert(claim2);

        // 6. Previsualizar la adjudicación del postulante 1
        OpenShiftAdjudicationPreviewResult preview = previewOpenShiftAdjudicationUseCase.execute(
                orgA, userA, "SUPERVISOR", claimId1, 0L
        );
        assertThat(preview.canProceed()).isTrue();
        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.validationFingerprint()).isNotBlank();

        // 7. Aprobar la adjudicación de claimId1
        UUID idemKey = UUID.randomUUID();
        ApproveOpenShiftClaimCommand cmd = new ApproveOpenShiftClaimCommand(
                orgA, userA, "SUPERVISOR", claimId1, 0L,
                preview.validationFingerprint(), "Aprobado para cobertura de turno",
                Set.of(), idemKey
        );
        OpenShiftAdjudicationResult result = approveOpenShiftClaimUseCase.execute(cmd);

        assertThat(result.claimStatus()).isEqualTo(OpenShiftClaimStatus.APROBADA);
        assertThat(result.shiftStatus()).isEqualTo(OpenShiftStatus.ADJUDICADO);
        assertThat(result.publicationNumber()).isEqualTo(2);

        // 8. Verificaciones directas en SQL Server
        // A) Publicación número 2 con origen TURNO_ABIERTO y referencia a publicación 1
        Integer pub2Count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE organization_id = ? AND publication_number = 2 AND origin = 'TURNO_ABIERTO' AND previous_publication_id = ?",
                Integer.class, orgA, p1.id()
        );
        assertThat(pub2Count).isEqualTo(1);

        // B) Publicación número 1 se conserva inalterada (inmutabilidad)
        Integer pub1Count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE organization_id = ? AND publication_number = 1 AND origin = 'INICIAL'",
                Integer.class, orgA
        );
        assertThat(pub1Count).isEqualTo(1);

        // C) Conjunto de cambios registrado con tipo ADJUDICACION_TURNO_ABIERTO
        Integer changeSetCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM planning_change_sets WHERE organization_id = ? AND id = ? AND change_type = 'ADJUDICACION_TURNO_ABIERTO'",
                Integer.class, orgA, result.changeSetId()
        );
        assertThat(changeSetCount).isEqualTo(1);

        // D) El turno abierto se actualizó a ADJUDICADO
        String shiftStatus = jdbc.queryForObject(
                "SELECT status FROM open_shifts WHERE organization_id = ? AND id = ?",
                String.class, orgA, shiftId
        );
        assertThat(shiftStatus).isEqualTo("ADJUDICADO");

        // E) La postulación ganadora pasa a APROBADA con su change_set_id
        OpenShiftClaim winningClaim = openShiftClaimRepository.findById(orgA, claimId1).orElseThrow();
        assertThat(winningClaim.status()).isEqualTo(OpenShiftClaimStatus.APROBADA);
        assertThat(winningClaim.appliedChangeSetId()).isEqualTo(result.changeSetId());

        // F) La postulación competidora pasa automáticamente a DESCARTADA
        OpenShiftClaim discardedClaim = openShiftClaimRepository.findById(orgA, claimId2).orElseThrow();
        assertThat(discardedClaim.status()).isEqualTo(OpenShiftClaimStatus.DESCARTADA);

        // G) El horario semanal apunta a la nueva publicación
        UUID currentPubId = jdbc.queryForObject(
                "SELECT current_publication_id FROM schedules WHERE organization_id = ? AND id = ?",
                UUID.class, orgA, scheduleA
        );
        assertThat(currentPubId).isEqualTo(result.publicationId());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("IT Concurrencia real SQL Server: Dos transacciones simultáneas de adjudicación para el mismo turno — gana exactamente una y la otra recibe conflicto")
    void concurrentAdjudications_onlyOneTransactionWins_andSecondGetsConflictException() throws Exception {
        UUID concOrg = UUID.randomUUID();
        UUID concSite = UUID.randomUUID();
        UUID concPos = UUID.randomUUID();
        UUID concSchedule = UUID.randomUUID();
        UUID concSupervisor = UUID.randomUUID();
        UUID concPolicy = UUID.randomUUID();
        UUID concEmp1 = UUID.randomUUID();
        UUID concEmp2 = UUID.randomUUID();
        UUID concShift = UUID.randomUUID();
        UUID concClaim1 = UUID.randomUUID();
        UUID concClaim2 = UUID.randomUUID();

        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        Instant tNow = Instant.now();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(tNow, ZoneOffset.UTC);
        LocalDate weekStart = LocalDate.parse("2026-11-09");

        try {
            // Setup aislado físico en SQL Server (comprometido sin transacción de prueba)
            jdbc.update("""
                    INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                    VALUES (?, ?, 'Org Concurrente', 'ACTIVA', 'UTC', 10, 1)
                    """, concOrg, "ORG-CONC-" + suffix);

            jdbc.update("""
                    INSERT INTO app_users (organization_id, id, email, normalized_email, display_name, password_hash, role_code)
                    VALUES (?, ?, ?, ?, 'Supervisor Conc', 'hash', 'SUPERVISOR')
                    """, concOrg, concSupervisor, "sup-conc-" + suffix + "@test.com", "sup-conc-" + suffix + "@test.com");

            jdbc.update("""
                    INSERT INTO planning_policy_versions (
                        id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                        effective_at, created_by_user_id, change_reason, created_at
                    ) VALUES (?, ?, 1, 720, 2880, SYSUTCDATETIME(), ?, 'Politica Concurrencia', SYSUTCDATETIME())
                    """, concPolicy, concOrg, concSupervisor);
            jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", concPolicy, concOrg);

            jdbc.update("""
                    INSERT INTO sites (organization_id, id, code, name, is_active, created_at, updated_at)
                    VALUES (?, ?, 'SITE-CONC', 'Sede Conc', 1, ?, ?)
                    """, concOrg, concSite, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO positions (organization_id, id, code, name, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'POS-CONC', 'Puesto Conc', 1, 0, ?, ?)
                    """, concOrg, concPos, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'EMP-C1', 'Empleado C1', ?, ?, 1, 0, ?, ?)
                    """, concOrg, concEmp1, concPos, concSite, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'EMP-C2', 'Empleado C2', ?, ?, 1, 0, ?, ?)
                    """, concOrg, concEmp2, concPos, concSite, nowOdt, nowOdt);

            // Publicación inicial P1
            SchedulePublication p1 = publishInitialSingleShift(
                    concOrg, concSite, concSchedule, concSupervisor, concPolicy,
                    concEmp1, concPos, weekStart,
                    Instant.parse("2026-11-09T08:00:00Z"), Instant.parse("2026-11-09T16:00:00Z")
            );

            // Turno abierto
            java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC);
            java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC);
            jdbc.update("""
                    INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Turno concurrencia', ?, 0, ?, ?)
                    """, concOrg, concShift, p1.scheduleId(), concSite, concPos, startsAtOdt, endsAtOdt, concSupervisor, nowOdt, nowOdt);

            // Dos postulaciones PENDIENTES
            openShiftClaimRepository.insert(new OpenShiftClaim(
                    concClaim1, concOrg, concShift, concEmp1, OpenShiftClaimStatus.PENDIENTE,
                    null, null, null, 0L, tNow, tNow
            ));
            openShiftClaimRepository.insert(new OpenShiftClaim(
                    concClaim2, concOrg, concShift, concEmp2, OpenShiftClaimStatus.PENDIENTE,
                    null, null, null, 0L, tNow.plusSeconds(5), tNow.plusSeconds(5)
            ));

            // Previsualizaciones previas válidas obtenidas antes de la carrera
            OpenShiftAdjudicationPreviewResult prev1 = previewOpenShiftAdjudicationUseCase.execute(
                    concOrg, concSupervisor, "SUPERVISOR", concClaim1, 0L
            );
            OpenShiftAdjudicationPreviewResult prev2 = previewOpenShiftAdjudicationUseCase.execute(
                    concOrg, concSupervisor, "SUPERVISOR", concClaim2, 0L
            );
            assertThat(prev1.canProceed()).isTrue();
            assertThat(prev2.canProceed()).isTrue();

            // Ejecución simultánea en hilos separados
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch startGate = new CountDownLatch(1);

            Future<OpenShiftAdjudicationResult> future1 = executor.submit(() -> {
                startGate.await();
                return approveOpenShiftClaimUseCase.execute(new ApproveOpenShiftClaimCommand(
                        concOrg, concSupervisor, "SUPERVISOR", concClaim1, 0L,
                        prev1.validationFingerprint(), "Aprobación Hilo 1", Set.of(), UUID.randomUUID()
                ));
            });

            Future<OpenShiftAdjudicationResult> future2 = executor.submit(() -> {
                startGate.await();
                return approveOpenShiftClaimUseCase.execute(new ApproveOpenShiftClaimCommand(
                        concOrg, concSupervisor, "SUPERVISOR", concClaim2, 0L,
                        prev2.validationFingerprint(), "Aprobación Hilo 2", Set.of(), UUID.randomUUID()
                ));
            });

            // Disparo concurrente
            startGate.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();

            // Uno debe ganar y el otro debe fallar con conflicto controlado
            int successes = 0;
            int conflicts = 0;

            try {
                OpenShiftAdjudicationResult r1 = future1.get();
                if (r1 != null && r1.claimStatus() == OpenShiftClaimStatus.APROBADA) {
                    successes++;
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof OpenShiftClaimConflictException) {
                    conflicts++;
                } else {
                    throw e;
                }
            }

            try {
                OpenShiftAdjudicationResult r2 = future2.get();
                if (r2 != null && r2.claimStatus() == OpenShiftClaimStatus.APROBADA) {
                    successes++;
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof OpenShiftClaimConflictException) {
                    conflicts++;
                } else {
                    throw e;
                }
            }

            assertThat(successes).as("Exactamente una transacción debe ganar la adjudicación").isEqualTo(1);
            assertThat(conflicts).as("Exactamente una transacción debe ser rechazada con conflicto").isEqualTo(1);

            // Verificación de integridad en SQL Server
            Integer totalPublications = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM schedule_publications WHERE organization_id = ?",
                    Integer.class, concOrg
            );
            assertThat(totalPublications).as("Solo deben existir 2 publicaciones: la inicial y exactamente una adjudicación").isEqualTo(2);

            String shiftStatusInDb = jdbc.queryForObject(
                    "SELECT status FROM open_shifts WHERE organization_id = ? AND id = ?",
                    String.class, concOrg, concShift
            );
            assertThat(shiftStatusInDb).isEqualTo("ADJUDICADO");

            Integer approvedClaims = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM open_shift_claims WHERE organization_id = ? AND status = 'APROBADA'",
                    Integer.class, concOrg
            );
            assertThat(approvedClaims).isEqualTo(1);

            Integer discardedClaims = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM open_shift_claims WHERE organization_id = ? AND status = 'DESCARTADA'",
                    Integer.class, concOrg
            );
            assertThat(discardedClaims).isEqualTo(1);

        } finally {
            // Limpieza de datos aislados
            try {
                jdbc.update("DELETE FROM publication_assignments WHERE publication_id IN (SELECT id FROM schedule_publications WHERE organization_id = ?)", concOrg);
                jdbc.update("DELETE FROM schedule_publications WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM assignment_revisions WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM assignments WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM planning_change_sets WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM draft_assignments WHERE draft_id IN (SELECT id FROM schedule_drafts WHERE organization_id = ?)", concOrg);
                jdbc.update("DELETE FROM schedule_drafts WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM open_shift_claims WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM open_shifts WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM schedules WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM employees WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM positions WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM sites WHERE organization_id = ?", concOrg);
                jdbc.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id = ?", concOrg);
                jdbc.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM app_users WHERE organization_id = ?", concOrg);
                jdbc.update("DELETE FROM organizations WHERE id = ?", concOrg);
            } catch (Exception ignored) {}
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("IT Concurrencia real SQL Server: Carrera entre postulación y adjudicación — ninguna postulación queda PENDIENTE tras adjudicar")
    void concurrentApplicationVsAdjudication_noClaimRemainsPendingAfterAdjudication_inRealSqlServer() throws Exception {
        UUID raceOrg = UUID.randomUUID();
        UUID raceSite = UUID.randomUUID();
        UUID racePos = UUID.randomUUID();
        UUID raceSchedule = UUID.randomUUID();
        UUID raceSupervisor = UUID.randomUUID();
        UUID racePolicy = UUID.randomUUID();
        UUID raceEmpWinner = UUID.randomUUID();
        UUID raceEmpCompetitor = UUID.randomUUID();
        UUID raceUserCompetitor = UUID.randomUUID();
        UUID raceShift = UUID.randomUUID();
        UUID raceClaim1 = UUID.randomUUID();

        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        Instant tNow = Instant.now();
        java.time.OffsetDateTime nowOdt = java.time.OffsetDateTime.ofInstant(tNow, ZoneOffset.UTC);
        LocalDate weekStart = LocalDate.parse("2026-11-09");

        try {
            // Setup aislado físico en SQL Server (comprometido sin transacción de prueba)
            jdbc.update("""
                    INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                    VALUES (?, ?, 'Org Carrera Post-Adj', 'ACTIVA', 'UTC', 10, 1)
                    """, raceOrg, "ORG-RACE-" + suffix);

            jdbc.update("""
                    INSERT INTO app_users (organization_id, id, email, normalized_email, display_name, password_hash, role_code)
                    VALUES (?, ?, ?, ?, 'Supervisor Carrera', 'hash', 'SUPERVISOR')
                    """, raceOrg, raceSupervisor, "sup-race-" + suffix + "@test.com", "sup-race-" + suffix + "@test.com");

            jdbc.update("""
                    INSERT INTO app_users (organization_id, id, email, normalized_email, display_name, password_hash, role_code)
                    VALUES (?, ?, ?, ?, 'Colaborador Competidor', 'hash', 'COLABORADOR')
                    """, raceOrg, raceUserCompetitor, "col-race-" + suffix + "@test.com", "col-race-" + suffix + "@test.com");

            jdbc.update("""
                    INSERT INTO planning_policy_versions (
                        id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                        effective_at, created_by_user_id, change_reason, created_at
                    ) VALUES (?, ?, 1, 720, 2880, SYSUTCDATETIME(), ?, 'Politica Carrera', SYSUTCDATETIME())
                    """, racePolicy, raceOrg, raceSupervisor);
            jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", racePolicy, raceOrg);

            jdbc.update("""
                    INSERT INTO sites (organization_id, id, code, name, is_active, created_at, updated_at)
                    VALUES (?, ?, 'SITE-RACE', 'Sede Carrera', 1, ?, ?)
                    """, raceOrg, raceSite, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO positions (organization_id, id, code, name, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'POS-RACE', 'Puesto Carrera', 1, 0, ?, ?)
                    """, raceOrg, racePos, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'EMP-WIN', 'Empleado Ganador', ?, ?, 1, 0, ?, ?)
                    """, raceOrg, raceEmpWinner, racePos, raceSite, nowOdt, nowOdt);

            jdbc.update("""
                    INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, 'EMP-COMP', 'Empleado Competidor', ?, ?, 1, 0, ?, ?)
                    """, raceOrg, raceEmpCompetitor, racePos, raceSite, nowOdt, nowOdt);

            // Publicación inicial P1
            SchedulePublication p1 = publishInitialSingleShift(
                    raceOrg, raceSite, raceSchedule, raceSupervisor, racePolicy,
                    raceEmpWinner, racePos, weekStart,
                    Instant.parse("2026-11-09T08:00:00Z"), Instant.parse("2026-11-09T16:00:00Z")
            );

            // Turno abierto
            java.time.OffsetDateTime startsAtOdt = java.time.OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC);
            java.time.OffsetDateTime endsAtOdt = java.time.OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC);
            jdbc.update("""
                    INSERT INTO open_shifts (organization_id, id, schedule_id, site_id, position_id, starts_at, ends_at, status, note, created_by_user_id, lock_version, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE', 'Turno carrera post-adj', ?, 0, ?, ?)
                    """, raceOrg, raceShift, p1.scheduleId(), raceSite, racePos, startsAtOdt, endsAtOdt, raceSupervisor, nowOdt, nowOdt);

            // Postulación inicial para el candidato a ganador
            openShiftClaimRepository.insert(new OpenShiftClaim(
                    raceClaim1, raceOrg, raceShift, raceEmpWinner, OpenShiftClaimStatus.PENDIENTE,
                    null, null, null, 0L, tNow, tNow
            ));

            // Previsualización obtenida antes de disparar la carrera
            OpenShiftAdjudicationPreviewResult preview = previewOpenShiftAdjudicationUseCase.execute(
                    raceOrg, raceSupervisor, "SUPERVISOR", raceClaim1, 0L
            );
            assertThat(preview.canProceed()).isTrue();

            // Ejecución simultánea: Hilo 1 adjudica Claim 1; Hilo 2 postula Competitor
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch startGate = new CountDownLatch(1);

            Future<OpenShiftAdjudicationResult> adjudicationFuture = executor.submit(() -> {
                startGate.await();
                return approveOpenShiftClaimUseCase.execute(new ApproveOpenShiftClaimCommand(
                        raceOrg, raceSupervisor, "SUPERVISOR", raceClaim1, 0L,
                        preview.validationFingerprint(), "Aprobado en carrera", Set.of(), UUID.randomUUID()
                ));
            });

            Future<?> applicationFuture = executor.submit(() -> {
                startGate.await();
                return applyToOpenShiftUseCase.execute(
                        raceOrg, raceUserCompetitor, "COLABORADOR", raceEmpCompetitor, raceShift
                );
            });

            // Disparo concurrente
            startGate.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();

            // La adjudicación siempre debe completarse exitosamente
            OpenShiftAdjudicationResult adjResult = adjudicationFuture.get();
            assertThat(adjResult).isNotNull();
            assertThat(adjResult.claimStatus()).isEqualTo(OpenShiftClaimStatus.APROBADA);
            assertThat(adjResult.shiftStatus()).isEqualTo(OpenShiftStatus.ADJUDICADO);

            // La postulación competidora pudo haber entrado antes del lock (siendo luego descartada)
            // o después del lock (siendo rechazada con conflicto controlado)
            try {
                applicationFuture.get();
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(OpenShiftClaimConflictException.class);
            }

            // ASERCIÓN CLAVE: Ninguna postulación queda en estado PENDIENTE en SQL Server
            Integer pendingCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM open_shift_claims WHERE organization_id = ? AND open_shift_id = ? AND status = 'PENDIENTE'",
                    Integer.class, raceOrg, raceShift
            );
            assertThat(pendingCount).as("No debe quedar ninguna solicitud en estado PENDIENTE tras adjudicar").isEqualTo(0);

            // El turno abierto está en estado ADJUDICADO
            String finalShiftStatus = jdbc.queryForObject(
                    "SELECT status FROM open_shifts WHERE organization_id = ? AND id = ?",
                    String.class, raceOrg, raceShift
            );
            assertThat(finalShiftStatus).isEqualTo("ADJUDICADO");

            // La postulación ganadora está APROBADA
            String winnerStatus = jdbc.queryForObject(
                    "SELECT status FROM open_shift_claims WHERE organization_id = ? AND id = ?",
                    String.class, raceOrg, raceClaim1
            );
            assertThat(winnerStatus).isEqualTo("APROBADA");

        } finally {
            // Limpieza de datos aislados
            try {
                jdbc.update("DELETE FROM publication_assignments WHERE publication_id IN (SELECT id FROM schedule_publications WHERE organization_id = ?)", raceOrg);
                jdbc.update("DELETE FROM schedule_publications WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM assignment_revisions WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM assignments WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM planning_change_sets WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM draft_assignments WHERE draft_id IN (SELECT id FROM schedule_drafts WHERE organization_id = ?)", raceOrg);
                jdbc.update("DELETE FROM schedule_drafts WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM open_shift_claims WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM open_shifts WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM schedules WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM employees WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM positions WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM sites WHERE organization_id = ?", raceOrg);
                jdbc.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id = ?", raceOrg);
                jdbc.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM app_users WHERE organization_id = ?", raceOrg);
                jdbc.update("DELETE FROM organizations WHERE id = ?", raceOrg);
            } catch (Exception ignored) {}
        }
    }

    private SchedulePublication publishInitialSingleShift(
            UUID orgId, UUID siteId, UUID scheduleId, UUID userId, UUID policyId,
            UUID employeeId, UUID positionId, LocalDate weekStart, Instant shiftStart, Instant shiftEnd
    ) {
        Schedule schedule = scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)
                .orElseGet(() -> scheduleRepository.createSchedule(new Schedule(
                        scheduleId, orgId, siteId, weekStart, null, 0L, Instant.now(), Instant.now()
                )));

        ScheduleDraft draft = draftRepository.createDraft(
                ScheduleDraft.initial(orgId, schedule.id(), userId, List.of())
        );

        UUID pubId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID revisionId = UUID.randomUUID();

        PlanningChangeSet changeSet = new PlanningChangeSet(
                changeSetId, orgId, schedule.id(), PlanningChangeType.PUBLICACION_BORRADOR,
                userId, policyId, draft.id(), "Publicación inicial", false,
                new byte[32], 1, UUID.randomUUID(), Instant.now()
        );

        Assignment assignment = new Assignment(assignmentId, orgId, schedule.id(), Instant.now());
        AssignmentRevision revision = new AssignmentRevision(
                revisionId, orgId, schedule.id(), assignmentId, 1,
                employeeId, positionId, ShiftInterval.of(shiftStart, shiftEnd),
                "Empleado Inicial", "Puesto Inicial", userId, Instant.now()
        );

        PublishedAssignmentRef pubRef = new PublishedAssignmentRef(assignmentId, revisionId);

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, schedule.id(), 1, null, policyId,
                ZoneOffset.UTC, PublicationOrigin.INICIAL, changeSetId, Instant.now(), List.of(pubRef)
        );

        return publicationRepository.createPublicationAtomic(
                pub, changeSet, List.of(), List.of(assignment), List.of(revision), List.of(pubRef),
                draft.lockVersion(), schedule.lockVersion()
        );
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Helper Command para prueba de integración de idempotencia
    // ─────────────────────────────────────────────────────────────────────────────

    private static class TestOpenShiftIdempotentCommand implements BusinessIdempotentCommand<OpenShiftResponse> {

        private final UUID orgId;
        private final UUID userId;
        private final UUID key;
        private final UUID shiftId;
        private final UUID scheduleId;
        private final UUID siteId;
        private final UUID positionId;
        private final Instant startsAt;
        private final Instant endsAt;
        private final String notes;

        TestOpenShiftIdempotentCommand(
                UUID orgId, UUID userId, UUID key, UUID shiftId,
                UUID scheduleId, UUID siteId, UUID positionId,
                Instant startsAt, Instant endsAt, String notes
        ) {
            this.orgId = orgId;
            this.userId = userId;
            this.key = key;
            this.shiftId = shiftId;
            this.scheduleId = scheduleId;
            this.siteId = siteId;
            this.positionId = positionId;
            this.startsAt = startsAt;
            this.endsAt = endsAt;
            this.notes = notes;
        }

        @Override
        public UUID organizationId() { return orgId; }

        @Override
        public UUID actorUserId() { return userId; }

        @Override
        public UUID idempotencyKey() { return key; }

        @Override
        public String method() { return "POST"; }

        @Override
        public String path() { return "/api/v1/open-shifts"; }

        @Override
        public String schemaVersion() { return "1.0"; }

        @Override
        public String canonicalPayload() {
            StringBuilder sb = new StringBuilder();
            BusinessFingerprintCalculator.appendField(sb, scheduleId.toString());
            BusinessFingerprintCalculator.appendField(sb, positionId.toString());
            BusinessFingerprintCalculator.appendField(sb, startsAt.toString());
            BusinessFingerprintCalculator.appendField(sb, endsAt.toString());
            BusinessFingerprintCalculator.appendField(sb, notes);
            return sb.toString();
        }

        @Override
        public int httpStatus(OpenShiftResponse response) { return 201; }

        @Override
        public String sanitizeResponseBody(OpenShiftResponse response) {
            try {
                return OBJECT_MAPPER.writeValueAsString(response);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public OpenShiftResponse deserializeResponseBody(String responseBody) {
            try {
                return OBJECT_MAPPER.readValue(responseBody, OpenShiftResponse.class);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
