package com.turnoshift.organization.infrastructure.web;

import com.turnoshift.organization.domain.SupervisorSiteScopeItem;

import java.util.List;
import java.util.UUID;

public record SupervisorScopesResponse(
        UUID userId,
        List<SupervisorSiteScopeItem> scopes
) {}
