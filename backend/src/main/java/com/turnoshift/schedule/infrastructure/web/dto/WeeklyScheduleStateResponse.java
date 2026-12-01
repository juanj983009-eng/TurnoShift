package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.application.WeeklyScheduleStateView;

import java.util.List;

public record WeeklyScheduleStateResponse(
        ScheduleHeaderResponse schedule,
        SchedulePublicationResponse currentPublication,
        List<PublishedShiftItemResponse> publishedShifts,
        ScheduleDraftResponse activeDraft,
        boolean isDraftOutdated,
        CurrentPolicySummaryResponse currentPolicy
) {
    public static WeeklyScheduleStateResponse from(WeeklyScheduleStateView v) {
        ScheduleHeaderResponse header = ScheduleHeaderResponse.from(v.schedule());
        SchedulePublicationResponse pub = SchedulePublicationResponse.from(v.currentPublication());
        List<PublishedShiftItemResponse> shifts = v.publishedShifts() != null
                ? v.publishedShifts().stream().map(PublishedShiftItemResponse::from).toList()
                : List.of();
        ScheduleDraftResponse draft = v.activeDraft() != null
                ? new ScheduleDraftResponse(
                        v.activeDraft().id(),
                        v.activeDraft().organizationId(),
                        v.activeDraft().scheduleId(),
                        v.activeDraft().basePublicationId(),
                        v.activeDraft().status(),
                        v.activeDraft().resultPublicationId(),
                        v.activeDraft().changeReason(),
                        v.activeDraft().createdByUserId(),
                        v.activeDraft().lockVersion(),
                        v.activeDraft().createdAt(),
                        v.activeDraft().updatedAt(),
                        v.isDraftOutdated(),
                        v.activeDraft().assignments().size()
                )
                : null;
        CurrentPolicySummaryResponse policy = CurrentPolicySummaryResponse.from(v.currentPolicy());

        return new WeeklyScheduleStateResponse(
                header,
                pub,
                shifts,
                draft,
                v.isDraftOutdated(),
                policy
        );
    }
}
