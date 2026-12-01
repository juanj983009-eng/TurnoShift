package com.turnoshift.organization.domain;

public class SiteHasPendingCommitmentsException extends RuntimeException {
    public SiteHasPendingCommitmentsException(String reason) {
        super(reason);
    }
}
