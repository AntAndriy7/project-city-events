package com.cityevents.exception;

public class EventStateConflictException extends RuntimeException {

    public EventStateConflictException(String detail) {
        super(detail);
    }
}
