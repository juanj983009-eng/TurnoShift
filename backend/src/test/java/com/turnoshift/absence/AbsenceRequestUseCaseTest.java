package com.turnoshift.absence;

import com.turnoshift.absence.application.ApproveAbsenceRequestUseCase;
import com.turnoshift.absence.application.CancelAbsenceRequestUseCase;
import com.turnoshift.absence.application.CreateAbsenceRequestUseCase;
import com.turnoshift.absence.application.GetAbsenceRequestsUseCase;
import com.turnoshift.absence.application.RejectAbsenceRequestUseCase;
import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestNotFoundException;
import com.turnoshift.absence.domain.exceptions.InvalidAbsenceRequestException;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.unavailability.application.CreateUnavailabilityUseCase;
import com.turnoshift.unavailability.domain.EmployeeUnavailability;
import com.turnoshift.unavailability.domain.EmployeeUnavailabilityRepository;
import com.turnoshift.unavailability.domain.EmployeeValidationPort;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AbsenceRequestUseCaseTest {

    private final Instant now = Instant.parse("2026-11-05T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneId.of("UTC"));

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID otherEmployeeId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID supervisorUserId = UUID.randomUUID();

    private InMemoryAbsenceRequestRepository absenceRepo;
    private InMemoryUnavailabilityRepository unavailRepo;
    private StubEmployeeValidationPort employeeValidationPort;
    private StubPlanningLockPort planningLockPort;
    private StubCommitmentQueryPort commitmentQueryPort;

    private CreateAbsenceRequestUseCase createAbsenceRequestUseCase;
    private CancelAbsenceRequestUseCase cancelAbsenceRequestUseCase;
    private ApproveAbsenceRequestUseCase approveAbsenceRequestUseCase;
    private RejectAbsenceRequestUseCase rejectAbsenceRequestUseCase;
    private GetAbsenceRequestsUseCase getAbsenceRequestsUseCase;
    private CreateUnavailabilityUseCase createUnavailabilityUseCase;

    @BeforeEach
    void setUp() {
        absenceRepo = new InMemoryAbsenceRequestRepository();
        unavailRepo = new InMemoryUnavailabilityRepository();
        employeeValidationPort = new StubEmployeeValidationPort();
        employeeValidationPort.setActive(orgId, employeeId, true);
        employeeValidationPort.setActive(orgId, otherEmployeeId, true);

        planningLockPort = new StubPlanningLockPort();
        commitmentQueryPort = new StubCommitmentQueryPort();

        createAbsenceRequestUseCase = new CreateAbsenceRequestUseCase(
                absenceRepo,
                employeeValidationPort,
                clock
        );

        cancelAbsenceRequestUseCase = new CancelAbsenceRequestUseCase(
                absenceRepo,
                clock
        );

        createUnavailabilityUseCase = new CreateUnavailabilityUseCase(
                unavailRepo,
                employeeValidationPort,
                planningLockPort,
                commitmentQueryPort,
                clock
        );

        approveAbsenceRequestUseCase = new ApproveAbsenceRequestUseCase(
                absenceRepo,
                createUnavailabilityUseCase,
                clock
        );

        rejectAbsenceRequestUseCase = new RejectAbsenceRequestUseCase(
                absenceRepo,
                clock
        );

        getAbsenceRequestsUseCase = new GetAbsenceRequestsUseCase(absenceRepo);
    }

    @Nested
    @DisplayName("Creación de solicitudes de ausencia")
    class CreationTests {

        @Test
        @DisplayName("El colaborador puede solicitar una ausencia con período y motivo válidos")
        void createSuccessfully() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId,
                    employeeId,
                    startsAt,
                    endsAt,
                    "VACACIONES",
                    "Vacaciones de verano",
                    actorUserId
            );

            assertThat(req.getId()).isNotNull();
            assertThat(req.getStatus()).isEqualTo(AbsenceRequestStatus.PENDIENTE);
            assertThat(req.getReasonCode()).isEqualTo("VACACIONES");
            assertThat(req.getExplanation()).isEqualTo("Vacaciones de verano");
            assertThat(req.getUnavailabilityId()).isNull();

            // Comprueba que no se haya insertado ninguna indisponibilidad (no bloquea turnos)
            assertThat(unavailRepo.findByEmployee(orgId, employeeId, false)).isEmpty();
        }

        @Test
        @DisplayName("Falla si la fecha de fin no es posterior a la de inicio")
        void failsWhenEndsAtBeforeStartsAt() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.minusSeconds(3600);

            assertThatThrownBy(() -> createAbsenceRequestUseCase.execute(
                    orgId,
                    employeeId,
                    startsAt,
                    endsAt,
                    "VACACIONES",
                    null,
                    actorUserId
            )).isInstanceOf(InvalidAbsenceRequestException.class)
              .hasMessageContaining("posterior a la fecha de inicio");
        }

        @Test
        @DisplayName("Falla si el período está completamente en el pasado")
        void failsWhenPastPeriod() {
            Instant startsAt = now.minusSeconds(86400);
            Instant endsAt = now.minusSeconds(3600);

            assertThatThrownBy(() -> createAbsenceRequestUseCase.execute(
                    orgId,
                    employeeId,
                    startsAt,
                    endsAt,
                    "VACACIONES",
                    null,
                    actorUserId
            )).isInstanceOf(InvalidAbsenceRequestException.class)
              .hasMessageContaining("periodo ya finalizado");
        }

        @Test
        @DisplayName("Falla si el motivo no pertenece al catálogo permitido")
        void failsWhenInvalidReason() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            assertThatThrownBy(() -> createAbsenceRequestUseCase.execute(
                    orgId,
                    employeeId,
                    startsAt,
                    endsAt,
                    "MOTIVO_INVENTADO",
                    null,
                    actorUserId
            )).isInstanceOf(InvalidAbsenceRequestException.class)
              .hasMessageContaining("no pertenece al catálogo permitido");
        }

        @Test
        @DisplayName("Falla si el colaborador no existe o está inactivo")
        void failsWhenEmployeeInactive() {
            UUID inactiveEmp = UUID.randomUUID();
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            assertThatThrownBy(() -> createAbsenceRequestUseCase.execute(
                    orgId,
                    inactiveEmp,
                    startsAt,
                    endsAt,
                    "VACACIONES",
                    null,
                    actorUserId
            )).isInstanceOf(EmployeeNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("Retiro de solicitudes pendientes por el colaborador")
    class CancelTests {

        @Test
        @DisplayName("El colaborador puede retirar su propia solicitud pendiente")
        void cancelOwnPendingRequest() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "MEDICO", "Consulta médica", actorUserId
            );

            AbsenceRequest cancelled = cancelAbsenceRequestUseCase.execute(orgId, req.getId(), employeeId);

            assertThat(cancelled.getStatus()).isEqualTo(AbsenceRequestStatus.CANCELADA);
            assertThat(cancelled.getCancelledAt()).isEqualTo(now);

            // Una solicitud cancelada no genera indisponibilidades
            assertThat(unavailRepo.findByEmployee(orgId, employeeId, false)).isEmpty();
        }

        @Test
        @DisplayName("Un colaborador no puede retirar la solicitud de otro colaborador")
        void cannotCancelAnotherEmployeeRequest() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "MEDICO", "Consulta médica", actorUserId
            );

            assertThatThrownBy(() -> cancelAbsenceRequestUseCase.execute(orgId, req.getId(), otherEmployeeId))
                    .isInstanceOf(AbsenceRequestNotFoundException.class);
        }

        @Test
        @DisplayName("No se puede retirar una solicitud que ya fue cancelada o aprobada")
        void cannotCancelNonPendingRequest() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "MEDICO", null, actorUserId
            );
            cancelAbsenceRequestUseCase.execute(orgId, req.getId(), employeeId);

            assertThatThrownBy(() -> cancelAbsenceRequestUseCase.execute(orgId, req.getId(), employeeId))
                    .isInstanceOf(AbsenceRequestConflictException.class)
                    .hasMessageContaining("Solo se pueden retirar solicitudes en estado PENDIENTE");
        }
    }

    @Nested
    @DisplayName("Aprobación, rechazo e integración con indisponibilidades y turnos publicados")
    class ReviewTests {

        @Test
        @DisplayName("Aprobar una solicitud crea la indisponibilidad bajo el candado y la vincula atómicamente")
        void approveSuccessWithoutConflicts() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "VACACIONES", "Descanso anual", actorUserId
            );

            AbsenceRequest approved = approveAbsenceRequestUseCase.execute(
                    orgId, req.getId(), "Aprobado según programación", supervisorUserId
            );

            assertThat(approved.getStatus()).isEqualTo(AbsenceRequestStatus.APROBADA);
            assertThat(approved.getReviewedByUserId()).isEqualTo(supervisorUserId);
            assertThat(approved.getReviewedAt()).isEqualTo(now);
            assertThat(approved.getReviewComment()).isEqualTo("Aprobado según programación");
            assertThat(approved.getUnavailabilityId()).isNotNull();

            // Candado operativo de planificación fue adquirido
            assertThat(planningLockPort.acquiredCount).isGreaterThan(0);

            // Se integró en employee_unavailabilities
            List<EmployeeUnavailability> unavails = unavailRepo.findByEmployee(orgId, employeeId, false);
            assertThat(unavails).hasSize(1);
            EmployeeUnavailability created = unavails.get(0);
            assertThat(created.id()).isEqualTo(approved.getUnavailabilityId());
            assertThat(created.interval().startsAt()).isEqualTo(startsAt);
            assertThat(created.interval().endsAt()).isEqualTo(endsAt);
            assertThat(created.reason()).contains(UnavailabilityReason.VACACIONES);
        }

        @Test
        @DisplayName("Al aprobar, si entra en conflicto con turnos ya publicados del colaborador, se rechaza y no borra ni modifica turnos")
        void approveConflictsWithPublishedAssignments() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            // Simular que el colaborador tiene un turno ya publicado en ese intervalo
            PublishedShiftRecord shift = new PublishedShiftRecord(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    employeeId,
                    UUID.randomUUID(),
                    startsAt,
                    endsAt,
                    "Colaborador Test",
                    "Puesto Test",
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 2)
            );
            commitmentQueryPort.setOverlapping(List.of(shift));

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "PERMISO_PERSONAL", "Trámite bancario", actorUserId
            );

            assertThatThrownBy(() -> approveAbsenceRequestUseCase.execute(
                    orgId, req.getId(), "Intento de aprobación", supervisorUserId
            )).isInstanceOf(PublishedAssignmentConflictException.class)
              .hasMessageContaining("conflicto con turnos ya publicados");

            // La solicitud sigue estando en PENDIENTE
            AbsenceRequest unmodifiedReq = absenceRepo.findById(orgId, req.getId()).orElseThrow();
            assertThat(unmodifiedReq.getStatus()).isEqualTo(AbsenceRequestStatus.PENDIENTE);
            assertThat(unmodifiedReq.getUnavailabilityId()).isNull();

            // NO se creó ninguna indisponibilidad en base de datos
            assertThat(unavailRepo.findByEmployee(orgId, employeeId, false)).isEmpty();
        }

        @Test
        @DisplayName("Rechazar una solicitud cambia el estado a RECHAZADA y no crea indisponibilidades")
        void rejectSuccess() {
            Instant startsAt = now.plusSeconds(86400);
            Instant endsAt = startsAt.plusSeconds(28800);

            AbsenceRequest req = createAbsenceRequestUseCase.execute(
                    orgId, employeeId, startsAt, endsAt, "VACACIONES", "Viaje", actorUserId
            );

            AbsenceRequest rejected = rejectAbsenceRequestUseCase.execute(
                    orgId, req.getId(), "Período de alta demanda no autorizado", supervisorUserId
            );

            assertThat(rejected.getStatus()).isEqualTo(AbsenceRequestStatus.RECHAZADA);
            assertThat(rejected.getReviewedByUserId()).isEqualTo(supervisorUserId);
            assertThat(rejected.getReviewComment()).isEqualTo("Período de alta demanda no autorizado");
            assertThat(rejected.getUnavailabilityId()).isNull();

            // Solicitud rechazada no bloquea turnos (no crea indisponibilidad)
            assertThat(unavailRepo.findByEmployee(orgId, employeeId, false)).isEmpty();
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST DOUBLES (IN-MEMORY & STUBS)
    // ─────────────────────────────────────────────────────────────────────────────

    private static class InMemoryAbsenceRequestRepository implements AbsenceRequestRepository {
        private final Map<UUID, AbsenceRequest> store = new HashMap<>();
        private final Map<UUID, Long> versions = new HashMap<>();

        @Override
        public Optional<AbsenceRequest> findById(UUID organizationId, UUID id) {
            AbsenceRequest r = store.get(id);
            if (r != null && r.getOrganizationId().equals(organizationId)) {
                return Optional.of(r);
            }
            return Optional.empty();
        }

        @Override
        public List<AbsenceRequest> findByEmployee(UUID organizationId, UUID employeeId) {
            return store.values().stream()
                    .filter(r -> r.getOrganizationId().equals(organizationId) && r.getEmployeeId().equals(employeeId))
                    .toList();
        }

        @Override
        public List<AbsenceRequest> findByOrganization(UUID organizationId, AbsenceRequestStatus status, UUID employeeId) {
            return store.values().stream()
                    .filter(r -> r.getOrganizationId().equals(organizationId))
                    .filter(r -> status == null || r.getStatus() == status)
                    .filter(r -> employeeId == null || r.getEmployeeId().equals(employeeId))
                    .toList();
        }

        @Override
        public AbsenceRequest insert(AbsenceRequest request) {
            store.put(request.getId(), request);
            versions.put(request.getId(), request.getLockVersion());
            return request;
        }

        @Override
        public AbsenceRequest update(AbsenceRequest request, long expectedLockVersion) {
            Long currentVersion = versions.get(request.getId());
            if (currentVersion == null || currentVersion != expectedLockVersion) {
                throw new AbsenceRequestConflictException("Conflicto de concurrencia");
            }
            store.put(request.getId(), request);
            versions.put(request.getId(), request.getLockVersion());
            return request;
        }
    }

    private class InMemoryUnavailabilityRepository implements EmployeeUnavailabilityRepository {
        private final Map<UUID, EmployeeUnavailability> store = new HashMap<>();

        @Override
        public EmployeeUnavailability insert(EmployeeUnavailability unavailability) {
            store.put(unavailability.id(), unavailability);
            return unavailability;
        }

        @Override
        public Optional<EmployeeUnavailability> findById(UUID organizationId, UUID id) {
            EmployeeUnavailability u = store.get(id);
            if (u != null && u.organizationId().equals(organizationId)) {
                return Optional.of(u);
            }
            return Optional.empty();
        }

        @Override
        public List<EmployeeUnavailability> findByEmployee(UUID organizationId, UUID employeeId, boolean includeCancelled) {
            return store.values().stream()
                    .filter(u -> u.organizationId().equals(organizationId) && u.employeeId().equals(employeeId))
                    .filter(u -> includeCancelled || u.isActive())
                    .toList();
        }

        @Override
        public List<EmployeeUnavailability> findByEmployeeAndInterval(
                UUID organizationId, UUID employeeId, Instant from, Instant to, boolean includeCancelled
        ) {
            return store.values().stream()
                    .filter(u -> u.organizationId().equals(organizationId) && u.employeeId().equals(employeeId))
                    .filter(u -> includeCancelled || u.isActive())
                    .toList();
        }

        @Override
        public List<EmployeeUnavailability> findByOrganizationAndInterval(
                UUID organizationId, Instant from, Instant to, boolean includeCancelled
        ) {
            return store.values().stream()
                    .filter(u -> u.organizationId().equals(organizationId))
                    .filter(u -> includeCancelled || u.isActive())
                    .toList();
        }

        @Override
        public Optional<EmployeeUnavailability> update(EmployeeUnavailability unavailability, long expectedLockVersion) {
            store.put(unavailability.id(), unavailability);
            return Optional.of(unavailability);
        }

        @Override
        public Optional<EmployeeUnavailability> cancel(UUID organizationId, UUID id, UUID actorUserId, long expectedLockVersion) {
            EmployeeUnavailability u = store.get(id);
            if (u != null) {
                EmployeeUnavailability cancelled = u.cancel(actorUserId, now);
                store.put(id, cancelled);
                return Optional.of(cancelled);
            }
            return Optional.empty();
        }
    }

    private static class StubEmployeeValidationPort implements EmployeeValidationPort {
        private final Map<String, Boolean> activeMap = new HashMap<>();

        void setActive(UUID orgId, UUID empId, boolean active) {
            activeMap.put(orgId + ":" + empId, active);
        }

        @Override
        public boolean isEmployeeActive(UUID organizationId, UUID employeeId) {
            return activeMap.getOrDefault(organizationId + ":" + employeeId, false);
        }
    }

    private static class StubPlanningLockPort implements PlanningOperationalLockPort {
        int acquiredCount = 0;

        @Override
        public void acquirePlanningLock(UUID organizationId) {
            acquiredCount++;
        }

        @Override
        public void acquirePlanningLock(UUID organizationId, int timeoutMs) {
            acquiredCount++;
        }
    }

    private static class StubCommitmentQueryPort implements PublishedAssignmentCommitmentQueryPort {
        private List<PublishedShiftRecord> overlapping = Collections.emptyList();

        void setOverlapping(List<PublishedShiftRecord> list) {
            this.overlapping = list;
        }

        @Override
        public boolean hasFuturePublishedAssignmentsForEmployee(UUID organizationId, UUID employeeId, Instant from) {
            return false;
        }

        @Override
        public boolean hasFuturePublishedAssignmentsForEmployeeAndPosition(
                UUID organizationId, UUID employeeId, UUID positionId, Instant from
        ) {
            return false;
        }

        @Override
        public List<PublishedShiftRecord> findFuturePublishedAssignmentsOverlapping(
                UUID organizationId, UUID employeeId, Instant startsAt, Instant endsAt
        ) {
            return overlapping;
        }
    }
}
