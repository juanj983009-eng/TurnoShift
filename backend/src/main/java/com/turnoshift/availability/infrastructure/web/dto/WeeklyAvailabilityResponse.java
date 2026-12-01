package com.turnoshift.availability.infrastructure.web.dto;

import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;

import java.util.List;
import java.util.UUID;

public record WeeklyAvailabilityResponse(
        UUID employeeId,
        List<WeeklyAvailabilitySlotDto> slots
) {
    public static WeeklyAvailabilityResponse from(UUID employeeId, List<WeeklyAvailabilitySlot> slots) {
        return new WeeklyAvailabilityResponse(
                employeeId,
                slots.stream().map(WeeklyAvailabilitySlotDto::from).toList()
        );
    }
}
