package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso para la consulta personal del horario semanal publicado de un colaborador.
 * Garantiza aislamiento estricto: el colaborador únicamente visualiza sus propios turnos en publicaciones vigentes,
 * consolidando todas sus sedes autorizadas activas sin acceso a borradores, turnos de terceros ni notas privadas.
 */
@Service
public class GetMyWeeklyScheduleUseCase {

    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final SiteManagementRepository siteManagementRepository;
    private final PositionRepository positionRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public GetMyWeeklyScheduleUseCase(
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            SiteManagementRepository siteManagementRepository,
            PositionRepository positionRepository
    ) {
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.siteManagementRepository = siteManagementRepository;
        this.positionRepository = positionRepository;
    }

    public GetMyWeeklyScheduleUseCase(
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            SiteManagementRepository siteManagementRepository
    ) {
        this(scheduleRepository, publicationRepository, organizationConfigurationRepository, siteManagementRepository, null);
    }

    public GetMyWeeklyScheduleUseCase(
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository
    ) {
        this(scheduleRepository, publicationRepository, organizationConfigurationRepository, null, null);
    }

    @Transactional(readOnly = true)
    public MyWeeklyScheduleView execute(
            UUID organizationId,
            UUID actorUserId,
            UUID employeeId,
            LocalDate weekStart
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        if (weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new InvalidScheduleWeekStartException(
                    "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart
            );
        }

        if (employeeId == null) {
            throw new EmployeeLinkRequiredException(
                    "Se requiere un colaborador vinculado a la cuenta para consultar el horario personal (HTTP 403)"
            );
        }

        ActiveSiteView defaultSite = organizationConfigurationRepository.findActiveSiteByOrganizationId(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Sede activa no encontrada para la organización: " + organizationId));
        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        LocalDate weekEndExclusive = weekStart.plusDays(7);

        // Resolver sedes autorizadas activas del colaborador
        record SiteRef(UUID id, String name) {}
        List<SiteRef> employeeSites = new ArrayList<>();

        if (siteManagementRepository != null) {
            List<EmployeeSiteAuthorizationItem> auths = siteManagementRepository.getEmployeeAuthorizations(organizationId, employeeId);
            for (EmployeeSiteAuthorizationItem a : auths) {
                if (a.isActive()) {
                    employeeSites.add(new SiteRef(a.siteId(), a.siteName()));
                }
            }
            if (employeeSites.isEmpty()) {
                UUID homeSiteId = siteManagementRepository.getEmployeeHomeSiteId(organizationId, employeeId).orElse(null);
                if (homeSiteId != null) {
                    siteManagementRepository.findSiteById(organizationId, homeSiteId)
                            .filter(Site::isActive)
                            .ifPresent(s -> employeeSites.add(new SiteRef(s.id(), s.name())));
                }
            }
        }

        if (employeeSites.isEmpty()) {
            employeeSites.add(new SiteRef(defaultSite.id(), defaultSite.name()));
        }

        Map<UUID, String> currentPositionNames = new HashMap<>();
        if (positionRepository != null) {
            for (Position p : positionRepository.findAll(organizationId, null)) {
                currentPositionNames.put(p.id(), p.name());
            }
        }

        boolean anySitePublished = false;
        List<MyPublishedShiftItem> allMyShifts = new ArrayList<>();
        Integer latestPublicationNumber = null;
        Instant latestPublishedAt = null;

        for (SiteRef targetSite : employeeSites) {
            Optional<Schedule> scheduleOpt = scheduleRepository.findBySiteAndWeek(organizationId, targetSite.id(), weekStart);
            if (scheduleOpt.isPresent() && scheduleOpt.get().isPublished()) {
                anySitePublished = true;
                Schedule schedule = scheduleOpt.get();
                SchedulePublication publication = publicationRepository.findCurrentPublication(organizationId, schedule.id())
                        .orElse(null);

                if (publication != null) {
                    if (latestPublicationNumber == null || publication.publicationNumber() > latestPublicationNumber) {
                        latestPublicationNumber = publication.publicationNumber();
                    }
                    if (latestPublishedAt == null || publication.publishedAt().isAfter(latestPublishedAt)) {
                        latestPublishedAt = publication.publishedAt();
                    }
                }

                List<PublishedShiftRecord> shiftsInPub = publicationRepository.findPublishedShiftsByPublicationId(
                        organizationId,
                        schedule.currentPublicationId()
                );

                for (PublishedShiftRecord s : shiftsInPub) {
                    if (s.employeeId().equals(employeeId)) {
                        allMyShifts.add(new MyPublishedShiftItem(
                                s.assignmentId(),
                                s.startsAt(),
                                s.endsAt(),
                                s.durationMinutes(),
                                s.positionNameSnapshot(),
                                currentPositionNames.get(s.positionId()),
                                targetSite.id(),
                                targetSite.name(),
                                s.plannedBreaks()
                        ));
                    }
                }
            }
        }

        if (!anySitePublished) {
            return new MyWeeklyScheduleView(
                    weekStart,
                    weekEndExclusive,
                    employeeSites.size() == 1 ? employeeSites.get(0).name() : defaultSite.name(),
                    org.timezoneId(),
                    MyScheduleStatus.UNPUBLISHED,
                    null,
                    null,
                    0,
                    List.of()
            );
        }

        allMyShifts.sort(Comparator.comparing(MyPublishedShiftItem::startsAt));

        MyScheduleStatus status = allMyShifts.isEmpty()
                ? MyScheduleStatus.PUBLISHED_EMPTY
                : MyScheduleStatus.PUBLISHED;

        int totalPlannedMinutes = allMyShifts.stream()
                .mapToInt(MyPublishedShiftItem::durationMinutes)
                .sum();

        String displayName = employeeSites.size() == 1 ? employeeSites.get(0).name() : defaultSite.name();

        return new MyWeeklyScheduleView(
                weekStart,
                weekEndExclusive,
                displayName,
                org.timezoneId(),
                status,
                latestPublicationNumber,
                latestPublishedAt,
                totalPlannedMinutes,
                allMyShifts
        );
    }
}
