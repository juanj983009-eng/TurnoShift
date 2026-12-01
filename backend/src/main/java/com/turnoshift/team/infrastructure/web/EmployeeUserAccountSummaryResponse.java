package com.turnoshift.team.infrastructure.web;

import com.turnoshift.team.application.EmployeeUserAccountSummary;

import java.time.Instant;
import java.util.UUID;

public record EmployeeUserAccountSummaryResponse(
        boolean hasAccount,
        UUID userId,
        UUID employeeId,
        String email,
        String role,
        Boolean active,
        Boolean hasPasswordSet,
        Instant createdAt
) {
    public static EmployeeUserAccountSummaryResponse from(EmployeeUserAccountSummary summary) {
        return new EmployeeUserAccountSummaryResponse(
                summary.hasAccount(),
                summary.userId(),
                summary.employeeId(),
                summary.email(),
                summary.role(),
                summary.active(),
                summary.hasPasswordSet(),
                summary.createdAt()
        );
    }
}
