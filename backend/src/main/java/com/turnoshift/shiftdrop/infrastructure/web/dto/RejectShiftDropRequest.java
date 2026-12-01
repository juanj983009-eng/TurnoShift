package com.turnoshift.shiftdrop.infrastructure.web.dto;

public record RejectShiftDropRequest(
        Long expectedVersion,
        String reason
) {}
