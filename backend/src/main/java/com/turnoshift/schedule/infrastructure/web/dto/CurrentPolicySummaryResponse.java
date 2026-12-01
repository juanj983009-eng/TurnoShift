package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;

import java.util.UUID;

public record CurrentPolicySummaryResponse(
        UUID policyVersionId,
        int versionNumber,
        int minimumRestMinutes,
        int weeklyWarningMinutes
) {
    public static CurrentPolicySummaryResponse from(PolicyVersionSnapshot p) {
        if (p == null) {
            return null;
        }
        return new CurrentPolicySummaryResponse(
                p.policyVersionId(),
                p.versionNumber(),
                p.minimumRestMinutes(),
                p.weeklyWarningMinutes()
        );
    }
}
