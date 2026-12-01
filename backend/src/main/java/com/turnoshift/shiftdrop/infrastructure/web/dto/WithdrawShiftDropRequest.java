package com.turnoshift.shiftdrop.infrastructure.web.dto;

public record WithdrawShiftDropRequest(
        Long expectedVersion,
        String reason
) {}
