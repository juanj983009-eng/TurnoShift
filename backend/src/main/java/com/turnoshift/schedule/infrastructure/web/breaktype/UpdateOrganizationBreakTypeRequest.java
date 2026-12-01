package com.turnoshift.schedule.infrastructure.web.breaktype;

public record UpdateOrganizationBreakTypeRequest(
        String name,
        Boolean isComputable,
        Boolean reducesCoverageDefault,
        Long expectedLockVersion
) {}
