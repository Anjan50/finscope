package com.finscope.api;

class BadRequestException extends RuntimeException {
    BadRequestException(String message) {
        super(message);
    }
}
