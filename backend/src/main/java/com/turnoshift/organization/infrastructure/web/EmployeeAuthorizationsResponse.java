package com.turnoshift.organization.infrastructure.web;

import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;

import java.util.List;
import java.util.UUID;

public record EmployeeAuthorizationsResponse(
        UUID employeeId,
        UUID homeSiteId,
        List<EmployeeSiteAuthorizationItem> authorizations
) {}
