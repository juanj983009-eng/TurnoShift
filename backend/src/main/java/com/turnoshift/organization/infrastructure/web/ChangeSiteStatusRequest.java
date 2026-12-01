package com.turnoshift.organization.infrastructure.web;

public record ChangeSiteStatusRequest(
        Boolean isActive,
        Long expectedLockVersion
) {}
