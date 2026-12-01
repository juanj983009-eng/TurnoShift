package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.SchedulePublicationChangedException;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas unitarias de GetWeeklyScheduleUseCase: extracción atómica para exportación y coherencia concurrente")
class GetWeeklyScheduleUseCaseTest {

    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private PlanningContextSnapshotPort snapshotPort;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;

    private GetWeeklyScheduleUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes 9
    private final ZoneId zoneBogota = ZoneId.of("America/Bogota");
    private final UUID policyVersionId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-09T08:00:00Z");

    @BeforeEach
    void setUp() {
        useCase = new GetWeeklyScheduleUseCase(
                scheduleRepository,
                draftRepository,
                publicationRepository,
                snapshotPort,
                organizationConfigurationRepository
        );
    }

    @Test
    @DisplayName("Punto 5: getWeeklyScheduleForExport retorna datos completos cuando la publicación esperada coincide")
    void getWeeklyScheduleForExport_successWhenExpectedPublicationMatches() {
        UUID scheduleId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        Schedule prevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);
        SchedulePublication prevPub = new SchedulePublication(
                prevPubId, orgId, prevSchedId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of());

        // Semana previa identificada una sola vez
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        when(publicationRepository.findById(orgId, prevPubId)).thenReturn(Optional.of(prevPub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPubId)).thenReturn(List.of());

        // Recomprobación de concurrencia en ambas publicaciones
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(scheduleRepository.findById(orgId, prevSchedId)).thenReturn(Optional.of(prevSchedule));

        Optional<WeeklyScheduleExportData> result = useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, pubId);

        assertThat(result).isPresent();
        assertThat(result.get().publication()).isEqualTo(pub);
        assertThat(result.get().previousPublication()).isEqualTo(prevPub);
        assertThat(result.get().schedule()).isEqualTo(schedule);
    }

    @Test
    @DisplayName("Punto 5: Si expectedPublicationId ya no coincide con la versión vigente, lanza SchedulePublicationChangedException (conflicto)")
    void getWeeklyScheduleForExport_throwsConflictWhenExpectedPublicationDiffers() {
        UUID scheduleId = UUID.randomUUID();
        UUID currentPubId = UUID.randomUUID();
        UUID expectedPubId = UUID.randomUUID(); // Versión obsoleta que esperaba el cliente

        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, currentPubId, 2L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, expectedPubId))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("no coincide con la versión publicada oficial vigente");
    }

    @Test
    @DisplayName("Punto 5: Detección de concurrencia: si la publicación cambió durante la lectura, lanza conflicto")
    void getWeeklyScheduleForExport_detectsConcurrentPublicationDuringRead() {
        UUID scheduleId = UUID.randomUUID();
        UUID pub1Id = UUID.randomUUID();
        UUID pub2Id = UUID.randomUUID();

        // 1. Lectura inicial con publicación 1 y lockVersion 1
        Schedule initialSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pub1Id, 1L, now, now);
        SchedulePublication pub1 = new SchedulePublication(
                pub1Id, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(initialSchedule));
        when(publicationRepository.findById(orgId, pub1Id)).thenReturn(Optional.of(pub1));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pub1Id)).thenReturn(List.of());
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart.minusDays(7))).thenReturn(Optional.empty());

        // 2. Re-comprobación concurrente: otro hilo publicó versión 2 (lockVersion pasa a 2)
        Schedule concurrentlyModifiedSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pub2Id, 2L, now, now);
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(concurrentlyModifiedSchedule));

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("fue modificada concurrentemente");
    }

    @Test
    @DisplayName("Punto 2: Detección de concurrencia en la semana anterior: si la semana previa cambió durante la lectura, lanza conflicto")
    void getWeeklyScheduleForExport_detectsConcurrentPublicationInPreviousWeek() {
        UUID scheduleId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPub1Id = UUID.randomUUID();
        UUID prevPub2Id = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        Schedule prevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPub1Id, 1L, now, now);
        SchedulePublication prevPub1 = new SchedulePublication(
                prevPub1Id, orgId, prevSchedId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of());

        // Lectura inicial de la semana anterior
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        when(publicationRepository.findById(orgId, prevPub1Id)).thenReturn(Optional.of(prevPub1));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPub1Id)).thenReturn(List.of());

        // Recomprobación: el horario actual sigue intacto, pero el de la semana anterior fue modificado concurrentemente (lockVersion 2)
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(currentSchedule));
        Schedule concurrentlyModifiedPrevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPub2Id, 2L, now, now);
        when(scheduleRepository.findById(orgId, prevSchedId)).thenReturn(Optional.of(concurrentlyModifiedPrevSchedule));

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("semana anterior fue modificada concurrentemente");
    }

    @Test
    @DisplayName("Concurrencia: si la semana anterior no existía al iniciar la lectura pero se publica antes de terminarla, lanza conflicto")
    void getWeeklyScheduleForExport_detectsConcurrentPublicationWhenPreviousWeekPublishedDuringRead() {
        UUID scheduleId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of());

        // Al inicio de la lectura: la semana anterior no existe
        // Al terminar la lectura: la semana anterior aparece publicada
        Schedule newlyPublishedPrevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart))
                .thenReturn(Optional.empty(), Optional.of(newlyPublishedPrevSchedule));

        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(currentSchedule));

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("La semana anterior fue publicada concurrentemente");
    }

    @Test
    @DisplayName("Concurrencia: si la semana anterior estaba sin publicar al iniciar la lectura pero se publica antes de terminarla, lanza conflicto")
    void getWeeklyScheduleForExport_detectsConcurrentPublicationWhenPreviousWeekDraftPublishedDuringRead() {
        UUID scheduleId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of());

        // Al inicio de la lectura: la semana anterior existe pero NO está publicada (borrador)
        Schedule unpublishedPrevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, null, 0L, now, now);
        // Al terminar la lectura: la semana anterior aparece publicada
        Schedule newlyPublishedPrevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart))
                .thenReturn(Optional.of(unpublishedPrevSchedule), Optional.of(newlyPublishedPrevSchedule));

        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(currentSchedule));

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("La semana anterior fue publicada concurrentemente");
    }

    @Test
    @DisplayName("Coherencia: si la publicación identificada de la semana anterior no se encuentra por su ID, lanza conflicto sin recurrir a otra")
    void getWeeklyScheduleForExport_throwsConflictWhenPreviousPublicationNotFoundById() {
        UUID scheduleId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        Schedule prevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of());

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        // No se encuentra la publicación por su ID identificado -> no debe recurrir a findCurrentPublication ni continuar silenciosamente
        when(publicationRepository.findById(orgId, prevPubId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null))
                .isInstanceOf(SchedulePublicationChangedException.class)
                .hasMessageContaining("No se encontró la publicación oficial de la semana anterior identificada");
    }

    @Test
    @DisplayName("Punto 5: Si el horario no está publicado, retorna Optional.empty()")
    void getWeeklyScheduleForExport_returnsEmptyWhenUnpublished() {
        UUID scheduleId = UUID.randomUUID();
        Schedule unpublishedSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(unpublishedSchedule));

        Optional<WeeklyScheduleExportData> result = useCase.getWeeklyScheduleForExport(orgId, siteId, weekStart, null);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Punto 4: findIncomingFrontierShifts solo obtiene turnos publicados de la semana anterior que cruzan la frontera de entrada (RN-054)")
    void findIncomingFrontierShifts_onlyReturnsShiftsCrossingMondayBoundary() {
        UUID prevSchedId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        LocalDate prevWeekStart = weekStart.minusDays(7);

        Schedule prevSchedule = new Schedule(prevSchedId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);
        SchedulePublication prevPub = new SchedulePublication(
                prevPubId, orgId, prevSchedId, 1, null, policyVersionId,
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        when(publicationRepository.findById(orgId, prevPubId)).thenReturn(Optional.of(prevPub));

        // Límite de inicio de semana: Lunes 9 Noviembre 2026 00:00:00 en Bogotá
        Instant mondayBoundary = ZonedDateTime.of(2026, 11, 9, 0, 0, 0, 0, zoneBogota).toInstant();

        // Turno 1: Domingo 8 de 22:00 a Lunes 9 06:00 (Cruza la frontera de entrada: startsBefore, endsAfter)
        Instant sunStart = ZonedDateTime.of(2026, 11, 8, 22, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 6, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord incomingShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), prevSchedId, prevWeekStart,
                UUID.randomUUID(), UUID.randomUUID(), ShiftInterval.of(sunStart, monEnd),
                "Operador Nocturno", "Puesto Noche"
        );

        // Turno 2: Domingo 8 de 14:00 a 22:00 (Terminó antes del lunes: endsAt <= boundary -> NO cruza)
        Instant sunStart2 = ZonedDateTime.of(2026, 11, 8, 14, 0, 0, 0, zoneBogota).toInstant();
        Instant sunEnd2 = ZonedDateTime.of(2026, 11, 8, 22, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord regularSundayShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), prevSchedId, prevWeekStart,
                UUID.randomUUID(), UUID.randomUUID(), ShiftInterval.of(sunStart2, sunEnd2),
                "Operador Diurno", "Puesto Día"
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPubId))
                .thenReturn(List.of(incomingShift, regularSundayShift));

        List<PublishedShiftRecord> result = useCase.findIncomingFrontierShifts(orgId, siteId, weekStart, zoneBogota);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst()).isEqualTo(incomingShift);
    }
}
