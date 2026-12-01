package com.turnoshift.organization.infrastructure.web;

public record CreateSiteRequest(
        String code,
        String name
) {}
