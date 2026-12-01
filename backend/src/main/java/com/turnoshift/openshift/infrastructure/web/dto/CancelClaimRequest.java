package com.turnoshift.openshift.infrastructure.web.dto;

public record CancelClaimRequest(
        String reason,
        Long expectedVersion
) {
    public CancelClaimRequest(String reason) {
        this(reason, null);
    }
}
