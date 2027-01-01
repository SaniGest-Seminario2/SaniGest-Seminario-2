package com.sanigest.security.identity;

/** A valid service credential could not be obtained. The message never includes the secret or the token. */
public class ServiceTokenException extends RuntimeException {

    public ServiceTokenException(String message) {
        super(message);
    }

    public ServiceTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
