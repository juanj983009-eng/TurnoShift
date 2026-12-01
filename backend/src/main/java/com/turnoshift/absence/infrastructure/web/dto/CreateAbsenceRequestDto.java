package com.turnoshift.absence.infrastructure.web.dto;

import java.time.Instant;

public record CreateAbsenceRequestDto(
        Instant startsAt,
        Instant endsAt,
        String reasonCode,
        String explanation
) {
}
