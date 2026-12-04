package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class GetMySwapsUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public GetMySwapsUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this(swapRequestRepository, publicationRepository, jdbcTemplate, Clock.systemUTC());
    }

    @Autowired
    public GetMySwapsUseCase(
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
    public List<SwapDetailView> execute(UUID organizationId, UUID currentUserId, String currentUserRole) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(currentUserId, "currentUserId no puede ser nulo");

        Instant now = Instant.now(clock);
        swapRequestRepository.expireOverduePendingSwaps(organizationId, now);
        List<SwapRequest> swaps = swapRequestRepository.findByUser(organizationId, currentUserId);
        if (swaps.isEmpty()) {
            return List.of();
        }

        // Cachear publicaciones
        Map<UUID, List<PublishedShiftRecord>> pubCache = new HashMap<>();
        Set<UUID> userIds = new HashSet<>();
        for (SwapRequest s : swaps) {
            userIds.add(s.requesterUserId());
            userIds.add(s.recipientUserId());
            if (!pubCache.containsKey(s.sourcePublicationId())) {
                pubCache.put(s.sourcePublicationId(), publicationRepository.findPublishedShiftsByPublicationId(organizationId, s.sourcePublicationId()));
            }
            if (!pubCache.containsKey(s.targetPublicationId())) {
                pubCache.put(s.targetPublicationId(), publicationRepository.findPublishedShiftsByPublicationId(organizationId, s.targetPublicationId()));
            }
        }

        Map<UUID, String> userNames = findUserDisplayNames(organizationId, userIds);

        List<SwapDetailView> views = new ArrayList<>(swaps.size());
        for (SwapRequest s : swaps) {
            PublishedShiftRecord sourceRec = pubCache.getOrDefault(s.sourcePublicationId(), List.of()).stream()
                    .filter(sh -> sh.assignmentId().equals(s.sourceAssignmentId()) && sh.assignmentRevisionId().equals(s.sourceRevisionId()))
                    .findFirst()
                    .orElse(null);

            PublishedShiftRecord targetRec = pubCache.getOrDefault(s.targetPublicationId(), List.of()).stream()
                    .filter(sh -> sh.assignmentId().equals(s.targetAssignmentId()) && sh.assignmentRevisionId().equals(s.targetRevisionId()))
                    .findFirst()
                    .orElse(null);

            List<SwapAction> actions = s.computeAvailableActions(currentUserId, currentUserRole, now);

            SwapDetailView.SwapShiftItemView sourceView = sourceRec == null ? null : new SwapDetailView.SwapShiftItemView(
                    sourceRec.assignmentId(), sourceRec.assignmentRevisionId(), sourceRec.scheduleId(),
                    sourceRec.employeeId(), sourceRec.employeeNameSnapshot(), sourceRec.positionId(),
                    sourceRec.positionNameSnapshot(), sourceRec.startsAt(), sourceRec.endsAt()
            );

            SwapDetailView.SwapShiftItemView targetView = targetRec == null ? null : new SwapDetailView.SwapShiftItemView(
                    targetRec.assignmentId(), targetRec.assignmentRevisionId(), targetRec.scheduleId(),
                    targetRec.employeeId(), targetRec.employeeNameSnapshot(), targetRec.positionId(),
                    targetRec.positionNameSnapshot(), targetRec.startsAt(), targetRec.endsAt()
            );

            views.add(new SwapDetailView(
                    s.id(),
                    s.status(),
                    s.lockVersion(),
                    s.expiresAt(),
                    s.resolvedAt(),
                    s.resolutionCode(),
                    s.resolutionNote(),
                    s.requesterUserId(),
                    userNames.getOrDefault(s.requesterUserId(), "Solicitante"),
                    s.recipientUserId(),
                    userNames.getOrDefault(s.recipientUserId(), "Destinatario"),
                    sourceView,
                    targetView,
                    actions,
                    List.of()
            ));
        }

        return views;
    }

    private Map<UUID, String> findUserDisplayNames(UUID organizationId, Set<UUID> userIds) {
        if (userIds.isEmpty()) return Map.of();
        List<UUID> list = new ArrayList<>(userIds);
        String sql = "SELECT id, display_name FROM app_users WHERE organization_id = ? AND id IN (" +
                String.join(",", list.stream().map(id -> "?").toList()) + ")";

        Object[] params = new Object[list.size() + 1];
        params[0] = organizationId;
        for (int i = 0; i < list.size(); i++) {
            params[i + 1] = list.get(i);
        }

        Map<UUID, String> map = new HashMap<>();
        jdbcTemplate.query(sql, (rs) -> {
            map.put(UUID.fromString(rs.getString("id")), rs.getString("display_name"));
        }, params);
        return map;
    }
}
