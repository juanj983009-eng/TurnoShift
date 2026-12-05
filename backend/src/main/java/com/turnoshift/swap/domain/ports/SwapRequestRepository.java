package com.turnoshift.swap.domain.ports;

import com.turnoshift.swap.domain.SwapAssignmentReservation;
import com.turnoshift.swap.domain.SwapCandidateRecord;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface SwapRequestRepository {

    record PagedSwapRequests(List<SwapRequest> items, Map<SwapStatus, Long> statusCounts) {}

    Optional<SwapRequest> findById(UUID organizationId, UUID swapId);

    List<SwapRequest> findByUser(UUID organizationId, UUID userId);

    default PagedSwapRequests findPageByUser(
            UUID organizationId,
            UUID userId,
            Set<SwapStatus> statusFilters,
            String directionFilter,
            String searchQuery,
            int page,
            int size
    ) {
        return new PagedSwapRequests(List.of(), Map.of());
    }

    default List<UUID> findActiveSourceAssignmentIdsByUser(UUID organizationId, UUID userId) {
        return List.of();
    }

    List<SwapRequest> findAllByOrganization(UUID organizationId, SwapStatus statusFilter);

    PagedSwapRequests findPageByOrganization(
            UUID organizationId,
            Set<UUID> authorizedSiteIds,
            SwapStatus statusFilter,
            int page,
            int size
    );

    boolean isAssignmentReserved(UUID organizationId, UUID assignmentId);

    SwapRequest createSwapAtomic(
            SwapRequest swapRequest,
            List<SwapAssignmentReservation> reservations,
            SwapEvent initialEvent
    );

    SwapRequest updateStatusAtomic(
            SwapRequest swapRequest,
            boolean releaseReservations,
            SwapEvent event
    );

    List<SwapCandidateRecord> findEligibleCandidates(
            UUID organizationId,
            UUID sourceAssignmentId,
            UUID positionId,
            UUID siteId,
            UUID excludeEmployeeId,
            Instant from,
            Instant toExclusive
    );

    List<SwapEvent> findEventsBySwapId(UUID organizationId, UUID swapId);

    default int expireOverduePendingSwaps(UUID organizationId, Instant now) {
        return 0;
    }
}
