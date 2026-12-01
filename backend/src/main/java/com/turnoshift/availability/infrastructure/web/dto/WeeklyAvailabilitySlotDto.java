package com.turnoshift.availability.infrastructure.web.dto;

import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;

import java.time.format.DateTimeFormatter;

public record WeeklyAvailabilitySlotDto(
        int dayOfWeek,
        String startTime,
        String endTime
) {
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    public static WeeklyAvailabilitySlotDto from(WeeklyAvailabilitySlot slot) {
        return new WeeklyAvailabilitySlotDto(
                slot.dayOfWeek(),
                slot.startTime().format(TIME_FORMATTER),
                slot.endTime().format(TIME_FORMATTER)
        );
    }
}
