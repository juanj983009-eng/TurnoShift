package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.SchedulePublicationChangedException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso para la consulta integral de la semana, sus borradores/publicaciones
 * y la extracción atómica y coherente para la exportación de horarios (RN-053, RN-054, RN-055).
 */
@Service
public class GetWeeklyScheduleUseCase {

    private final ScheduleRepository scheduleRepository;
    private final ScheduleDraftRepository draftRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;

    public GetWeeklyScheduleUseCase(
            ScheduleRepository scheduleRepository,
            ScheduleDraftRepository draftRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository
    ) {
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public WeeklyScheduleStateView execute(UUID organizationId, UUID siteId, LocalDate weekStart) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        if (weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new InvalidScheduleWeekStartException(
                    "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart
            );
        }

        Optional<Schedule> scheduleOpt = scheduleRepository.findBySiteAndWeek(organizationId, siteId, weekStart);
        PolicyVersionSnapshot currentPolicy = snapshotPort.findActivePolicySnapshot(organizationId).orElse(null);

        if (scheduleOpt.isEmpty()) {
            return new WeeklyScheduleStateView(null, null, List.of(), null, false, currentPolicy);
        }

        Schedule schedule = scheduleOpt.get();
        SchedulePublication currentPublication = null;
        List<PublishedShiftRecord> publishedShifts = List.of();

        if (schedule.isPublished()) {
            currentPublication = publicationRepository.findById(organizationId, schedule.currentPublicationId())
                    .or(() -> publicationRepository.findCurrentPublication(organizationId, schedule.id()))
                    .orElse(null);
            if (currentPublication != null) {
                publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(organizationId, currentPublication.id());
            }
        }

        Optional<ScheduleDraft> openDraftOpt = draftRepository.findOpenDraftBySchedule(organizationId, schedule.id());
        ScheduleDraft activeDraft = openDraftOpt.orElse(null);
        boolean isDraftOutdated = activeDraft != null
                && activeDraft.basePublicationId() != null
                && !Objects.equals(activeDraft.basePublicationId(), schedule.currentPublicationId());

        return new WeeklyScheduleStateView(schedule, currentPublication, publishedShifts, activeDraft, isDraftOutdated, currentPolicy);
    }

    /**
     * Consulta la publicación oficial vigente de la semana anterior si existe y está publicada.
     */
    @Transactional(readOnly = true)
    public Optional<SchedulePublication> findPreviousPublication(UUID organizationId, UUID siteId, LocalDate weekStart) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        LocalDate prevWeekStart = weekStart.minusDays(7);
        return scheduleRepository.findBySiteAndWeek(organizationId, siteId, prevWeekStart)
                .filter(Schedule::isPublished)
                .flatMap(s -> publicationRepository.findById(organizationId, s.currentPublicationId())
                        .or(() -> publicationRepository.findCurrentPublication(organizationId, s.id())));
    }

    /**
     * Consulta los turnos publicados de la semana anterior que cruzan hacia el inicio de la semana
     * indicada (frontera de entrada), conforme a la regla RN-054.
     */
    @Transactional(readOnly = true)
    public List<PublishedShiftRecord> findIncomingFrontierShifts(UUID organizationId, UUID siteId, LocalDate weekStart, ZoneId timeZone) {
        Objects.requireNonNull(timeZone, "timeZone no puede ser nulo");
        Instant weekStartBoundary = weekStart.atStartOfDay(timeZone).toInstant();
        Optional<SchedulePublication> prevPubOpt = findPreviousPublication(organizationId, siteId, weekStart);
        if (prevPubOpt.isEmpty()) {
            return List.of();
        }
        SchedulePublication prevPub = prevPubOpt.get();
        return publicationRepository.findPublishedShiftsByPublicationId(organizationId, prevPub.id())
                .stream()
                .filter(s -> s.interval().endsAt().isAfter(weekStartBoundary) && s.interval().startsAt().isBefore(weekStartBoundary))
                .toList();
    }

    /**
     * Consulta de forma atómica y coherente la publicación oficial y sus asignaciones para exportación Excel,
     * verificando que coincida con la versión esperada (si se especifica) y protegiendo contra
     * lecturas concurrentes inconsistentes o modificaciones en vuelo en ambas semanas (RN-055).
     *
     * <p>Reglas de coherencia de la semana anterior:
     * <ul>
     *   <li>Lee una sola publicación anterior identificada y obtiene sus turnos usando ese mismo ID;
     *       no la resuelve dos veces de forma independiente.</li>
     *   <li>Verifica la ausencia de modificaciones concurrentes tanto en el contenedor semanal actual
     *       como en el contenedor de la semana anterior antes y después de leer los turnos.</li>
     * </ul>
     *
     * @param organizationId        Identificador de la organización.
     * @param siteId                Identificador de la sede activa.
     * @param weekStart             Lunes de inicio de la semana.
     * @param expectedPublicationId Versión de publicación esperada por el cliente (opcional).
     * @return Contenedor con la publicación oficial y sus asignaciones, o Optional.empty() si no existe publicación.
     * @throws SchedulePublicationChangedException si la versión esperada no coincide o alguna publicación cambió concurrentemente.
     */
    @Transactional(readOnly = true)
    public Optional<WeeklyScheduleExportData> getWeeklyScheduleForExport(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            UUID expectedPublicationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        if (weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new InvalidScheduleWeekStartException(
                    "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart
            );
        }

        LocalDate prevWeekStart = weekStart.minusDays(7);

        // 1. Lectura de los contenedores semanales al inicio de la lectura (establece la línea base de ambas semanas)
        Optional<Schedule> scheduleOpt = scheduleRepository.findBySiteAndWeek(organizationId, siteId, weekStart);
        if (scheduleOpt.isEmpty() || !scheduleOpt.get().isPublished()) {
            return Optional.empty();
        }

        Schedule schedule = scheduleOpt.get();
        UUID currentPubId = schedule.currentPublicationId();
        long initialScheduleLockVersion = schedule.lockVersion();

        Optional<Schedule> initialPrevScheduleOpt = scheduleRepository.findBySiteAndWeek(organizationId, siteId, prevWeekStart);
        boolean prevInitiallyPublished = initialPrevScheduleOpt.isPresent() && initialPrevScheduleOpt.get().isPublished();
        UUID initialPrevPubId = prevInitiallyPublished ? initialPrevScheduleOpt.get().currentPublicationId() : null;
        long initialPrevLockVersion = prevInitiallyPublished ? initialPrevScheduleOpt.get().lockVersion() : -1;

        // 2. Verificación de versión esperada (RN-055)
        if (expectedPublicationId != null && !Objects.equals(currentPubId, expectedPublicationId)) {
            throw new SchedulePublicationChangedException(
                    "La versión esperada de la publicación (" + expectedPublicationId +
                            ") no coincide con la versión publicada oficial vigente (" + currentPubId + ")."
            );
        }

        // 3. Lectura de la publicación oficial actual identificada por su ID (sin fallback que recurra a otra publicación)
        SchedulePublication publication = publicationRepository.findById(organizationId, currentPubId)
                .orElseThrow(() -> new SchedulePublicationChangedException(
                        "No se encontró la publicación oficial del horario identificada (" + currentPubId + ")."
                ));

        if (!Objects.equals(publication.id(), currentPubId)) {
            throw new SchedulePublicationChangedException(
                    "La publicación oficial recuperada no coincide con el identificador esperado (" + currentPubId + ")."
            );
        }

        // 4. Lectura de los turnos de la publicación actual usando exactamente su ID verificado
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId,
                publication.id()
        );

        // 5. Coherencia de la semana anterior:
        // Si estaba publicada al inicio de la lectura, leer exactamente esa publicación identificada y obtener
        // sus turnos usando ese mismo ID (sin doble resolución ni recurrir silenciosamente a otra versión).
        SchedulePublication prevPublication = null;
        List<PublishedShiftRecord> incomingFrontierShifts = List.of();

        if (prevInitiallyPublished) {
            prevPublication = publicationRepository.findById(organizationId, initialPrevPubId)
                    .orElseThrow(() -> new SchedulePublicationChangedException(
                            "No se encontró la publicación oficial de la semana anterior identificada (" + initialPrevPubId + ")."
                    ));

            if (!Objects.equals(prevPublication.id(), initialPrevPubId)) {
                throw new SchedulePublicationChangedException(
                        "La publicación oficial de la semana anterior recuperada no coincide con el identificador esperado (" + initialPrevPubId + ")."
                );
            }

            ZoneId timeZone = publication.timezoneIdSnapshot();
            Instant weekStartBoundary = weekStart.atStartOfDay(timeZone).toInstant();

            List<PublishedShiftRecord> allPrevShifts = publicationRepository.findPublishedShiftsByPublicationId(
                    organizationId,
                    prevPublication.id()
            );

            incomingFrontierShifts = allPrevShifts.stream()
                    .filter(s -> s.interval().endsAt().isAfter(weekStartBoundary) && s.interval().startsAt().isBefore(weekStartBoundary))
                    .toList();
        }

        // 6. Detección de modificaciones concurrentes en AMBAS semanas durante la lectura (RN-055):
        // a) Comprobar semana actual:
        Optional<Schedule> recheckCurrentOpt = scheduleRepository.findById(organizationId, schedule.id());
        if (recheckCurrentOpt.isEmpty()
                || !Objects.equals(recheckCurrentOpt.get().currentPublicationId(), publication.id())
                || recheckCurrentOpt.get().lockVersion() != initialScheduleLockVersion) {
            throw new SchedulePublicationChangedException(
                    "La publicación oficial del horario fue modificada concurrentemente durante la lectura para exportación."
            );
        }

        // b) Comprobar semana anterior:
        if (prevInitiallyPublished) {
            // Si estaba publicada al inicio, verificar que siga siendo exactamente la misma publicación y versión
            Optional<Schedule> recheckPrevOpt = scheduleRepository.findById(organizationId, initialPrevScheduleOpt.get().id());
            if (recheckPrevOpt.isEmpty()
                    || !Objects.equals(recheckPrevOpt.get().currentPublicationId(), initialPrevPubId)
                    || recheckPrevOpt.get().lockVersion() != initialPrevLockVersion) {
                throw new SchedulePublicationChangedException(
                        "La publicación oficial de la semana anterior fue modificada concurrentemente durante la lectura de turnos de frontera."
                );
            }
        } else {
            // Si al iniciar la lectura la semana anterior no existía o no estaba publicada,
            // verificar que no haya aparecido o sido publicada concurrentemente antes de terminar.
            // Esto evita omitir silenciosamente turnos entrantes publicados mientras se leía el reporte.
            Optional<Schedule> recheckPrevOpt = scheduleRepository.findBySiteAndWeek(organizationId, siteId, prevWeekStart);
            if (recheckPrevOpt.isPresent() && recheckPrevOpt.get().isPublished()) {
                throw new SchedulePublicationChangedException(
                        "La semana anterior fue publicada concurrentemente durante la lectura de la exportación."
                );
            }
        }

        return Optional.of(new WeeklyScheduleExportData(
                schedule,
                publication,
                publishedShifts,
                incomingFrontierShifts,
                prevPublication
        ));
    }
}
