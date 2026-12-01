package com.turnoshift.assisted.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record PreviewAssistedAssignmentRequest(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart
) {}
