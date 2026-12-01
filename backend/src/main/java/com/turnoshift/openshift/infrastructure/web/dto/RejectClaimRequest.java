package com.turnoshift.openshift.infrastructure.web.dto;

public record RejectClaimRequest(
        Long expectedVersion,
        String reason
) {}
