package com.turnoshift.shiftdrop.domain.ports;

import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropPublishedAssignmentView;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservation;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de persistencia para solicitudes de cesión unilateral, reservas y eventos de auditoría.
 */
public interface ShiftDropRequestRepository {

    record PagedShiftDropRequests(List<ShiftDropRequest> items, Map<ShiftDropStatus, Long> statusCounts) {}

    Optional<ShiftDropRequest> findById(UUID organizationId, UUID dropId);

    Optional<ShiftDropPublishedAssignmentView> findCurrentPublishedAssignment(UUID organizationId, UUID assignmentId);

    Optional<ShiftDropRequest> findByAssignmentId(UUID organizationId, UUID assignmentId);

    List<ShiftDropRequest> findByTitularEmployee(UUID organizationId, UUID employeeId);

    List<ShiftDropRequest> findAvailableInPool(UUID organizationId, UUID siteId, Instant now);

    List<ShiftDropRequest> findBySchedule(UUID organizationId, UUID scheduleId);

    List<ShiftDropRequest> findAllByOrganization(UUID organizationId, ShiftDropStatus statusFilter);

    PagedShiftDropRequests findPageByOrganization(
            UUID organizationId,
            Set<UUID> authorizedSiteIds,
            UUID siteIdFilter,
            ShiftDropStatus statusFilter,
            int page,
            int size
    );

    ShiftDropRequest createShiftDropAtomic(
            ShiftDropRequest dropRequest,
            ShiftDropReservation reservation,
            ShiftDropEvent initialEvent
    );

    ShiftDropRequest updateStatusWithOptimisticLock(
            ShiftDropRequest dropRequest,
            boolean releaseReservation,
            ShiftDropEvent event
    );

    boolean isAssignmentReserved(UUID organizationId, UUID assignmentId);

    Optional<ShiftDropReservation> findReservationByAssignment(UUID organizationId, UUID assignmentId);

    int getNextEventSequenceNumber(UUID organizationId, UUID dropId);

    List<ShiftDropEvent> findEventsByDropId(UUID organizationId, UUID dropId);

    List<com.turnoshift.schedule.domain.PlannedBreak> findBreaksForRevision(UUID organizationId, UUID revisionId);
}
