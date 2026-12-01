package com.turnoshift.organization.infrastructure.web;

public record UpdateSiteRequest(
        String name,
        Long expectedLockVersion
) {}
