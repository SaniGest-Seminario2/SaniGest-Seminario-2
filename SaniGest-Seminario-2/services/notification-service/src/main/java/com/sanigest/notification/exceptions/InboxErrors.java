package com.sanigest.notification.exceptions;

/** Reasons for which the inbox rejects an event: they are stored with it and counted in the metrics. */
public final class InboxErrors {

    /** The same {@code eventId} arrived with another content. */
    public static final String EVENT_ID_CONFLICT = "EVENT_ID_CONFLICT";

    private InboxErrors() {}
}
