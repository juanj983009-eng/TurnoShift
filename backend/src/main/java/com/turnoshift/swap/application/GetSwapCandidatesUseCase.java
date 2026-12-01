package com.turnoshift.swap.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapCandidateRecord;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetSwapCandidatesUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public GetSwapCandidatesUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<SwapCandidateRecord> execute(
            UUID organizationId,
            UUID requesterEmployeeId,
            UUID sourceAssignmentId,
            Instant from,
            Instant toExclusive
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requesterEmployeeId, "requesterEmployeeId no puede ser nulo");
        Objects.requireNonNull(sourceAssignmentId, "sourceAssignmentId no puede ser nulo");

        ActiveSiteView activeSite = organizationConfigurationRepository.findActiveSiteByOrganizationId(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organización no tiene sede activa"));

        Instant now = Instant.now(clock);
        Instant effectiveFrom = from != null ? from : now;
        Instant effectiveTo = toExclusive != null ? toExclusive : effectiveFrom.plus(Duration.ofDays(92));

        // Buscar el turno de origen dentro de un intervalo razonable alrededor del turno
        Instant searchStart = now.minus(Duration.ofDays(1));
        Instant searchEnd = now.plus(Duration.ofDays(92));
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsInInterval(
                organizationId, activeSite.id(), searchStart, searchEnd
        );

        PublishedShiftRecord sourceShift = publishedShifts.stream()
                .filter(s -> s.assignmentId().equals(sourceAssignmentId))
                .findFirst()
                .orElseThrow(() -> new InvalidSwapActionException("El turno de origen no se encuentra publicado"));

        if (!sourceShift.employeeId().equals(requesterEmployeeId)) {
            throw new InvalidSwapActionException("El turno de origen no pertenece al colaborador solicitante");
        }
        if (!sourceShift.startsAt().isAfter(now)) {
            throw new InvalidSwapActionException("No se puede proponer un intercambio sobre un turno que ya ha iniciado o finalizado");
        }

        return swapRequestRepository.findEligibleCandidates(
                organizationId,
                sourceAssignmentId,
                sourceShift.positionId(),
                activeSite.id(),
                requesterEmployeeId,
                effectiveFrom,
                effectiveTo
        );
    }
}
