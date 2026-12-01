package com.turnoshift.shiftdrop.infrastructure.web.dto;

public record RejectShiftDropClaimRequest(
        Long expectedVersion,
        String reason
) {}
