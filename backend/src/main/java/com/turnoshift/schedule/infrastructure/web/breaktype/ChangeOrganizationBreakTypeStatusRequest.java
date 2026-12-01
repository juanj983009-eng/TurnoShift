package com.turnoshift.schedule.infrastructure.web.breaktype;

public record ChangeOrganizationBreakTypeStatusRequest(
        Boolean isActive,
        Long expectedLockVersion
) {}
