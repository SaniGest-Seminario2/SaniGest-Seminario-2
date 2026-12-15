package com.sanigest.security.service;

/** No se pudo obtener una credencial de servicio válida. El mensaje nunca incluye el secreto ni el token. */
public class ServiceTokenException extends RuntimeException {

    public ServiceTokenException(String message) {
        super(message);
    }

    public ServiceTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
