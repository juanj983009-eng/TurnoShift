package com.turnoshift.rotation.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record PreviewRotationProjectionRequest(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart
) {}
