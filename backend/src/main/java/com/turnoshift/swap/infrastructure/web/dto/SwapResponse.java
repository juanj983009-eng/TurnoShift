package com.turnoshift.swap.infrastructure.web.dto;

import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SwapResponse(
        UUID id,
        SwapStatus status,
        long version,
        Instant expiresAt,
        boolean scheduleChanged,
        List<SwapAction> availableActions
) {}
