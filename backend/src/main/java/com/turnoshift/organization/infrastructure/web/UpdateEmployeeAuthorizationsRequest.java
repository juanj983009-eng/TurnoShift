package com.turnoshift.organization.infrastructure.web;

import java.util.Set;
import java.util.UUID;

public record UpdateEmployeeAuthorizationsRequest(
        Set<UUID> siteIds
) {}
