package com.turnoshift.team.infrastructure.web;

import java.util.Objects;

public sealed interface EmployeeUserAccountExecutionResult {

    record Success(
            EmployeeUserAccountResponse response,
            String displayName,
            boolean isCreate
    ) implements EmployeeUserAccountExecutionResult {
        public Success {
            Objects.requireNonNull(response, "response no puede ser nulo");
            Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        }

        public Success(EmployeeUserAccountResponse response, boolean isCreate) {
            this(response, "colaborador", isCreate);
        }
    }

    record AlreadyEmitted() implements EmployeeUserAccountExecutionResult {}

    record EmployeeNotFound() implements EmployeeUserAccountExecutionResult {}

    record AccountNotFound() implements EmployeeUserAccountExecutionResult {}

    record AccountAlreadyExists() implements EmployeeUserAccountExecutionResult {}

    record EmailAlreadyExists() implements EmployeeUserAccountExecutionResult {}

    record EmployeeInactive() implements EmployeeUserAccountExecutionResult {}

    record PasswordAlreadySet() implements EmployeeUserAccountExecutionResult {}

    record UserInactive() implements EmployeeUserAccountExecutionResult {}

    record InvalidRole(String detail) implements EmployeeUserAccountExecutionResult {}

    record InvalidEmail(String detail) implements EmployeeUserAccountExecutionResult {}
}
