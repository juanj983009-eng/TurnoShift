package com.turnoshift.attendance.domain.exceptions;

public class AttendanceCorrectionRequestNotFoundException extends RuntimeException {
    public AttendanceCorrectionRequestNotFoundException(String message) {
        super(message);
    }
}
