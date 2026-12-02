package com.cityevents.exception;

import lombok.Getter;

@Getter
public class InvalidEventException extends RuntimeException {

    private final String field;

    public InvalidEventException(String field, String detail) {
        super(detail);
        this.field = field;
    }
}
