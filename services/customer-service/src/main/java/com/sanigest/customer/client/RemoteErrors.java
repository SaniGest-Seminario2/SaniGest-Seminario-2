package com.sanigest.customer.client;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import io.grpc.Status;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Traduce el estado de una dependencia gRPC sin exponer detalles de infraestructura. Fail-closed. */
final class RemoteErrors {

    private static final Logger log = LoggerFactory.getLogger(RemoteErrors.class);

    static final String DENIED = "No tiene permisos para realizar esta operación";

    private RemoteErrors() {}

    static ServiceException translate(Status status, String dependency) {
        return switch (status.getCode()) {
            case UNAUTHENTICATED -> new ServiceException(ErrorCode.UNAUTHENTICATED, "Se requiere autenticación");
            // Mensaje único: no revela si la empresa o la membresía existen.
            case PERMISSION_DENIED, NOT_FOUND -> new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
            case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                "El servicio de " + dependency + " no está disponible");
            case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                "El servicio de " + dependency + " no respondió a tiempo");
            default -> {
                log.warn("Error inesperado de la dependencia {}: {}", dependency, status.getCode());
                yield new ServiceException(ErrorCode.INTERNAL, "Error interno del servidor");
            }
        };
    }
}
