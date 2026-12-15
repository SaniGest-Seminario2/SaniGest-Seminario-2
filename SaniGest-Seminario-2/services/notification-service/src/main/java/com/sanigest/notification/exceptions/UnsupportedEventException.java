package com.sanigest.notification.exceptions;

/** No hay handler para el par tipo/versión del evento. Error permanente; el mensaje no incluye datos del evento. */
public class UnsupportedEventException extends RuntimeException {
    public UnsupportedEventException(String eventType, int eventVersion) {
        super("Sin handler para " + eventType + " v" + eventVersion);
    }
}
