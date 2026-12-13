package com.gis.warplan.realtime;

import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class RealtimePushService {

    private static final Logger log = LogManager.getLogger(RealtimePushService.class);

    private final SimpMessagingTemplate messaging;
    private final RealtimeRecipientResolver recipients;

    public RealtimePushService(SimpMessagingTemplate messaging, RealtimeRecipientResolver recipients) {
        this.messaging = messaging;
        this.recipients = recipients;
    }

    public void push(DomainEvent event) {
        Set<Long> userIds = recipients.recipients(event);
        if (userIds.isEmpty()) {
            return;
        }
        var payload = event.toPayload();
        for (Long userId : userIds) {
            messaging.convertAndSendToUser(String.valueOf(userId), RealtimeEventTypes.USER_QUEUE, payload);
        }
        log.debug("realtime.pushed type={} recipients={}", event.type(), userIds.size());
    }
}
