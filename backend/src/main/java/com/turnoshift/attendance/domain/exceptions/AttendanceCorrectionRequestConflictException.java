package com.turnoshift.attendance.domain.exceptions;

public class AttendanceCorrectionRequestConflictException extends RuntimeException {
    public AttendanceCorrectionRequestConflictException(String message) {
        super(message);
    }
}
