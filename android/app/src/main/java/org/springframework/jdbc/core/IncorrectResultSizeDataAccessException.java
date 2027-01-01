package org.springframework.jdbc.core;

public class IncorrectResultSizeDataAccessException extends DataAccessException {
    public IncorrectResultSizeDataAccessException(String message) {
        super(message);
    }
}
