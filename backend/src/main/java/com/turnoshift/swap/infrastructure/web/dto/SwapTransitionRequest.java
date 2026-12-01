package com.turnoshift.swap.infrastructure.web.dto;

public record SwapTransitionRequest(
        Long expectedVersion,
        String reason
) {}
