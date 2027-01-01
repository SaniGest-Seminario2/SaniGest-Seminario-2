package com.sanigest.notification.messaging.handler;

import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Instant;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/** {@code company.subscription.notice} v1 → one EMAIL {@link Notification} with the notice's snapshot. */
@Component
public class SubscriptionNoticeEventHandler implements IncomingEventHandler {

    public static final String TEMPLATE_KEY = "subscription-notice";
    public static final int TEMPLATE_VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final InboxMetrics metrics;

    public SubscriptionNoticeEventHandler(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                          InboxMetrics metrics) {
        this.notifications = notifications;
        this.payloads = payloads;
        this.metrics = metrics;
    }

    @Override
    public String eventType() {
        return SubscriptionNoticeEvent.EVENT_TYPE;
    }

    @Override
    public int eventVersion() {
        return SubscriptionNoticeEvent.EVENT_VERSION;
    }

    @Override
    public void handle(ValidatedEvent validated, Instant now) {
        var event = (SubscriptionNoticeEvent) validated.payload();
        var data = event.data();
        var draft = new Notification.Draft(event.eventId(), validated.sourceService(), null, data.companyId(),
            Long.toString(data.companyId()), NotificationType.SUBSCRIPTION_NOTICE, NotificationChannel.EMAIL,
            data.recipientEmail(), TEMPLATE_KEY, TEMPLATE_VERSION, null);
        Notification notification = notifications.saveAndFlush(Notification.create(draft, now));
        payloads.saveAndFlush(NotificationPayload.create(notification.getId(), JSON.writeValueAsString(data), null, now));
        metrics.notificationCreated();
    }
}
