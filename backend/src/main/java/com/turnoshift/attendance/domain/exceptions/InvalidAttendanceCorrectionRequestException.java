package com.turnoshift.attendance.domain.exceptions;

public class InvalidAttendanceCorrectionRequestException extends RuntimeException {
    public InvalidAttendanceCorrectionRequestException(String message) {
        super(message);
    }
}
