package com.turnoshift.attendance.domain.exceptions;

public class AttendanceRecordNotOwnedException extends RuntimeException {
    public AttendanceRecordNotOwnedException(String message) {
        super(message);
    }
}
