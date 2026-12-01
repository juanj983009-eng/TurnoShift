package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;

import java.util.List;

/**
 * Vista consolidada del estado de planificación semanal para una sede.
 */
public record WeeklyScheduleStateView(
        Schedule schedule,
        SchedulePublication currentPublication,
        List<PublishedShiftRecord> publishedShifts,
        ScheduleDraft activeDraft,
        boolean isDraftOutdated,
        PolicyVersionSnapshot currentPolicy
) {
    public WeeklyScheduleStateView {
        publishedShifts = publishedShifts == null ? List.of() : List.copyOf(publishedShifts);
    }
}
