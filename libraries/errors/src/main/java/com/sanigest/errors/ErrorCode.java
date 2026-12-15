package com.sanigest.errors;

/** Error categories shared across services and transport boundaries. */
public enum ErrorCode {
    INVALID_ARGUMENT, UNAUTHENTICATED, PERMISSION_DENIED, NOT_FOUND,
    ALREADY_EXISTS, DEADLINE_EXCEEDED, UNAVAILABLE, INTERNAL
}
