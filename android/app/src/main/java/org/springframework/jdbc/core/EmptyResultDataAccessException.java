package org.springframework.jdbc.core;

public class EmptyResultDataAccessException extends DataAccessException {
    public EmptyResultDataAccessException(String message) {
        super(message);
    }
}
