package com.sanigest.notification.exceptions;

/** There is no handler for the event's type/version pair. Permanent error; the message does not include the event's data. */
public class UnsupportedEventException extends RuntimeException {
    public UnsupportedEventException(String eventType, int eventVersion) {
        super("Sin handler para " + eventType + " v" + eventVersion);
    }
}
