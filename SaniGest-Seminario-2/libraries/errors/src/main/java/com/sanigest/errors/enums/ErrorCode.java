package com.sanigest.errors.enums;

/**
 * Error categories shared between services and transport boundaries. Each name matches an
 * {@code io.grpc.Status.Code}. {@code RESOURCE_EXHAUSTED} is used for rate limits (e.g. the minimum wait
 * between an invitation's resends) and is translated to HTTP 429.
 */
public enum ErrorCode {
    INVALID_ARGUMENT, UNAUTHENTICATED, PERMISSION_DENIED, NOT_FOUND,
    ALREADY_EXISTS, DEADLINE_EXCEEDED, UNAVAILABLE, INTERNAL, RESOURCE_EXHAUSTED
}
