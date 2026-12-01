package com.turnoshift.shiftdrop.infrastructure.web.dto;

import java.util.UUID;

public record CreateShiftDropRequest(
        UUID assignmentId,
        String reasonNote
) {}
