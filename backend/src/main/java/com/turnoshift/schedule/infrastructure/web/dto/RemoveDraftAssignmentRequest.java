package com.turnoshift.schedule.infrastructure.web.dto;

public record RemoveDraftAssignmentRequest(
        Long expectedDraftLockVersion
) {}
