package com.turnoshift.certification.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.application.PositionCertificationRequirementsView;

import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PositionCertificationRequirementsResponse(
        UUID positionId,
        String positionCode,
        String positionName,
        long positionLockVersion,
        List<PositionRequirementItemResponse> requirements,
        @JsonProperty("complianceImpact") ComplianceImpact complianceImpact
) {
    public static PositionCertificationRequirementsResponse from(PositionCertificationRequirementsView view) {
        return from(view, null);
    }

    public static PositionCertificationRequirementsResponse from(PositionCertificationRequirementsView view, ComplianceImpact complianceImpact) {
        List<PositionRequirementItemResponse> reqs = view.requirements() != null
                ? view.requirements().stream().map(PositionRequirementItemResponse::from).toList()
                : List.of();
        return new PositionCertificationRequirementsResponse(
                view.positionId(),
                view.positionCode(),
                view.positionName(),
                view.positionLockVersion(),
                reqs,
                complianceImpact
        );
    }
}
