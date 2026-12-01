package com.turnoshift.openshift;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.openshift.application.ApplyToOpenShiftUseCase;
import com.turnoshift.openshift.application.ApproveOpenShiftClaimUseCase;
import com.turnoshift.openshift.application.CancelOpenShiftClaimUseCase;
import com.turnoshift.openshift.application.CreateOpenShiftCommand;
import com.turnoshift.openshift.application.CreateOpenShiftUseCase;
import com.turnoshift.openshift.application.GetMyOpenShiftClaimsUseCase;
import com.turnoshift.openshift.application.GetOpenShiftClaimByIdUseCase;
import com.turnoshift.openshift.application.GetOpenShiftClaimsUseCase;
import com.turnoshift.openshift.application.GetOpenShiftsUseCase;
import com.turnoshift.openshift.application.OpenShiftClaimView;
import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.application.PreviewOpenShiftAdjudicationUseCase;
import com.turnoshift.openshift.application.RejectOpenShiftClaimUseCase;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.openshift.infrastructure.web.OpenShiftController;
import com.turnoshift.openshift.infrastructure.web.dto.AdjudicationPreviewResponse;
import com.turnoshift.openshift.infrastructure.web.dto.AdjudicationResultResponse;
import com.turnoshift.openshift.infrastructure.web.dto.ApproveClaimRequest;
import com.turnoshift.openshift.infrastructure.web.dto.CancelClaimRequest;
import com.turnoshift.openshift.infrastructure.web.dto.CreateOpenShiftRequest;
import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftClaimResponse;
import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftResponse;
import com.turnoshift.openshift.infrastructure.web.dto.PreviewAdjudicationRequest;
import com.turnoshift.openshift.infrastructure.web.dto.RejectClaimRequest;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.Assignment;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlanningChangeSet;
import com.turnoshift.schedule.domain.PlanningWarningAcknowledgement;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedAssignmentRef;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessApiOperationRecord;
import com.turnoshift.security.idempotency.BusinessIdempotencyRepository;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias del Módulo de Turnos Abiertos (V1 - Ofertas, Idempotencia y Acceso)")
class OpenShiftUseCaseTest {

    private UUID organizationId;
    private UUID otherOrgId;
    private UUID siteId;
    private UUID positionEnfermero;
    private UUID positionMedico;
    private UUID supervisorId;
    private UUID collaboratorUserId;
    private UUID employeeId;
    private UUID scheduleId;
    private UUID publicationId;
    private LocalDate weekStart;
    private Clock fixedClock;
    private Instant nowInstant;

    private InMemoryOpenShiftRepository openShiftRepository;
    private InMemoryOpenShiftClaimRepository openShiftClaimRepository;
    private InMemoryScheduleRepository scheduleRepository;
    private InMemoryPositionRepository positionRepository;
    private InMemoryEmployeeRepository employeeRepository;
    private InMemoryOrgConfigRepository orgConfigRepository;
    private InMemoryIdempotencyRepository idempotencyRepository;
    private BusinessIdempotentOperationExecutor idempotentExecutor;
    private ObjectMapper objectMapper;

    private CreateOpenShiftUseCase createUseCase;
    private GetOpenShiftsUseCase getUseCase;
    private ApplyToOpenShiftUseCase applyUseCase;
    private CancelOpenShiftClaimUseCase cancelUseCase;
    private GetMyOpenShiftClaimsUseCase getMyClaimsUseCase;
    private GetOpenShiftClaimByIdUseCase getClaimByIdUseCase;
    private GetOpenShiftClaimsUseCase getClaimsByShiftUseCase;
    private PreviewOpenShiftAdjudicationUseCase previewAdjudicationUseCase;
    private ApproveOpenShiftClaimUseCase approveClaimUseCase;
    private RejectOpenShiftClaimUseCase rejectClaimUseCase;
    private InMemorySchedulePublicationRepository publicationRepository;
    private InMemoryPlanningOperationalLockPort lockPort;
    private InMemoryPlanningContextSnapshotPort snapshotPort;
    private OpenShiftController controller;

    @BeforeEach
    void setUp() {
        organizationId = UUID.randomUUID();
        otherOrgId = UUID.randomUUID();
        siteId = UUID.randomUUID();
        positionEnfermero = UUID.randomUUID();
        positionMedico = UUID.randomUUID();
        supervisorId = UUID.randomUUID();
        collaboratorUserId = UUID.randomUUID();
        employeeId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        publicationId = UUID.randomUUID();

        // Semana: Lunes 2026-11-09 a Domingo 2026-11-15
        weekStart = LocalDate.of(2026, 11, 9);
        // Reloj fijado en Domingo 2026-11-08 12:00 UTC (previo a la semana)
        nowInstant = Instant.parse("2026-11-08T12:00:00Z");
        fixedClock = Clock.fixed(nowInstant, ZoneOffset.UTC);

        openShiftRepository = new InMemoryOpenShiftRepository();
        positionRepository = new InMemoryPositionRepository();
        openShiftClaimRepository = new InMemoryOpenShiftClaimRepository(openShiftRepository, positionRepository);
        scheduleRepository = new InMemoryScheduleRepository();
        employeeRepository = new InMemoryEmployeeRepository();
        orgConfigRepository = new InMemoryOrgConfigRepository();
        idempotencyRepository = new InMemoryIdempotencyRepository();
        publicationRepository = new InMemorySchedulePublicationRepository();
        publicationRepository.setScheduleRepo(scheduleRepository);
        lockPort = new InMemoryPlanningOperationalLockPort();
        snapshotPort = new InMemoryPlanningContextSnapshotPort(positionRepository, employeeRepository);
        objectMapper = JsonMapper.builder().build();

        idempotentExecutor = new BusinessIdempotentOperationExecutor(idempotencyRepository, fixedClock);

        // Configurar organizaciones en UTC
        orgConfigRepository.organizations.put(organizationId, new OrganizationView(organizationId, "Clínica Principal", "UTC", 0L));
        orgConfigRepository.organizations.put(otherOrgId, new OrganizationView(otherOrgId, "Clínica Otra", "UTC", 0L));

        // Configurar puestos activos
        positionRepository.positions.put(positionEnfermero, new Position(positionEnfermero, organizationId, "ENF-01", "Enfermero/a", true, 0L, nowInstant, nowInstant));
        positionRepository.positions.put(positionMedico, new Position(positionMedico, organizationId, "MED-01", "Médico", true, 0L, nowInstant, nowInstant));

        // Configurar empleado colaborador vinculado con puesto principal ENF-01
        Employee emp = new Employee(employeeId, organizationId, "EMP-ENF-01", "Carlos Enfermero", positionEnfermero, siteId, true, 0L, nowInstant, nowInstant);
        employeeRepository.employees.put(employeeId, emp);

        // Configurar horario semanal publicado
        Schedule schedule = new Schedule(scheduleId, organizationId, siteId, weekStart, publicationId, 1L, nowInstant, nowInstant);
        scheduleRepository.schedules.put(scheduleId, schedule);

        SchedulePublication initialPub = new SchedulePublication(
                publicationId, organizationId, scheduleId, 1, null,
                UUID.randomUUID(), ZoneOffset.UTC, PublicationOrigin.INICIAL,
                UUID.randomUUID(), nowInstant, List.of()
        );
        publicationRepository.publications.put(publicationId, initialPub);

        createUseCase = new CreateOpenShiftUseCase(openShiftRepository, scheduleRepository, positionRepository, orgConfigRepository, fixedClock);
        getUseCase = new GetOpenShiftsUseCase(openShiftRepository, scheduleRepository, employeeRepository, positionRepository, fixedClock);
        applyUseCase = new ApplyToOpenShiftUseCase(openShiftRepository, openShiftClaimRepository, employeeRepository, positionRepository, lockPort, fixedClock);
        cancelUseCase = new CancelOpenShiftClaimUseCase(openShiftClaimRepository, openShiftRepository, lockPort, fixedClock);
        getMyClaimsUseCase = new GetMyOpenShiftClaimsUseCase(openShiftClaimRepository);
        getClaimByIdUseCase = new GetOpenShiftClaimByIdUseCase(openShiftClaimRepository);

        getClaimsByShiftUseCase = new GetOpenShiftClaimsUseCase(openShiftRepository, openShiftClaimRepository);
        previewAdjudicationUseCase = new PreviewOpenShiftAdjudicationUseCase(
                openShiftClaimRepository, openShiftRepository, scheduleRepository, publicationRepository,
                snapshotPort, orgConfigRepository, employeeRepository, positionRepository, fixedClock
        );
        approveClaimUseCase = new ApproveOpenShiftClaimUseCase(
                openShiftClaimRepository, openShiftRepository, scheduleRepository, publicationRepository,
                snapshotPort, orgConfigRepository, lockPort, employeeRepository, positionRepository, fixedClock
        );
        rejectClaimUseCase = new RejectOpenShiftClaimUseCase(openShiftClaimRepository, openShiftRepository, lockPort, fixedClock);

        controller = new OpenShiftController(
                createUseCase, getUseCase, applyUseCase, cancelUseCase, getMyClaimsUseCase, getClaimByIdUseCase,
                getClaimsByShiftUseCase, previewAdjudicationUseCase, approveClaimUseCase, rejectClaimUseCase,
                idempotentExecutor, objectMapper
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockAuthentication(UUID orgId, UUID usrId, UUID empId, String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                usrId,
                orgId,
                "user@turnoshift.test",
                "Usuario Test",
                role,
                empId,
                0L,
                "Clínica Test",
                "UTC"
        );
        TestingAuthenticationToken auth = new TestingAuthenticationToken(identity, null, List.of(() -> "ROLE_" + role));
        auth.setAuthenticated(true);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    // =========================================================================
    // 1. Pruebas de Creación de Ofertas e Idempotencia
    // =========================================================================

    @Test
    @DisplayName("Creación exitosa e idempotente: el reintento con misma key no duplica ofertas y devuelve Idempotency-Replayed: true")
    void shouldHandleIdempotentCreation() {
        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        UUID idempotencyKey = UUID.randomUUID();
        CreateOpenShiftRequest req = new CreateOpenShiftRequest(
                scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), "Turno normal"
        );

        MockHttpServletRequest httpReq1 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp1 = controller.createOpenShift(idempotencyKey.toString(), req, httpReq1);

        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp1.getHeaders().getFirst("Idempotency-Replayed")).isNull();
        OpenShiftResponse body1 = (OpenShiftResponse) resp1.getBody();
        assertThat(body1).isNotNull();
        assertThat(openShiftRepository.storage).hasSize(1);

        // Segundo intento: mismo Idempotency-Key y mismo payload
        MockHttpServletRequest httpReq2 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp2 = controller.createOpenShift(idempotencyKey.toString(), req, httpReq2);

        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp2.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");
        OpenShiftResponse body2 = (OpenShiftResponse) resp2.getBody();
        assertThat(body2).isNotNull();
        assertThat(body2.id()).isEqualTo(body1.id());
        // Se asegura que NO se insertó otra fila en el repositorio
        assertThat(openShiftRepository.storage).hasSize(1);
    }

    @Test
    @DisplayName("Rechaza creación si falta o es inválida la cabecera Idempotency-Key (400 Bad Request)")
    void shouldRejectMissingOrInvalidIdempotencyKey() {
        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        CreateOpenShiftRequest req = new CreateOpenShiftRequest(
                scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null
        );

        // Sin cabecera
        MockHttpServletRequest httpReq1 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp1 = controller.createOpenShift(null, req, httpReq1);
        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Cabecera no UUID
        MockHttpServletRequest httpReq2 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp2 = controller.createOpenShift("not-a-uuid", req, httpReq2);
        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Reutilización de Idempotency-Key con payload diferente devuelve 409 Conflict")
    void shouldReturn409OnIdempotencyKeyReuse() {
        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        UUID idempotencyKey = UUID.randomUUID();
        CreateOpenShiftRequest req1 = new CreateOpenShiftRequest(
                scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), "Payload 1"
        );
        MockHttpServletRequest httpReq1 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp1 = controller.createOpenShift(idempotencyKey.toString(), req1, httpReq1);
        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Mismo idempotencyKey pero diferente turno
        CreateOpenShiftRequest req2 = new CreateOpenShiftRequest(
                scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-11T08:00:00Z"), Instant.parse("2026-11-11T16:00:00Z"), "Payload 2"
        );
        MockHttpServletRequest httpReq2 = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp2 = controller.createOpenShift(idempotencyKey.toString(), req2, httpReq2);
        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    // =========================================================================
    // 2. Semántica de Semana y Turnos Nocturnos
    // =========================================================================

    @Test
    @DisplayName("Acepta turno nocturno que inicia en Domingo de la semana y termina en Lunes de la siguiente")
    void shouldAcceptSundayToMondayNightShift() {
        // Semana: Lunes 2026-11-09 a Domingo 2026-11-15.
        // Turno nocturno: Domingo 2026-11-15 22:00 a Lunes 2026-11-16 06:00 (duración 8h / 480 min).
        Instant sundayNightStarts = Instant.parse("2026-11-15T22:00:00Z");
        Instant mondayMorningEnds = Instant.parse("2026-11-16T06:00:00Z");

        CreateOpenShiftCommand command = new CreateOpenShiftCommand(
                organizationId, supervisorId, "SUPERVISOR", scheduleId, siteId, positionEnfermero,
                sundayNightStarts, mondayMorningEnds, "Guardia nocturna Domingo-Lunes"
        );

        OpenShiftView result = createUseCase.execute(command);

        assertThat(result).isNotNull();
        assertThat(result.startsAt()).isEqualTo(sundayNightStarts);
        assertThat(result.endsAt()).isEqualTo(mondayMorningEnds);
        assertThat(result.durationMinutes()).isEqualTo(480L);
    }

    @Test
    @DisplayName("Rechaza turno cuyo inicio está fuera de la semana de planificación")
    void shouldRejectShiftWhoseStartIsOutsideWeek() {
        // Inicio el Lunes de la siguiente semana: 2026-11-16 08:00
        Instant nextWeekStarts = Instant.parse("2026-11-16T08:00:00Z");
        Instant nextWeekEnds = Instant.parse("2026-11-16T16:00:00Z");

        CreateOpenShiftCommand command = new CreateOpenShiftCommand(
                organizationId, supervisorId, "SUPERVISOR", scheduleId, siteId, positionEnfermero,
                nextWeekStarts, nextWeekEnds, null
        );

        assertThatThrownBy(() -> createUseCase.execute(command))
                .isInstanceOf(OpenShiftValidationException.class)
                .hasMessageContaining("El horario de inicio debe pertenecer a la semana de planificación");
    }

    // =========================================================================
    // 3. Reglas de Acceso Estrictas para Colaborador (Lista y Detalle por ID)
    // =========================================================================

    @Test
    @DisplayName("Colaborador no tiene permiso para crear ofertas de turnos abiertos (403 Forbidden)")
    void collaboratorCannotCreateOpenShifts() {
        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        CreateOpenShiftRequest req = new CreateOpenShiftRequest(
                scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null
        );

        MockHttpServletRequest httpReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts");
        ResponseEntity<?> resp = controller.createOpenShift(UUID.randomUUID().toString(), req, httpReq);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Colaborador puede consultar ofertas disponibles futuras de su puesto sin especificar scheduleId")
    void collaboratorCanQueryWithoutScheduleId() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/open-shifts");
        ResponseEntity<?> resp = controller.getOpenShifts(null, null, req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<OpenShiftResponse> list = (List<OpenShiftResponse>) resp.getBody();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).id()).isEqualTo(shift.id());
    }

    @Test
    @DisplayName("Colaborador sin empleado vinculado es rechazado con 403 EMPLOYEE_LINK_REQUIRED")
    void collaboratorWithoutLinkedEmployeeShouldBeRejected() {
        mockAuthentication(organizationId, collaboratorUserId, null, "COLABORADOR");

        // Al consultar la lista
        MockHttpServletRequest reqList = new MockHttpServletRequest("GET", "/api/v1/open-shifts");
        ResponseEntity<?> respList = controller.getOpenShifts(scheduleId, null, reqList);
        assertThat(respList.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Al consultar detalle por ID
        MockHttpServletRequest reqDetail = new MockHttpServletRequest("GET", "/api/v1/open-shifts/" + UUID.randomUUID());
        ResponseEntity<?> respDetail = controller.getOpenShiftById(UUID.randomUUID(), reqDetail);
        assertThat(respDetail.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Colaborador con empleado inactivo es rechazado con 422 VALIDATION_ERROR")
    void collaboratorWithInactiveEmployeeShouldBeRejected() {
        UUID inactiveEmpId = UUID.randomUUID();
        employeeRepository.employees.put(inactiveEmpId, new Employee(
                inactiveEmpId, organizationId, "EMP-INACTIVO", "Juan Inactivo", positionEnfermero, siteId, false, 0L, nowInstant, nowInstant
        ));

        mockAuthentication(organizationId, collaboratorUserId, inactiveEmpId, "COLABORADOR");

        MockHttpServletRequest reqList = new MockHttpServletRequest("GET", "/api/v1/open-shifts");
        ResponseEntity<?> respList = controller.getOpenShifts(scheduleId, null, reqList);
        assertThat(respList.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Colaborador con puesto principal inactivo no puede consultar ofertas ni en lista ni en detalle (422)")
    void collaboratorWithInactivePositionShouldBeRejectedInListAndDetail() {
        UUID inactivePositionId = UUID.randomUUID();
        positionRepository.positions.put(inactivePositionId, new Position(
                inactivePositionId, organizationId, "POS-INACT", "Puesto Inactivo", false, 0L, nowInstant, nowInstant
        ));

        UUID empWithInactivePosId = UUID.randomUUID();
        employeeRepository.employees.put(empWithInactivePosId, new Employee(
                empWithInactivePosId, organizationId, "EMP-INACT-POS", "Ana Inactiva", inactivePositionId, siteId, true, 0L, nowInstant, nowInstant
        ));

        mockAuthentication(organizationId, collaboratorUserId, empWithInactivePosId, "COLABORADOR");

        // 1. En listado: debe ser rechazado con 422 UNPROCESSABLE_ENTITY
        MockHttpServletRequest reqList = new MockHttpServletRequest("GET", "/api/v1/open-shifts");
        ResponseEntity<?> respList = controller.getOpenShifts(scheduleId, null, reqList);
        assertThat(respList.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // 2. En detalle por ID: debe ser rechazado con 422 UNPROCESSABLE_ENTITY
        UUID sampleShiftId = UUID.randomUUID();
        MockHttpServletRequest reqDetail = new MockHttpServletRequest("GET", "/api/v1/open-shifts/" + sampleShiftId);
        ResponseEntity<?> respDetail = controller.getOpenShiftById(sampleShiftId, reqDetail);
        assertThat(respDetail.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Colaborador solo ve ofertas disponibles futuras que coincidan con su puesto principal")
    void collaboratorShouldOnlySeeMatchingPositionFutureAvailableShifts() {
        // Oferta 1: ENF-01 (coincide con puesto del colaborador), DISPONIBLE, Futura -> DEBE VERLA
        OpenShift shiftEnfAvailable = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), "Para enfermería", supervisorId, nowInstant);
        openShiftRepository.insert(shiftEnfAvailable);

        // Oferta 2: MED-01 (NO coincide con puesto del colaborador), DISPONIBLE, Futura -> NO DEBE VERLA
        OpenShift shiftMedAvailable = OpenShift.create(organizationId, scheduleId, siteId, positionMedico,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), "Para medicina", supervisorId, nowInstant);
        openShiftRepository.insert(shiftMedAvailable);

        // Oferta 3: ENF-01, ADJUDICADO, Futura -> NO DEBE VERLA
        OpenShift shiftEnfAwarded = new OpenShift(
                UUID.randomUUID(), organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-11T08:00:00Z"), Instant.parse("2026-11-11T16:00:00Z"),
                OpenShiftStatus.ADJUDICADO, null, supervisorId, 1L, nowInstant, nowInstant
        );
        openShiftRepository.insert(shiftEnfAwarded);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // 1. Verificación en la lista
        List<OpenShiftView> list = getUseCase.getOpenShifts(organizationId, collaboratorUserId, "COLABORADOR", employeeId, scheduleId, null);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).id()).isEqualTo(shiftEnfAvailable.id());

        // 2. Verificación en detalle por ID:
        // Caso A: Consulta su oferta coincidente -> 200 OK
        OpenShiftView detailOk = getUseCase.getById(organizationId, collaboratorUserId, "COLABORADOR", employeeId, shiftEnfAvailable.id());
        assertThat(detailOk).isNotNull();
        assertThat(detailOk.id()).isEqualTo(shiftEnfAvailable.id());

        // Caso B: Intenta consultar por ID la oferta de otro puesto (médico) -> 404 NOT FOUND
        assertThatThrownBy(() -> getUseCase.getById(organizationId, collaboratorUserId, "COLABORADOR", employeeId, shiftMedAvailable.id()))
                .isInstanceOf(OpenShiftNotFoundException.class);

        // Caso C: Intenta consultar por ID la oferta adjudicada -> 404 NOT FOUND
        assertThatThrownBy(() -> getUseCase.getById(organizationId, collaboratorUserId, "COLABORADOR", employeeId, shiftEnfAwarded.id()))
                .isInstanceOf(OpenShiftNotFoundException.class);
    }

    // =========================================================================
    // 4. Aislamiento Estricto entre Organizaciones
    // =========================================================================

    @Test
    @DisplayName("Aislamiento entre organizaciones: un usuario no puede consultar ni ver ofertas de otra organización")
    void shouldEnforceOrganizationIsolation() {
        // Oferta en Organización A
        OpenShift shiftOrgA = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shiftOrgA);

        // Supervisor de Organización B intenta consultar la oferta de Org A por ID
        assertThatThrownBy(() -> getUseCase.getById(otherOrgId, UUID.randomUUID(), "SUPERVISOR", null, shiftOrgA.id()))
                .isInstanceOf(OpenShiftNotFoundException.class);

        // Colaborador de Organización B intenta consultar la oferta de Org A por ID
        UUID otherPositionId = UUID.randomUUID();
        positionRepository.positions.put(otherPositionId, new Position(
                otherPositionId, otherOrgId, "ENF-02", "Enfermero Org B", true, 0L, nowInstant, nowInstant
        ));
        UUID otherEmpId = UUID.randomUUID();
        employeeRepository.employees.put(otherEmpId, new Employee(
                otherEmpId, otherOrgId, "EMP-OTHER", "Otro", otherPositionId, UUID.randomUUID(), true, 0L, nowInstant, nowInstant
        ));

        assertThatThrownBy(() -> getUseCase.getById(otherOrgId, UUID.randomUUID(), "COLABORADOR", otherEmpId, shiftOrgA.id()))
                .isInstanceOf(OpenShiftNotFoundException.class);
    }

    // =========================================================================
    // 5. Postulaciones del Colaborador (Bloque 2)
    // =========================================================================

    @Test
    @DisplayName("Colaborador se postula exitosamente a turno disponible de su puesto con idempotencia")
    void collaboratorCanApplyToOpenShiftForMatchingPosition() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), "Cobertura piso 2", supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        UUID idempotencyKey = UUID.randomUUID();
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> resp = controller.applyToOpenShift(shift.id(), idempotencyKey.toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp.getHeaders().getLocation()).isNotNull();
        OpenShiftClaimResponse claimResp = (OpenShiftClaimResponse) resp.getBody();
        assertThat(claimResp).isNotNull();
        assertThat(claimResp.status()).isEqualTo(OpenShiftClaimStatus.PENDIENTE);
        assertThat(claimResp.employeeId()).isEqualTo(employeeId);
        assertThat(claimResp.openShiftId()).isEqualTo(shift.id());

        // Reintento idempotente con la misma Idempotency-Key
        MockHttpServletRequest replayReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> replayResp = controller.applyToOpenShift(shift.id(), idempotencyKey.toString(), replayReq);

        assertThat(replayResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replayResp.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");
        OpenShiftClaimResponse replayClaim = (OpenShiftClaimResponse) replayResp.getBody();
        assertThat(replayClaim.id()).isEqualTo(claimResp.id());

        // En repositorio solo existe 1 postulación
        assertThat(openShiftClaimRepository.claims).hasSize(1);
    }

    @Test
    @DisplayName("No permite dos postulaciones pendientes concurrentes al mismo turno")
    void cannotHaveTwoConcurrentPendingClaimsForSameShift() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // Primera postulación
        MockHttpServletRequest req1 = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> resp1 = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req1);
        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Segunda postulación con DIFERENTE clave de idempotencia
        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> resp2 = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req2);
        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Solo colaboradores pueden postularse a ofertas de turnos abiertos")
    void nonCollaboratorCannotApply() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> resp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Colaborador no puede postularse a turno de puesto diferente al suyo")
    void cannotApplyToShiftForDifferentPosition() {
        // Oferta para puesto Médico
        OpenShift shiftMed = OpenShift.create(organizationId, scheduleId, siteId, positionMedico,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shiftMed);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR"); // Carlos tiene ENF-01

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shiftMed.id() + "/claims");
        ResponseEntity<?> resp = controller.applyToOpenShift(shiftMed.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("No se aceptan postulaciones desde el inicio del turno inclusive")
    void cannotApplyToShiftThatAlreadyStartedInclusive() {
        // Turno que inicia exactamente en nowInstant
        OpenShift shiftAtNow = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                nowInstant, nowInstant.plusSeconds(28800), null, supervisorId, nowInstant);
        openShiftRepository.insert(shiftAtNow);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shiftAtNow.id() + "/claims");
        ResponseEntity<?> resp = controller.applyToOpenShift(shiftAtNow.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Una postulación rechazada por el supervisor no permite volver a postular a ese mismo turno")
    void cannotApplyIfSupervisorPreviouslyRejectedClaim() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        // Simulamos postulación previa en estado RECHAZADA
        OpenShiftClaim rejectedClaim = new OpenShiftClaim(
                UUID.randomUUID(), organizationId, shift.id(), employeeId,
                OpenShiftClaimStatus.RECHAZADA, "No cumple requisito específico", null, null,
                1L, nowInstant.minusSeconds(3600), nowInstant.minusSeconds(1800)
        );
        openShiftClaimRepository.insert(rejectedClaim);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> resp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Colaborador puede retirar postulación pendiente y volver a postularse después")
    void collaboratorCanCancelPendingClaimAndReapplyAfterwards() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // 1. Postularse
        MockHttpServletRequest applyReq1 = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> applyResp1 = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), applyReq1);
        assertThat(applyResp1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        OpenShiftClaimResponse claim1 = (OpenShiftClaimResponse) applyResp1.getBody();
        assertThat(claim1.status()).isEqualTo(OpenShiftClaimStatus.PENDIENTE);

        // 2. Retirar la postulación
        MockHttpServletRequest cancelReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim1.id() + "/cancel");
        ResponseEntity<?> cancelResp = controller.cancelClaim(claim1.id(), UUID.randomUUID().toString(), new CancelClaimRequest("Motivo personal"), cancelReq);
        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        OpenShiftClaimResponse cancelledClaim = (OpenShiftClaimResponse) cancelResp.getBody();
        assertThat(cancelledClaim.status()).isEqualTo(OpenShiftClaimStatus.CANCELADA);
        assertThat(cancelledClaim.cancellationReason()).isEqualTo("Motivo personal");

        // 3. Volver a postularse después de haberla retirado -> DEBE PERMITIRSE
        MockHttpServletRequest applyReq2 = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> applyResp2 = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), applyReq2);
        assertThat(applyResp2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        OpenShiftClaimResponse claim2 = (OpenShiftClaimResponse) applyResp2.getBody();
        assertThat(claim2.id()).isNotEqualTo(claim1.id());
        assertThat(claim2.status()).isEqualTo(OpenShiftClaimStatus.PENDIENTE);
    }

    @Test
    @DisplayName("No permite retirar una postulación que no se encuentra pendiente")
    void cannotCancelClaimThatIsNotPending() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        OpenShiftClaim alreadyCancelled = new OpenShiftClaim(
                UUID.randomUUID(), organizationId, shift.id(), employeeId,
                OpenShiftClaimStatus.CANCELADA, null, "Previo", null, 1L, nowInstant, nowInstant
        );
        openShiftClaimRepository.insert(alreadyCancelled);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        MockHttpServletRequest cancelReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + alreadyCancelled.id() + "/cancel");
        ResponseEntity<?> cancelResp = controller.cancelClaim(alreadyCancelled.id(), UUID.randomUUID().toString(), null, cancelReq);
        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Cancelación falla con 409 Conflict si la versión esperada no coincide con lock_version actual")
    void cancelClaimFailsWithConflictWhenVersionMismatches() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // 1. Postularse exitosamente (versión inicial = 0)
        MockHttpServletRequest applyReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/apply");
        ResponseEntity<?> applyResp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), applyReq);
        assertThat(applyResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        OpenShiftClaimResponse claim = (OpenShiftClaimResponse) applyResp.getBody();
        assertThat(claim.lockVersion()).isEqualTo(0L);

        // 2. Intentar cancelar proveyendo expectedVersion desactualizada (ej. 5L)
        MockHttpServletRequest cancelReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/cancel");
        ResponseEntity<?> cancelResp = controller.cancelClaim(
                claim.id(),
                UUID.randomUUID().toString(),
                new CancelClaimRequest("Motivo", 5L),
                cancelReq
        );

        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) cancelResp.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("OPEN_SHIFT_CLAIM_CONFLICT");
    }

    @Test
    @DisplayName("Cancelación falla con 409 Conflict si la postulación fue modificada concurrentemente justo antes del update")
    void cancelClaimFailsWithConflictWhenConcurrentlyModified() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        MockHttpServletRequest applyReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/apply");
        ResponseEntity<?> applyResp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), applyReq);
        assertThat(applyResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        OpenShiftClaimResponse claim = (OpenShiftClaimResponse) applyResp.getBody();

        // Modificación concurrente: cambiar la versión en el repositorio
        OpenShiftClaim inDb = openShiftClaimRepository.findById(organizationId, claim.id()).orElseThrow();
        openShiftClaimRepository.claims.put(claim.id(), new OpenShiftClaim(
                inDb.id(), inDb.organizationId(), inDb.openShiftId(), inDb.employeeId(),
                OpenShiftClaimStatus.PENDIENTE, inDb.rejectionReason(), inDb.cancellationReason(),
                inDb.appliedChangeSetId(), inDb.lockVersion() + 1, inDb.createdAt(), nowInstant
        ));

        // Intento de cancelación enviando la versión original
        MockHttpServletRequest cancelReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/cancel");
        ResponseEntity<?> cancelResp = controller.cancelClaim(
                claim.id(),
                UUID.randomUUID().toString(),
                new CancelClaimRequest("Retiro", 0L),
                cancelReq
        );

        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) cancelResp.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("OPEN_SHIFT_CLAIM_CONFLICT");
    }

    @Test
    @DisplayName("Choque del índice único en postulación concurrente se traduce a 409 OPEN_SHIFT_CLAIM_CONFLICT")
    void duplicateKeyExceptionTranslatesToClaimConflict() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // Simular repositorio que lanza DataIntegrityViolationException al insertar
        OpenShiftClaimRepository throwingRepo = new OpenShiftClaimRepository() {
            @Override
            public void insert(OpenShiftClaim claim) {
                throw new org.springframework.dao.DataIntegrityViolationException("Violation of UNIQUE KEY constraint uix_open_shift_claims_pending");
            }
            @Override public void update(OpenShiftClaim claim) {}
            @Override public boolean updateStatusWithOptimisticLock(UUID o, UUID c, OpenShiftClaimStatus es, OpenShiftClaimStatus ts, String cr, String rr, UUID a, long ev, Instant u) { return false; }
            @Override public int discardOtherPendingClaims(UUID o, UUID s, UUID w, Instant n) { return 0; }
            @Override public Optional<OpenShiftClaim> findById(UUID o, UUID c) { return Optional.empty(); }
            @Override public Optional<OpenShiftClaimView> findViewById(UUID o, UUID c) { return Optional.empty(); }
            @Override public Optional<OpenShiftClaim> findPendingByEmployeeAndShift(UUID o, UUID e, UUID s) { return Optional.empty(); }
            @Override public boolean hasRejectedClaim(UUID o, UUID e, UUID s) { return false; }
            @Override public List<OpenShiftClaimView> findClaimsByEmployee(UUID o, UUID e) { return List.of(); }
            @Override public List<OpenShiftClaimView> findClaimsByOpenShift(UUID o, UUID s) { return List.of(); }
        };

        ApplyToOpenShiftUseCase throwingApplyUseCase = new ApplyToOpenShiftUseCase(
                openShiftRepository, throwingRepo, employeeRepository, positionRepository, lockPort, fixedClock
        );
        OpenShiftController throwingController = new OpenShiftController(
                createUseCase, getUseCase, throwingApplyUseCase, cancelUseCase, getMyClaimsUseCase, getClaimByIdUseCase,
                getClaimsByShiftUseCase, previewAdjudicationUseCase, approveClaimUseCase, rejectClaimUseCase,
                idempotentExecutor, objectMapper
        );

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/apply");
        ResponseEntity<?> resp = throwingController.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) resp.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("OPEN_SHIFT_CLAIM_CONFLICT");
    }

    @Test
    @DisplayName("Colaborador solo consulta sus propias postulaciones y no las de otros")
    void collaboratorOnlyConsultsOwnClaims() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        // Postulación de Carlos (employeeId)
        OpenShiftClaim claimCarlos = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claimCarlos);

        // Postulación de otro colaborador (otherEmployeeId)
        UUID otherEmployeeId = UUID.randomUUID();
        OpenShiftClaim claimOtro = OpenShiftClaim.create(organizationId, shift.id(), otherEmployeeId, nowInstant);
        openShiftClaimRepository.insert(claimOtro);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");

        // 1. En lista personal: solo ve su postulación
        MockHttpServletRequest listReq = new MockHttpServletRequest("GET", "/api/v1/open-shifts/my-claims");
        ResponseEntity<?> listResp = controller.getMyClaims(listReq);
        assertThat(listResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<OpenShiftClaimResponse> myClaims = (List<OpenShiftClaimResponse>) listResp.getBody();
        assertThat(myClaims).hasSize(1);
        assertThat(myClaims.get(0).id()).isEqualTo(claimCarlos.id());

        // 2. Consulta por ID de su propia postulación -> OK
        MockHttpServletRequest detailReq = new MockHttpServletRequest("GET", "/api/v1/open-shifts/claims/" + claimCarlos.id());
        ResponseEntity<?> detailResp = controller.getClaimById(claimCarlos.id(), detailReq);
        assertThat(detailResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 3. Intento de consultar por ID la postulación de otro colaborador -> 404 NOT FOUND (no filtrar datos ajenos)
        MockHttpServletRequest detailOtherReq = new MockHttpServletRequest("GET", "/api/v1/open-shifts/claims/" + claimOtro.id());
        ResponseEntity<?> detailOtherResp = controller.getClaimById(claimOtro.id(), detailOtherReq);
        assertThat(detailOtherResp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("Supervisor puede consultar los postulantes de un turno abierto, pero colaborador recibe 403")
    void supervisorCanQueryApplicantsOfOpenShift() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        OpenShiftClaim claimCarlos = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claimCarlos);

        UUID otherEmployeeId = UUID.randomUUID();
        Employee otherEmp = new Employee(otherEmployeeId, organizationId, "EMP-ENF-02", "María Enfermera", positionEnfermero, siteId, true, 0L, nowInstant, nowInstant);
        employeeRepository.employees.put(otherEmployeeId, otherEmp);
        OpenShiftClaim claimOther = OpenShiftClaim.create(organizationId, shift.id(), otherEmployeeId, nowInstant.plusSeconds(60));
        openShiftClaimRepository.insert(claimOther);

        // 1. Supervisor consulta postulantes -> 200 OK con 2 postulaciones
        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");
        MockHttpServletRequest supReq = new MockHttpServletRequest("GET", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> supResp = controller.getClaimsByOpenShift(shift.id(), supReq);
        assertThat(supResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<OpenShiftClaimResponse> claims = (List<OpenShiftClaimResponse>) supResp.getBody();
        assertThat(claims).hasSize(2);

        // 2. Colaborador intenta consultar postulantes -> 403 FORBIDDEN
        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");
        MockHttpServletRequest colReq = new MockHttpServletRequest("GET", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> colResp = controller.getClaimsByOpenShift(shift.id(), colReq);
        assertThat(colResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Supervisor puede rechazar una postulación con motivo y versionado, impidiendo que vuelva a postular")
    void supervisorCanRejectClaim() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        OpenShiftClaim claim = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claim);

        // 1. Supervisor rechaza con expectedVersion desactualizada -> 409 CONFLICT
        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");
        MockHttpServletRequest badVerReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/reject");
        ResponseEntity<?> badVerResp = controller.rejectClaim(claim.id(), UUID.randomUUID().toString(), new RejectClaimRequest(99L, "No aplica"), badVerReq);
        assertThat(badVerResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2. Supervisor rechaza exitosamente con expectedVersion correcta -> 200 OK
        MockHttpServletRequest rejectReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/reject");
        ResponseEntity<?> rejectResp = controller.rejectClaim(claim.id(), UUID.randomUUID().toString(), new RejectClaimRequest(0L, "Puesto ocupado por balance"), rejectReq);
        assertThat(rejectResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        OpenShiftClaimResponse rejectedDto = (OpenShiftClaimResponse) rejectResp.getBody();
        assertThat(rejectedDto).isNotNull();
        assertThat(rejectedDto.status()).isEqualTo(OpenShiftClaimStatus.RECHAZADA);
        assertThat(rejectedDto.rejectionReason()).isEqualTo("Puesto ocupado por balance");

        // 3. Colaborador intenta postularse nuevamente al mismo turno -> 422 UNPROCESSABLE_ENTITY (rechazo definitivo)
        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");
        MockHttpServletRequest reapplyReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/claims");
        ResponseEntity<?> reapplyResp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), reapplyReq);
        assertThat(reapplyResp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ProblemDetailDto problem = (ProblemDetailDto) reapplyResp.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.detail()).contains("ha rechazado una postulación previa");
    }

    @Test
    @DisplayName("Previsualización de adjudicación evalúa elegibilidad, conflictos y devuelve fingerprint")
    void previewAdjudicationCalculatesValidationFingerprintAndBlockers() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        OpenShiftClaim claim = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claim);

        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/preview-adjudication");
        ResponseEntity<?> previewResp = controller.previewAdjudication(claim.id(), new PreviewAdjudicationRequest(0L), req);

        assertThat(previewResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        AdjudicationPreviewResponse preview = (AdjudicationPreviewResponse) previewResp.getBody();
        assertThat(preview).isNotNull();
        assertThat(preview.canProceed()).isTrue();
        assertThat(preview.validationFingerprint()).isNotBlank();
        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.claimId()).isEqualTo(claim.id());
    }

    @Test
    @DisplayName("Aprobación supervisada genera nueva publicación inmutable, adjudica el turno y descarta competidoras")
    void approveClaimCreatesNewPublicationAndDiscardsRemaining() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        // Carlos (ganador)
        OpenShiftClaim claimCarlos = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claimCarlos);

        // Otro postulante (será descartado)
        UUID otherEmployeeId = UUID.randomUUID();
        Employee otherEmp = new Employee(otherEmployeeId, organizationId, "EMP-ENF-02", "María Enfermera", positionEnfermero, siteId, true, 0L, nowInstant, nowInstant);
        employeeRepository.employees.put(otherEmployeeId, otherEmp);
        OpenShiftClaim claimOther = OpenShiftClaim.create(organizationId, shift.id(), otherEmployeeId, nowInstant.plusSeconds(30));
        openShiftClaimRepository.insert(claimOther);

        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        // 1. Obtener preview con huella
        MockHttpServletRequest prevReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claimCarlos.id() + "/preview-adjudication");
        AdjudicationPreviewResponse preview = (AdjudicationPreviewResponse) controller.previewAdjudication(claimCarlos.id(), new PreviewAdjudicationRequest(0L), prevReq).getBody();
        assertThat(preview).isNotNull();

        // 2. Aprobar postulación con idempotencia
        String idemKey = UUID.randomUUID().toString();
        MockHttpServletRequest approveReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claimCarlos.id() + "/approve");
        ApproveClaimRequest appBody = new ApproveClaimRequest(0L, preview.validationFingerprint(), "Aprobado por cobertura urgente", Set.of());
        ResponseEntity<?> approveResp = controller.approveClaim(claimCarlos.id(), idemKey, appBody, approveReq);

        assertThat(approveResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        AdjudicationResultResponse result = (AdjudicationResultResponse) approveResp.getBody();
        assertThat(result).isNotNull();
        assertThat(result.claimStatus()).isEqualTo(OpenShiftClaimStatus.APROBADA);
        assertThat(result.shiftStatus()).isEqualTo(OpenShiftStatus.ADJUDICADO);
        assertThat(result.publicationNumber()).isEqualTo(2);

        // 3. Verificar estado en repositorio
        OpenShiftClaim updatedWinner = openShiftClaimRepository.findById(organizationId, claimCarlos.id()).orElseThrow();
        assertThat(updatedWinner.status()).isEqualTo(OpenShiftClaimStatus.APROBADA);
        assertThat(updatedWinner.appliedChangeSetId()).isNotNull();

        OpenShiftClaim updatedLoser = openShiftClaimRepository.findById(organizationId, claimOther.id()).orElseThrow();
        assertThat(updatedLoser.status()).isEqualTo(OpenShiftClaimStatus.DESCARTADA);

        OpenShift updatedShift = openShiftRepository.findById(organizationId, shift.id()).orElseThrow();
        assertThat(updatedShift.status()).isEqualTo(OpenShiftStatus.ADJUDICADO);

        Schedule updatedSchedule = scheduleRepository.findById(organizationId, scheduleId).orElseThrow();
        assertThat(updatedSchedule.currentPublicationId()).isEqualTo(result.publicationId());

        SchedulePublication pub = publicationRepository.findById(organizationId, result.publicationId()).orElseThrow();
        assertThat(pub.origin()).isEqualTo(PublicationOrigin.TURNO_ABIERTO);
        assertThat(pub.previousPublicationId()).isEqualTo(publicationId);

        // 4. Reintento idempotente con la misma Idempotency-Key
        MockHttpServletRequest replayReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claimCarlos.id() + "/approve");
        ResponseEntity<?> replayResp = controller.approveClaim(claimCarlos.id(), idemKey, appBody, replayReq);
        assertThat(replayResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replayResp.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");

        // 5. Intento posterior de adjudicar la postulación descartada -> 409 CONFLICT
        MockHttpServletRequest conflictReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claimOther.id() + "/approve");
        ApproveClaimRequest conflictBody = new ApproveClaimRequest(0L, preview.validationFingerprint(), "Intento inválido", Set.of());
        ResponseEntity<?> conflictResp = controller.approveClaim(claimOther.id(), UUID.randomUUID().toString(), conflictBody, conflictReq);
        assertThat(conflictResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Aprobar adjudicación exige huella de validación previa obligatoria y rechaza huellas ausentes o discrepantes")
    void approvingClaimRequiresValidValidationFingerprint() {
        OpenShift shift = OpenShift.create(organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"), null, supervisorId, nowInstant);
        openShiftRepository.insert(shift);

        OpenShiftClaim claim = OpenShiftClaim.create(organizationId, shift.id(), employeeId, nowInstant);
        openShiftClaimRepository.insert(claim);

        mockAuthentication(organizationId, supervisorId, null, "SUPERVISOR");

        // 1. Huella omitida (null/blank) -> 400 BAD_REQUEST con MISSING_VALIDATION_FINGERPRINT
        MockHttpServletRequest missingFpReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/approve");
        ApproveClaimRequest missingBody = new ApproveClaimRequest(0L, null, "Aprobado sin huella", Set.of());
        ResponseEntity<?> missingResp = controller.approveClaim(claim.id(), UUID.randomUUID().toString(), missingBody, missingFpReq);
        assertThat(missingResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto probMissing = (ProblemDetailDto) missingResp.getBody();
        assertThat(probMissing).isNotNull();
        assertThat(probMissing.code()).isEqualTo("MISSING_VALIDATION_FINGERPRINT");

        // 2. Huella discrepante/inválida -> 409 CONFLICT con VALIDATION_FINGERPRINT_MISMATCH
        MockHttpServletRequest invalidFpReq = new MockHttpServletRequest("POST", "/api/v1/open-shifts/claims/" + claim.id() + "/approve");
        ApproveClaimRequest invalidBody = new ApproveClaimRequest(0L, "deadbeefcafebabedeadbeefcafebabe00000000000000000000000000000000", "Aprobado huella falsa", Set.of());
        ResponseEntity<?> invalidResp = controller.approveClaim(claim.id(), UUID.randomUUID().toString(), invalidBody, invalidFpReq);
        assertThat(invalidResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto probInvalid = (ProblemDetailDto) invalidResp.getBody();
        assertThat(probInvalid).isNotNull();
        assertThat(probInvalid.code()).isEqualTo("VALIDATION_FINGERPRINT_MISMATCH");
    }

    @Test
    @DisplayName("Colaborador intentando postularse a turno ya adjudicado recibe 409 OPEN_SHIFT_CLAIM_CONFLICT y no queda PENDIENTE")
    void applyingToAlreadyAdjudicatedShiftIsRejectedWithConflict() {
        OpenShift shift = new OpenShift(
                UUID.randomUUID(), organizationId, scheduleId, siteId, positionEnfermero,
                Instant.parse("2026-11-10T08:00:00Z"), Instant.parse("2026-11-10T16:00:00Z"),
                OpenShiftStatus.ADJUDICADO, null, supervisorId, 1L, nowInstant, nowInstant
        );
        openShiftRepository.insert(shift);

        mockAuthentication(organizationId, collaboratorUserId, employeeId, "COLABORADOR");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/open-shifts/" + shift.id() + "/apply");
        ResponseEntity<?> resp = controller.applyToOpenShift(shift.id(), UUID.randomUUID().toString(), req);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) resp.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("OPEN_SHIFT_CLAIM_CONFLICT");

        // Verificar que no se insertó ninguna postulación
        assertThat(openShiftClaimRepository.findClaimsByEmployee(organizationId, employeeId)).isEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Clases In-Memory Auxiliares
    // ─────────────────────────────────────────────────────────────────────────────

    private static class InMemoryOpenShiftClaimRepository implements OpenShiftClaimRepository {
        final Map<UUID, OpenShiftClaim> claims = new HashMap<>();
        private final InMemoryOpenShiftRepository openShiftRepo;
        private final InMemoryPositionRepository positionRepo;

        InMemoryOpenShiftClaimRepository(InMemoryOpenShiftRepository openShiftRepo, InMemoryPositionRepository positionRepo) {
            this.openShiftRepo = openShiftRepo;
            this.positionRepo = positionRepo;
        }

        @Override
        public void insert(OpenShiftClaim claim) {
            claims.put(claim.id(), claim);
        }

        @Override
        public void update(OpenShiftClaim claim) {
            claims.put(claim.id(), claim);
        }

        @Override
        public boolean updateStatusWithOptimisticLock(
                UUID organizationId,
                UUID claimId,
                OpenShiftClaimStatus expectedStatus,
                OpenShiftClaimStatus targetStatus,
                String cancellationReason,
                String rejectionReason,
                UUID appliedChangeSetId,
                long expectedVersion,
                Instant updatedAt
        ) {
            OpenShiftClaim current = claims.get(claimId);
            if (current == null || !current.organizationId().equals(organizationId)) {
                return false;
            }
            if (current.status() != expectedStatus || current.lockVersion() != expectedVersion) {
                return false;
            }
            OpenShiftClaim updated = new OpenShiftClaim(
                    current.id(),
                    current.organizationId(),
                    current.openShiftId(),
                    current.employeeId(),
                    targetStatus,
                    rejectionReason != null ? rejectionReason : current.rejectionReason(),
                    cancellationReason != null ? cancellationReason : current.cancellationReason(),
                    appliedChangeSetId != null ? appliedChangeSetId : current.appliedChangeSetId(),
                    current.lockVersion() + 1,
                    current.createdAt(),
                    updatedAt
            );
            claims.put(claimId, updated);
            return true;
        }

        @Override
        public Optional<OpenShiftClaim> findById(UUID organizationId, UUID claimId) {
            OpenShiftClaim c = claims.get(claimId);
            if (c != null && c.organizationId().equals(organizationId)) {
                return Optional.of(c);
            }
            return Optional.empty();
        }

        @Override
        public Optional<OpenShiftClaimView> findViewById(UUID organizationId, UUID claimId) {
            OpenShiftClaim c = claims.get(claimId);
            if (c == null || !c.organizationId().equals(organizationId)) {
                return Optional.empty();
            }
            OpenShift s = openShiftRepo.storage.get(c.openShiftId());
            String posName = positionRepo.positions.containsKey(s.positionId()) ? positionRepo.positions.get(s.positionId()).name() : "Desconocido";
            return Optional.of(new OpenShiftClaimView(
                    c.id(), c.organizationId(), c.openShiftId(), c.employeeId(), c.status(),
                    c.rejectionReason(), c.cancellationReason(), c.appliedChangeSetId(), c.lockVersion(),
                    c.createdAt(), c.updatedAt(), s.scheduleId(), s.siteId(), "Sede Central",
                    s.positionId(), posName, s.startsAt(), s.endsAt(), s.note(), s.status()
            ));
        }

        @Override
        public Optional<OpenShiftClaim> findPendingByEmployeeAndShift(UUID organizationId, UUID employeeId, UUID openShiftId) {
            return claims.values().stream()
                    .filter(c -> c.organizationId().equals(organizationId)
                            && c.employeeId().equals(employeeId)
                            && c.openShiftId().equals(openShiftId)
                            && c.status() == OpenShiftClaimStatus.PENDIENTE)
                    .findFirst();
        }

        @Override
        public boolean hasRejectedClaim(UUID organizationId, UUID employeeId, UUID openShiftId) {
            return claims.values().stream()
                    .anyMatch(c -> c.organizationId().equals(organizationId)
                            && c.employeeId().equals(employeeId)
                            && c.openShiftId().equals(openShiftId)
                            && c.status() == OpenShiftClaimStatus.RECHAZADA);
        }

        @Override
        public List<OpenShiftClaimView> findClaimsByEmployee(UUID organizationId, UUID employeeId) {
            return claims.values().stream()
                    .filter(c -> c.organizationId().equals(organizationId) && c.employeeId().equals(employeeId))
                    .sorted((a, b) -> b.createdAt().compareTo(a.createdAt()))
                    .map(c -> findViewById(organizationId, c.id()).orElseThrow())
                    .toList();
        }

        @Override
        public List<OpenShiftClaimView> findClaimsByOpenShift(UUID organizationId, UUID openShiftId) {
            return claims.values().stream()
                    .filter(c -> c.organizationId().equals(organizationId) && c.openShiftId().equals(openShiftId))
                    .sorted((a, b) -> a.createdAt().compareTo(b.createdAt()))
                    .map(c -> findViewById(organizationId, c.id()).orElseThrow())
                    .toList();
        }

        @Override
        public int discardOtherPendingClaims(UUID organizationId, UUID openShiftId, UUID winningClaimId, Instant now) {
            int count = 0;
            for (Map.Entry<UUID, OpenShiftClaim> entry : claims.entrySet()) {
                OpenShiftClaim c = entry.getValue();
                if (c.organizationId().equals(organizationId)
                        && c.openShiftId().equals(openShiftId)
                        && !c.id().equals(winningClaimId)
                        && c.status() == OpenShiftClaimStatus.PENDIENTE) {
                    OpenShiftClaim discarded = new OpenShiftClaim(
                            c.id(), c.organizationId(), c.openShiftId(), c.employeeId(),
                            OpenShiftClaimStatus.DESCARTADA,
                            c.rejectionReason(), c.cancellationReason(), c.appliedChangeSetId(),
                            c.lockVersion() + 1, c.createdAt(), now
                    );
                    entry.setValue(discarded);
                    count++;
                }
            }
            return count;
        }
    }

    private static class InMemoryOpenShiftRepository implements OpenShiftRepository {
        final Map<UUID, OpenShift> storage = new HashMap<>();

        @Override
        public void insert(OpenShift openShift) {
            storage.put(openShift.id(), openShift);
        }

        @Override
        public Optional<OpenShift> findById(UUID orgId, UUID id) {
            OpenShift os = storage.get(id);
            return (os != null && os.organizationId().equals(orgId)) ? Optional.of(os) : Optional.empty();
        }

        @Override
        public Optional<OpenShiftView> findViewById(UUID orgId, UUID id) {
            OpenShift os = storage.get(id);
            if (os == null || !os.organizationId().equals(orgId)) return Optional.empty();
            return Optional.of(toView(os));
        }

        @Override
        public List<OpenShiftView> findBySchedule(UUID orgId, UUID schedId, OpenShiftStatus statusFilter) {
            return storage.values().stream()
                    .filter(os -> os.organizationId().equals(orgId) && os.scheduleId().equals(schedId))
                    .filter(os -> statusFilter == null || os.status() == statusFilter)
                    .map(this::toView)
                    .toList();
        }

        @Override
        public List<OpenShiftView> findAllByOrganization(UUID orgId, OpenShiftStatus statusFilter) {
            return storage.values().stream()
                    .filter(os -> os.organizationId().equals(orgId))
                    .filter(os -> statusFilter == null || os.status() == statusFilter)
                    .map(this::toView)
                    .toList();
        }

        @Override
        public List<OpenShiftView> findAvailableFutureByScheduleAndPosition(UUID orgId, UUID schedId, UUID posId, Instant now) {
            return storage.values().stream()
                    .filter(os -> os.organizationId().equals(orgId) && os.scheduleId().equals(schedId))
                    .filter(os -> os.status() == OpenShiftStatus.DISPONIBLE && os.startsAt().isAfter(now))
                    .filter(os -> os.positionId().equals(posId))
                    .map(this::toView)
                    .toList();
        }

        @Override
        public List<OpenShiftView> findAvailableFutureByOrganizationAndPosition(UUID orgId, UUID posId, Instant now) {
            return storage.values().stream()
                    .filter(os -> os.organizationId().equals(orgId))
                    .filter(os -> os.status() == OpenShiftStatus.DISPONIBLE && os.startsAt().isAfter(now))
                    .filter(os -> os.positionId().equals(posId))
                    .map(this::toView)
                    .toList();
        }

        @Override
        public List<OpenShiftView> findAvailableFutureBySiteAndPosition(UUID orgId, UUID sId, UUID posId, Instant now) {
            return storage.values().stream()
                    .filter(os -> os.organizationId().equals(orgId) && os.siteId().equals(sId))
                    .filter(os -> posId == null || os.positionId().equals(posId))
                    .filter(os -> os.status() == OpenShiftStatus.DISPONIBLE && os.startsAt().isAfter(now))
                    .map(this::toView)
                    .toList();
        }

        @Override
        public boolean updateStatusWithOptimisticLock(
                UUID organizationId,
                UUID openShiftId,
                OpenShiftStatus expectedStatus,
                OpenShiftStatus targetStatus,
                long expectedVersion,
                Instant updatedAt
        ) {
            OpenShift current = storage.get(openShiftId);
            if (current == null || !current.organizationId().equals(organizationId)) {
                return false;
            }
            if (current.status() != expectedStatus || current.lockVersion() != expectedVersion) {
                return false;
            }
            OpenShift updated = new OpenShift(
                    current.id(),
                    current.organizationId(),
                    current.scheduleId(),
                    current.siteId(),
                    current.positionId(),
                    current.startsAt(),
                    current.endsAt(),
                    targetStatus,
                    current.note(),
                    current.createdByUserId(),
                    current.lockVersion() + 1,
                    current.createdAt(),
                    updatedAt
            );
            storage.put(openShiftId, updated);
            return true;
        }

        private OpenShiftView toView(OpenShift os) {
            return new OpenShiftView(
                    os.id(), os.organizationId(), os.scheduleId(), os.siteId(), "Sede Central",
                    os.positionId(), "ENF-01", "Enfermero/a", os.startsAt(), os.endsAt(),
                    os.durationMinutes(), os.status(), os.note(), os.createdByUserId(), "Supervisor Test",
                    os.lockVersion(), os.createdAt(), os.updatedAt()
            );
        }
    }

    private static class InMemoryScheduleRepository implements ScheduleRepository {
        final Map<UUID, Schedule> schedules = new HashMap<>();

        @Override
        public Optional<Schedule> findBySiteAndWeek(UUID organizationId, UUID siteId, LocalDate weekStart) {
            return schedules.values().stream()
                    .filter(s -> s.organizationId().equals(organizationId) && s.siteId().equals(siteId) && s.weekStart().equals(weekStart))
                    .findFirst();
        }

        @Override
        public Optional<Schedule> findById(UUID organizationId, UUID id) {
            Schedule s = schedules.get(id);
            return (s != null && s.organizationId().equals(organizationId)) ? Optional.of(s) : Optional.empty();
        }

        @Override
        public Schedule createSchedule(Schedule schedule) {
            schedules.put(schedule.id(), schedule);
            return schedule;
        }

        @Override
        public void updateCurrentPublication(UUID organizationId, UUID scheduleId, UUID currentPublicationId, long expectedLockVersion) {
            Schedule s = schedules.get(scheduleId);
            if (s != null) {
                schedules.put(scheduleId, new Schedule(s.id(), s.organizationId(), s.siteId(), s.weekStart(), currentPublicationId, s.lockVersion() + 1, s.createdAt(), Instant.now()));
            }
        }
    }

    private static class InMemoryPositionRepository implements PositionRepository {
        final Map<UUID, Position> positions = new HashMap<>();

        @Override
        public Optional<Position> findById(UUID organizationId, UUID positionId) {
            Position p = positions.get(positionId);
            return (p != null && p.organizationId().equals(organizationId)) ? Optional.of(p) : Optional.empty();
        }

        @Override
        public Optional<Position> findByCode(UUID organizationId, String normalizedCode) {
            return positions.values().stream()
                    .filter(p -> p.organizationId().equals(organizationId) && p.code().equalsIgnoreCase(normalizedCode))
                    .findFirst();
        }

        @Override
        public List<Position> findAll(UUID organizationId, Boolean activeFilter) {
            return positions.values().stream()
                    .filter(p -> p.organizationId().equals(organizationId))
                    .filter(p -> activeFilter == null || p.isActive() == activeFilter)
                    .toList();
        }

        @Override
        public void insert(Position position) {
            positions.put(position.id(), position);
        }

        @Override
        public Optional<Position> update(Position updatedPosition, long expectedLockVersion) {
            positions.put(updatedPosition.id(), updatedPosition);
            return Optional.of(updatedPosition);
        }

        @Override
        public List<Position> findByCodesWithLock(UUID organizationId, Set<String> normalizedCodes) {
            return List.of();
        }
    }

    private static class InMemoryEmployeeRepository implements EmployeeRepository {
        final Map<UUID, Employee> employees = new HashMap<>();

        @Override
        public Optional<Employee> findById(UUID organizationId, UUID employeeId) {
            Employee e = employees.get(employeeId);
            return (e != null && e.organizationId().equals(organizationId)) ? Optional.of(e) : Optional.empty();
        }

        @Override
        public Optional<Employee> findByCode(UUID organizationId, String normalizedCode) {
            return employees.values().stream()
                    .filter(e -> e.organizationId().equals(organizationId) && e.code().equalsIgnoreCase(normalizedCode))
                    .findFirst();
        }

        @Override
        public List<Employee> findAll(UUID organizationId, Boolean activeFilter) {
            return employees.values().stream()
                    .filter(e -> e.organizationId().equals(organizationId))
                    .filter(e -> activeFilter == null || e.isActive() == activeFilter)
                    .toList();
        }

        @Override
        public Employee insert(Employee employee) {
            employees.put(employee.id(), employee);
            return employee;
        }

        @Override
        public Optional<Employee> update(Employee employee, long expectedLockVersion) {
            employees.put(employee.id(), employee);
            return Optional.of(employee);
        }

        @Override
        public long countActiveEmployees(UUID organizationId) {
            return employees.values().stream()
                    .filter(e -> e.organizationId().equals(organizationId) && e.isActive())
                    .count();
        }

        @Override
        public int getMaxActiveEmployees(UUID organizationId) {
            return 100;
        }

        @Override
        public void acquireOrganizationLicenseLock(UUID organizationId) {}

        @Override
        public Set<String> findExistingCodes(UUID organizationId, Set<String> normalizedCodes) {
            return Set.of();
        }

        @Override
        public void batchInsert(List<Employee> list) {
            for (Employee e : list) employees.put(e.id(), e);
        }
    }

    private static class InMemoryOrgConfigRepository implements OrganizationConfigurationRepository {
        final Map<UUID, OrganizationView> organizations = new HashMap<>();

        @Override
        public Optional<OrganizationView> findOrganizationById(UUID organizationId) {
            return Optional.ofNullable(organizations.get(organizationId));
        }

        @Override
        public Optional<ActiveSiteView> findActiveSiteByOrganizationId(UUID organizationId) {
            return Optional.empty();
        }

        @Override
        public Optional<ActiveSiteView> findActiveSiteByOrganizationIdWithLock(UUID organizationId) {
            return Optional.empty();
        }

        @Override
        public Optional<OrganizationView> updateOrganizationDisplayName(UUID organizationId, String newDisplayName, long expectedLockVersion) {
            return Optional.empty();
        }

        @Override
        public Optional<ActiveSiteView> updateActiveSiteName(UUID organizationId, String newSiteName, long expectedLockVersion) {
            return Optional.empty();
        }
    }

    private static class InMemoryIdempotencyRepository implements BusinessIdempotencyRepository {
        final Map<String, BusinessApiOperationRecord> records = new HashMap<>();

        private String key(UUID orgId, UUID usrId, UUID idemKey) {
            return orgId + ":" + usrId + ":" + idemKey;
        }

        @Override
        public void acquireLock(String resourceName, int timeoutMs) {}

        @Override
        public Optional<BusinessApiOperationRecord> findOperation(UUID organizationId, UUID actorUserId, UUID idempotencyKey) {
            return Optional.ofNullable(records.get(key(organizationId, actorUserId, idempotencyKey)));
        }

        @Override
        public void saveCompletedOperation(
                UUID organizationId,
                UUID actorUserId,
                UUID idempotencyKey,
                String method,
                String path,
                byte[] fingerprint,
                String schemaVersion,
                String outcome,
                int httpStatus,
                String responseContentType,
                String responseBody,
                Instant completedAt,
                Instant expiresAt
        ) {
            records.put(key(organizationId, actorUserId, idempotencyKey), new BusinessApiOperationRecord(
                    UUID.randomUUID(),
                    organizationId,
                    actorUserId,
                    idempotencyKey,
                    fingerprint,
                    "COMPLETED",
                    outcome,
                    httpStatus,
                    responseContentType,
                    responseBody,
                    completedAt,
                    completedAt,
                    expiresAt
            ));
        }
    }

    private static class InMemorySchedulePublicationRepository implements SchedulePublicationRepository {
        final Map<UUID, SchedulePublication> publications = new HashMap<>();
        final List<PublishedShiftRecord> shifts = new ArrayList<>();
        private InMemoryScheduleRepository scheduleRepo;

        void setScheduleRepo(InMemoryScheduleRepository scheduleRepo) {
            this.scheduleRepo = scheduleRepo;
        }

        @Override
        public Optional<SchedulePublication> findById(UUID organizationId, UUID publicationId) {
            SchedulePublication p = publications.get(publicationId);
            return (p != null && p.organizationId().equals(organizationId)) ? Optional.of(p) : Optional.empty();
        }

        @Override
        public Optional<SchedulePublication> findCurrentPublication(UUID organizationId, UUID scheduleId) {
            if (scheduleRepo == null) return Optional.empty();
            Schedule s = scheduleRepo.schedules.get(scheduleId);
            if (s == null || !s.organizationId().equals(organizationId) || s.currentPublicationId() == null) {
                return Optional.empty();
            }
            return findById(organizationId, s.currentPublicationId());
        }

        @Override
        public List<SchedulePublication> findPublicationHistory(UUID organizationId, UUID scheduleId) {
            return publications.values().stream()
                    .filter(p -> p.organizationId().equals(organizationId) && p.scheduleId().equals(scheduleId))
                    .sorted((a, b) -> Integer.compare(a.publicationNumber(), b.publicationNumber()))
                    .toList();
        }

        @Override
        public int findNextPublicationNumber(UUID organizationId, UUID scheduleId) {
            return publications.values().stream()
                    .filter(p -> p.organizationId().equals(organizationId) && p.scheduleId().equals(scheduleId))
                    .mapToInt(SchedulePublication::publicationNumber)
                    .max()
                    .orElse(0) + 1;
        }

        @Override
        public int findNextAssignmentRevisionNumber(UUID organizationId, UUID scheduleId, UUID assignmentId) {
            return 1;
        }

        @Override
        public List<PublishedShiftRecord> findPublishedShiftsInInterval(UUID organizationId, UUID siteId, Instant from, Instant to) {
            return shifts;
        }

        @Override
        public List<PublishedShiftRecord> findPublishedShiftsByPublicationId(UUID organizationId, UUID publicationId) {
            return shifts;
        }

        @Override
        public SchedulePublication createPublicationAtomic(
                SchedulePublication publication,
                PlanningChangeSet changeSet,
                List<PlanningWarningAcknowledgement> acknowledgements,
                List<Assignment> newAssignments,
                List<AssignmentRevision> newRevisions,
                List<PublishedAssignmentRef> publicationAssignments,
                long expectedDraftLockVersion,
                long expectedScheduleLockVersion
        ) {
            publications.put(publication.id(), publication);
            for (AssignmentRevision rev : newRevisions) {
                shifts.add(new PublishedShiftRecord(
                        rev.assignmentId(),
                        rev.id(),
                        publication.scheduleId(),
                        LocalDate.of(2026, 11, 9),
                        rev.employeeId(),
                        rev.positionId(),
                        rev.interval(),
                        rev.employeeNameSnapshot(),
                        rev.positionNameSnapshot()
                ));
            }
            if (scheduleRepo != null) {
                scheduleRepo.updateCurrentPublication(publication.organizationId(), publication.scheduleId(), publication.id(), expectedScheduleLockVersion);
            }
            return publication;
        }
    }

    private static class InMemoryPlanningOperationalLockPort implements PlanningOperationalLockPort {
        @Override
        public void acquirePlanningLock(UUID organizationId) {}

        @Override
        public void acquirePlanningLock(UUID organizationId, int timeoutMs) {}
    }

    private static class InMemoryPlanningContextSnapshotPort implements PlanningContextSnapshotPort {
        private final InMemoryPositionRepository positionRepo;
        private final InMemoryEmployeeRepository employeeRepo;
        private final PolicyVersionSnapshot defaultPolicy = new PolicyVersionSnapshot(
                UUID.randomUUID(), 1, 720, 2880
        );

        InMemoryPlanningContextSnapshotPort(InMemoryPositionRepository positionRepo, InMemoryEmployeeRepository employeeRepo) {
            this.positionRepo = positionRepo;
            this.employeeRepo = employeeRepo;
        }

        @Override
        public Optional<PolicyVersionSnapshot> findActivePolicySnapshot(UUID organizationId) {
            return Optional.of(defaultPolicy);
        }

        @Override
        public Map<UUID, EmployeeSnapshot> findEmployeeSnapshots(UUID organizationId, Set<UUID> employeeIds) {
            Map<UUID, EmployeeSnapshot> map = new HashMap<>();
            for (UUID empId : employeeIds) {
                Employee emp = employeeRepo.employees.get(empId);
                if (emp != null && emp.organizationId().equals(organizationId)) {
                    map.put(empId, new EmployeeSnapshot(emp.id(), emp.displayName(), emp.positionId(), emp.isActive()));
                }
            }
            return map;
        }

        @Override
        public Map<UUID, PositionSnapshot> findPositionSnapshots(UUID organizationId, Set<UUID> positionIds) {
            Map<UUID, PositionSnapshot> map = new HashMap<>();
            for (UUID posId : positionIds) {
                Position pos = positionRepo.positions.get(posId);
                if (pos != null && pos.organizationId().equals(organizationId)) {
                    map.put(posId, new PositionSnapshot(pos.id(), pos.name(), pos.isActive()));
                }
            }
            return map;
        }

        @Override
        public List<UnavailabilitySnapshot> findActiveUnavailabilities(UUID organizationId, Set<UUID> employeeIds, Instant windowStart, Instant windowEnd) {
            return List.of();
        }

        @Override
        public FrontierShiftsSnapshot findFrontierShifts(UUID organizationId, UUID siteId, LocalDate weekStart, java.time.ZoneId orgZone, int minRestMinutes) {
            return new FrontierShiftsSnapshot(List.of(), List.of());
        }

        @Override
        public Optional<BasePublicationSnapshot> findBasePublicationSnapshot(UUID organizationId, UUID publicationId) {
            return Optional.of(new BasePublicationSnapshot(publicationId, List.of()));
        }
    }
}
