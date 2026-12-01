package com.turnoshift.schedule.infrastructure.web.dto;

public record DiscardDraftRequest(
        Long expectedDraftLockVersion
) {}
