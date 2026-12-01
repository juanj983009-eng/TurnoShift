package com.turnoshift.openshift.infrastructure.web.dto;

import com.turnoshift.openshift.application.OpenShiftClaimView;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.time.Instant;
import java.util.UUID;

public record OpenShiftClaimResponse(
        UUID id,
        UUID openShiftId,
        UUID employeeId,
        OpenShiftClaimStatus status,
        String cancellationReason,
        String rejectionReason,
        UUID scheduleId,
        UUID siteId,
        String siteName,
        UUID positionId,
        String positionName,
        Instant startsAt,
        Instant endsAt,
        String shiftNote,
        OpenShiftStatus shiftStatus,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static OpenShiftClaimResponse from(OpenShiftClaimView view) {
        if (view == null) {
            return null;
        }
        return new OpenShiftClaimResponse(
                view.id(),
                view.openShiftId(),
                view.employeeId(),
                view.status(),
                view.cancellationReason(),
                view.rejectionReason(),
                view.scheduleId(),
                view.siteId(),
                view.siteName(),
                view.positionId(),
                view.positionName(),
                view.startsAt(),
                view.endsAt(),
                view.shiftNote(),
                view.shiftStatus(),
                view.lockVersion(),
                view.createdAt(),
                view.updatedAt()
        );
    }
}
