package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetSwapDetailUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public GetSwapDetailUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this(swapRequestRepository, publicationRepository, jdbcTemplate, Clock.systemUTC());
    }

    @Autowired
    public GetSwapDetailUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            JdbcTemplate jdbcTemplate,
            Clock clock
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public SwapDetailView execute(UUID organizationId, UUID currentUserId, String currentUserRole, UUID swapId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(currentUserId, "currentUserId no puede ser nulo");
        Objects.requireNonNull(currentUserRole, "currentUserRole no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        Instant now = Instant.now(clock);
        swapRequestRepository.expireOverduePendingSwaps(organizationId, now);
        SwapRequest swap = swapRequestRepository.findById(organizationId, swapId)
                .orElseThrow(() -> new SwapNotFoundException(swapId));

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(currentUserRole) || "ADMINISTRADOR".equalsIgnoreCase(currentUserRole);
        if (!isSupervisorOrAdmin && !swap.isParticipant(currentUserId)) {
            throw new InvalidSwapActionException("No tienes permiso para consultar esta solicitud de intercambio");
        }

        // Consultar turnos
        List<PublishedShiftRecord> sourceShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, swap.sourcePublicationId()
        );
        List<PublishedShiftRecord> targetShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, swap.targetPublicationId()
        );

        PublishedShiftRecord sourceRecord = sourceShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.sourceAssignmentId()) && s.assignmentRevisionId().equals(swap.sourceRevisionId()))
                .findFirst()
                .orElse(null);

        PublishedShiftRecord targetRecord = targetShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.targetAssignmentId()) && s.assignmentRevisionId().equals(swap.targetRevisionId()))
                .findFirst()
                .orElse(null);

        // Nombres de los usuarios
        Map<UUID, String> userNames = findUserDisplayNames(organizationId, List.of(swap.requesterUserId(), swap.recipientUserId()));

        List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
        List<SwapAction> actions = swap.computeAvailableActions(currentUserId, currentUserRole, now);

        SwapDetailView.SwapShiftItemView sourceView = sourceRecord == null ? null : new SwapDetailView.SwapShiftItemView(
                sourceRecord.assignmentId(),
                sourceRecord.assignmentRevisionId(),
                sourceRecord.scheduleId(),
                sourceRecord.employeeId(),
                sourceRecord.employeeNameSnapshot(),
                sourceRecord.positionId(),
                sourceRecord.positionNameSnapshot(),
                sourceRecord.startsAt(),
                sourceRecord.endsAt()
        );

        SwapDetailView.SwapShiftItemView targetView = targetRecord == null ? null : new SwapDetailView.SwapShiftItemView(
                targetRecord.assignmentId(),
                targetRecord.assignmentRevisionId(),
                targetRecord.scheduleId(),
                targetRecord.employeeId(),
                targetRecord.employeeNameSnapshot(),
                targetRecord.positionId(),
                targetRecord.positionNameSnapshot(),
                targetRecord.startsAt(),
                targetRecord.endsAt()
        );

        return new SwapDetailView(
                swap.id(),
                swap.status(),
                swap.lockVersion(),
                swap.expiresAt(),
                swap.resolvedAt(),
                swap.resolutionCode(),
                swap.resolutionNote(),
                swap.requesterUserId(),
                userNames.getOrDefault(swap.requesterUserId(), "Solicitante"),
                swap.recipientUserId(),
                userNames.getOrDefault(swap.recipientUserId(), "Destinatario"),
                sourceView,
                targetView,
                actions,
                events
        );
    }

    private Map<UUID, String> findUserDisplayNames(UUID organizationId, List<UUID> userIds) {
        if (userIds.isEmpty()) return Map.of();
        String sql = "SELECT id, display_name FROM app_users WHERE organization_id = ? AND id IN (" +
                String.join(",", userIds.stream().map(id -> "?").toList()) + ")";

        Object[] params = new Object[userIds.size() + 1];
        params[0] = organizationId;
        for (int i = 0; i < userIds.size(); i++) {
            params[i + 1] = userIds.get(i);
        }

        Map<UUID, String> map = new HashMap<>();
        jdbcTemplate.query(sql, (rs) -> {
            map.put(UUID.fromString(rs.getString("id")), rs.getString("display_name"));
        }, params);
        return map;
    }
}
