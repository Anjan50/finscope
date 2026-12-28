package com.finscope.sec;

public class SecUnavailableException extends RuntimeException {
    public SecUnavailableException(String message) {
        super(message);
    }

    public SecUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
