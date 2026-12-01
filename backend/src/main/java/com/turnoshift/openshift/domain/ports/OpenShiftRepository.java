package com.turnoshift.openshift.domain.ports;

import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OpenShiftRepository {

    void insert(OpenShift openShift);

    Optional<OpenShift> findById(UUID organizationId, UUID id);

    Optional<OpenShiftView> findViewById(UUID organizationId, UUID id);

    List<OpenShiftView> findBySchedule(UUID organizationId, UUID scheduleId, OpenShiftStatus statusFilter);

    List<OpenShiftView> findAllByOrganization(UUID organizationId, OpenShiftStatus statusFilter);

    List<OpenShiftView> findAvailableFutureByScheduleAndPosition(UUID organizationId, UUID scheduleId, UUID positionId, Instant now);

    List<OpenShiftView> findAvailableFutureByOrganizationAndPosition(UUID organizationId, UUID positionId, Instant now);

    List<OpenShiftView> findAvailableFutureBySiteAndPosition(UUID organizationId, UUID siteId, UUID positionId, Instant now);

    boolean updateStatusWithOptimisticLock(
            UUID organizationId,
            UUID id,
            OpenShiftStatus expectedStatus,
            OpenShiftStatus targetStatus,
            long expectedVersion,
            Instant updatedAt
    );
}
