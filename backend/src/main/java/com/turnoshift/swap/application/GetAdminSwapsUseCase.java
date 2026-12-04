package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;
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
public class GetAdminSwapsUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public GetAdminSwapsUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this(swapRequestRepository, publicationRepository, jdbcTemplate, Clock.systemUTC());
    }

    @Autowired
    public GetAdminSwapsUseCase(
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

    public record PagedSwapResult(
            List<SwapDetailView> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            Map<String, Long> counts
    ) {}

    @Transactional
    public List<SwapDetailView> execute(UUID organizationId, UUID currentUserId, String currentUserRole, SwapStatus statusFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(currentUserId, "currentUserId no puede ser nulo");

        Instant now = Instant.now(clock);
        swapRequestRepository.expireOverduePendingSwaps(organizationId, now);
        List<SwapRequest> swaps = swapRequestRepository.findAllByOrganization(organizationId, statusFilter);
        return hydrateViews(organizationId, currentUserId, currentUserRole, swaps, now);
    }

    @Transactional
    public PagedSwapResult executePaged(
            UUID organizationId,
            UUID currentUserId,
            String currentUserRole,
            Set<UUID> authorizedSiteIds,
            SwapStatus statusFilter,
            int page,
            int size
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(currentUserId, "currentUserId no puede ser nulo");

        Instant now = Instant.now(clock);
        swapRequestRepository.expireOverduePendingSwaps(organizationId, now);
        SwapRequestRepository.PagedSwapRequests result = swapRequestRepository.findPageByOrganization(
                organizationId, authorizedSiteIds, statusFilter, page, size
        );
        Map<SwapStatus, Long> rawCounts = result.statusCounts();
        long allCount = rawCounts.values().stream().mapToLong(Long::longValue).sum();
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        counts.put("ALL", allCount);
        counts.put(SwapStatus.PENDIENTE_SUPERVISOR.name(), rawCounts.getOrDefault(SwapStatus.PENDIENTE_SUPERVISOR, 0L));
        counts.put(SwapStatus.PENDIENTE_COMPANERO.name(), rawCounts.getOrDefault(SwapStatus.PENDIENTE_COMPANERO, 0L));
        counts.put(SwapStatus.APROBADA.name(), rawCounts.getOrDefault(SwapStatus.APROBADA, 0L));
        counts.put(SwapStatus.VENCIDA.name(), rawCounts.getOrDefault(SwapStatus.VENCIDA, 0L));

        long totalItems = statusFilter == null ? allCount : rawCounts.getOrDefault(statusFilter, 0L);
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / size);

        List<SwapDetailView> views = hydrateViews(organizationId, currentUserId, currentUserRole, result.items(), now);
        return new PagedSwapResult(views, page, size, totalItems, totalPages, counts);
    }

    private List<SwapDetailView> hydrateViews(UUID organizationId, UUID currentUserId, String currentUserRole, List<SwapRequest> swaps, Instant now) {
        if (swaps.isEmpty()) {
            return List.of();
        }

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
