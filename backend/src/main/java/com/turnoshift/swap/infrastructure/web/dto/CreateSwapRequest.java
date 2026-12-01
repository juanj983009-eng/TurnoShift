package com.turnoshift.swap.infrastructure.web.dto;

import java.util.UUID;

public record CreateSwapRequest(
        UUID sourceAssignmentId,
        UUID sourceRevisionId,
        UUID targetAssignmentId,
        UUID targetRevisionId
) {}
