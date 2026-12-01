package com.turnoshift.availability.infrastructure.web.dto;

import java.util.List;

public record UpdateWeeklyAvailabilityRequest(
        List<WeeklyAvailabilitySlotDto> slots
) {}
