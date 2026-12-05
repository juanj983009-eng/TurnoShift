package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: GetMyWeeklyScheduleUseCase (Consulta Horario Personal Colaborador)")
class GetMyWeeklyScheduleTest {

    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;

    private GetMyWeeklyScheduleUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID myEmployeeId = UUID.randomUUID();
    private final UUID otherEmployeeId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 9, 21); // Lunes
    private final Instant now = Instant.parse("2026-09-20T10:00:00Z");

    @BeforeEach
    void setUp() {
        useCase = new GetMyWeeklyScheduleUseCase(
                scheduleRepository,
                publicationRepository,
                organizationConfigurationRepository
        );
    }

    private void mockSiteAndOrg() {
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRO", "Sede Centro", 0L)));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "America/Bogota", 0L)));
    }

    @Test
    @DisplayName("Colaborador consulta su semana publicada y filtra turnos de terceros")
    void colaboradorConsultaSemanaPublicada() {
        mockSiteAndOrg();

        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, UUID.randomUUID(),
                ZoneId.of("America/Bogota"), com.turnoshift.schedule.domain.PublicationOrigin.INICIAL,
                UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.findCurrentPublication(orgId, scheduleId)).thenReturn(Optional.of(pub));

        // Turno del colaborador (8h = 480 min)
        PublishedShiftRecord myShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), myEmployeeId, positionId,
                Instant.parse("2026-09-21T13:00:00Z"), Instant.parse("2026-09-21T21:00:00Z"),
                "Mi Nombre", "Cajero", scheduleId, weekStart
        );
        // Turno de otro colaborador (no debe aparecer)
        PublishedShiftRecord otherShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), otherEmployeeId, positionId,
                Instant.parse("2026-09-21T14:00:00Z"), Instant.parse("2026-09-21T22:00:00Z"),
                "Otro Compañero", "Cajero", scheduleId, weekStart
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(myShift, otherShift));

        MyWeeklyScheduleView result = useCase.execute(orgId, actorUserId, myEmployeeId, weekStart);

        assertThat(result).isNotNull();
        assertThat(result.scheduleStatus()).isEqualTo(MyScheduleStatus.PUBLISHED);
        assertThat(result.publicationNumber()).isEqualTo(1);
        assertThat(result.siteName()).isEqualTo("Sede Centro");
        assertThat(result.timezoneId()).isEqualTo("America/Bogota");
        assertThat(result.shifts()).hasSize(1);
        assertThat(result.shifts().get(0).assignmentId()).isEqualTo(myShift.assignmentId());
        assertThat(result.shifts().get(0).positionName()).isEqualTo("Cajero");
        assertThat(result.totalPlannedMinutes()).isEqualTo(480);
    }

    @Test
    @DisplayName("Colaborador consulta semana no publicada (UNPUBLISHED)")
    void colaboradorConsultaSemanaNoPublicada() {
        mockSiteAndOrg();

        // Schedule existe pero currentPublicationId es null (o no existe schedule)
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        MyWeeklyScheduleView result = useCase.execute(orgId, actorUserId, myEmployeeId, weekStart);

        assertThat(result).isNotNull();
        assertThat(result.scheduleStatus()).isEqualTo(MyScheduleStatus.UNPUBLISHED);
        assertThat(result.publicationNumber()).isNull();
        assertThat(result.publishedAt()).isNull();
        assertThat(result.totalPlannedMinutes()).isZero();
        assertThat(result.shifts()).isEmpty();
    }

    @Test
    @DisplayName("Colaborador consulta semana publicada vacía (DEC-03 -> PUBLISHED_EMPTY)")
    void colaboradorConsultaSemanaPublicadaVaciaDEC03() {
        mockSiteAndOrg();

        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, UUID.randomUUID(),
                ZoneId.of("America/Bogota"), com.turnoshift.schedule.domain.PublicationOrigin.INICIAL,
                UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.findCurrentPublication(orgId, scheduleId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of());

        MyWeeklyScheduleView result = useCase.execute(orgId, actorUserId, myEmployeeId, weekStart);

        assertThat(result).isNotNull();
        assertThat(result.scheduleStatus()).isEqualTo(MyScheduleStatus.PUBLISHED_EMPTY);
        assertThat(result.publicationNumber()).isEqualTo(1);
        assertThat(result.totalPlannedMinutes()).isZero();
        assertThat(result.shifts()).isEmpty();
    }

    @Test
    @DisplayName("Rechazo 403 EMPLOYEE_LINK_REQUIRED si usuario carece de empleado vinculado")
    void rechazoSiUsuarioCareceDeEmpleadoVinculado403() {
        assertThatThrownBy(() -> useCase.execute(orgId, actorUserId, null, weekStart))
                .isInstanceOf(EmployeeLinkRequiredException.class);
    }

    @Test
    @DisplayName("Rechazo 400 si weekStart no es lunes canónico")
    void rechazoSiFechaNoEsLunesCanonico400() {
        LocalDate tuesday = LocalDate.of(2026, 9, 22);

        assertThatThrownBy(() -> useCase.execute(orgId, actorUserId, myEmployeeId, tuesday))
                .isInstanceOf(InvalidScheduleWeekStartException.class);
    }

    @Test
    @DisplayName("Colaborador visualiza las pausas planificadas de su turno publicado con categoría, intervalo y computabilidad")
    void colaboradorConsultaSemanaPublicadaConPausasPlanificadas() {
        mockSiteAndOrg();

        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, UUID.randomUUID(),
                ZoneId.of("America/Bogota"), com.turnoshift.schedule.domain.PublicationOrigin.INICIAL,
                UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.findCurrentPublication(orgId, scheduleId)).thenReturn(Optional.of(pub));

        com.turnoshift.schedule.domain.PlannedBreak pb1 = new com.turnoshift.schedule.domain.PlannedBreak(
                UUID.randomUUID(),
                "DESCANSO_PRINCIPAL",
                Instant.parse("2026-09-21T17:00:00Z"),
                Instant.parse("2026-09-21T17:45:00Z"),
                false,
                true
        );
        com.turnoshift.schedule.domain.PlannedBreak pb2 = new com.turnoshift.schedule.domain.PlannedBreak(
                UUID.randomUUID(),
                "PAUSA_OPERATIVA",
                Instant.parse("2026-09-21T19:00:00Z"),
                Instant.parse("2026-09-21T19:15:00Z"),
                true,
                false
        );

        PublishedShiftRecord myShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), scheduleId, weekStart, myEmployeeId, positionId,
                ShiftInterval.of(Instant.parse("2026-09-21T13:00:00Z"), Instant.parse("2026-09-21T21:00:00Z")),
                "Mi Nombre", "Cajero", siteId, "Sede Centro", List.of(pb1, pb2)
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(myShift));

        MyWeeklyScheduleView result = useCase.execute(orgId, actorUserId, myEmployeeId, weekStart);

        assertThat(result).isNotNull();
        assertThat(result.scheduleStatus()).isEqualTo(MyScheduleStatus.PUBLISHED);
        assertThat(result.shifts()).hasSize(1);

        MyPublishedShiftItem item = result.shifts().get(0);
        assertThat(item.plannedBreaks()).hasSize(2);

        com.turnoshift.schedule.domain.PlannedBreak b1 = item.plannedBreaks().get(0);
        assertThat(b1.breakType()).isEqualTo("DESCANSO_PRINCIPAL");
        assertThat(b1.isComputable()).isFalse();
        assertThat(b1.reducesCoverage()).isTrue();
        assertThat(b1.breakStart()).isEqualTo(Instant.parse("2026-09-21T17:00:00Z"));
        assertThat(b1.breakEnd()).isEqualTo(Instant.parse("2026-09-21T17:45:00Z"));

        com.turnoshift.schedule.domain.PlannedBreak b2 = item.plannedBreaks().get(1);
        assertThat(b2.breakType()).isEqualTo("PAUSA_OPERATIVA");
        assertThat(b2.isComputable()).isTrue();
        assertThat(b2.reducesCoverage()).isFalse();
        assertThat(b2.breakStart()).isEqualTo(Instant.parse("2026-09-21T19:00:00Z"));
        assertThat(b2.breakEnd()).isEqualTo(Instant.parse("2026-09-21T19:15:00Z"));
    }

    @Test
    @DisplayName("Conserva snapshot histórico de puesto y expone nombre actual del catálogo")
    void conservaSnapshotHistoricoYExponeNombreActualDelCatalogo() {
        mockSiteAndOrg();

        com.turnoshift.team.domain.PositionRepository positionRepository =
                org.mockito.Mockito.mock(com.turnoshift.team.domain.PositionRepository.class);
        GetMyWeeklyScheduleUseCase useCaseWithCatalog = new GetMyWeeklyScheduleUseCase(
                scheduleRepository,
                publicationRepository,
                organizationConfigurationRepository,
                null,
                positionRepository
        );

        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, UUID.randomUUID(),
                ZoneId.of("America/Bogota"), com.turnoshift.schedule.domain.PublicationOrigin.INICIAL,
                UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.findCurrentPublication(orgId, scheduleId)).thenReturn(Optional.of(pub));

        when(positionRepository.findAll(orgId, null)).thenReturn(List.of(
                new com.turnoshift.team.domain.Position(
                        positionId, orgId, "COCINA", "Cocina", true, 1L, now, now
                )
        ));

        PublishedShiftRecord myShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), myEmployeeId, positionId,
                Instant.parse("2026-09-21T13:00:00Z"), Instant.parse("2026-09-21T21:00:00Z"),
                "Mi Nombre", "Mantenimiento", scheduleId, weekStart
        );
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(myShift));

        MyWeeklyScheduleView result = useCaseWithCatalog.execute(orgId, actorUserId, myEmployeeId, weekStart);

        assertThat(result.shifts()).hasSize(1);
        assertThat(result.shifts().get(0).positionName()).isEqualTo("Mantenimiento");
        assertThat(result.shifts().get(0).currentPositionName()).isEqualTo("Cocina");
    }
}
