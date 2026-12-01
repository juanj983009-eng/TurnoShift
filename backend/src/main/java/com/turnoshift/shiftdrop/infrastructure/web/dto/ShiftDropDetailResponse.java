package com.turnoshift.shiftdrop.infrastructure.web.dto;

import java.util.List;

public record ShiftDropDetailResponse(
        ShiftDropResponse drop,
        List<ShiftDropClaimResponse> claims,
        List<ShiftDropEventResponse> events
) {}
