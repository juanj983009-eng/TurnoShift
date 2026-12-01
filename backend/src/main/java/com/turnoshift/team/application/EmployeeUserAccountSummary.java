package com.turnoshift.team.application;

import com.turnoshift.team.domain.EmployeeUserAccount;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EmployeeUserAccountSummary(
        boolean hasAccount,
        UUID userId,
        UUID employeeId,
        String email,
        String role,
        Boolean hasPasswordSet,
        Boolean active,
        Instant createdAt
) {
    public EmployeeUserAccountSummary {
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
    }

    public static EmployeeUserAccountSummary notCreated(UUID employeeId) {
        return new EmployeeUserAccountSummary(false, null, employeeId, null, null, null, null, null);
    }

    public static EmployeeUserAccountSummary of(EmployeeUserAccount account) {
        Objects.requireNonNull(account, "account no puede ser nulo");
        return new EmployeeUserAccountSummary(
                true,
                account.userId(),
                account.employeeId(),
                account.email(),
                account.roleCode(),
                account.hasPasswordSet(),
                account.isActive(),
                account.createdAt()
        );
    }
}
