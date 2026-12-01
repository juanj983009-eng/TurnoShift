package com.turnoshift.schedule.infrastructure.web.breaktype;

public record CreateOrganizationBreakTypeRequest(
        String code,
        String name,
        Boolean isComputable,
        Boolean reducesCoverageDefault
) {}
