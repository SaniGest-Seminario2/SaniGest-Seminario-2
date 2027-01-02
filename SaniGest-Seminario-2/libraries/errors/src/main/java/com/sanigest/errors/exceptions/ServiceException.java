package com.sanigest.errors.exceptions;

import com.sanigest.errors.enums.ErrorCode;

import java.util.Objects;

/** An explicitly classified failure whose message is safe to expose to callers. */
public class ServiceException extends RuntimeException {
    private final ErrorCode code;

    public ServiceException(ErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public ErrorCode getCode() { return code; }
}
