package com.sanigest.errors.exceptions;

import com.sanigest.errors.enums.ErrorCode;

import io.grpc.Status;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Translates the status of a gRPC dependency without exposing infrastructure details. Fail-closed. */
public final class RemoteErrors {

    private static final Logger log = LoggerFactory.getLogger(RemoteErrors.class);

    public static final String DENIED = "No permission for this operation";

    private RemoteErrors() {}

    public static ServiceException translate(Status status, String dependency) {
        return switch (status.getCode()) {
            case UNAUTHENTICATED -> CommonErrors.authenticationRequired();
            // Single message: it does not reveal whether the company or the membership exist.
            case PERMISSION_DENIED, NOT_FOUND -> new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
            case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                "The " + dependency + " service is not available");
            case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                "The " + dependency + " service did not answer in time");
            default -> {
                log.warn("Unexpected error from dependency {}: {}", dependency, status.getCode());
                yield CommonErrors.internal();
            }
        };
    }
}
