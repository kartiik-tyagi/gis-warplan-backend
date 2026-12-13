package com.gis.warplan.realtime;

import java.time.Instant;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gis.warplan.security.UserPrincipal;
import com.gis.warplan.service.AccessService;

@Service
public class DomainEventPublisher {

    private static final Logger log = LogManager.getLogger(DomainEventPublisher.class);

    private final AccessService access;
    private final RealtimePushService push;

    public DomainEventPublisher(AccessService access, RealtimePushService push) {
        this.access = access;
        this.push = push;
    }

    public void publish(DomainEvent event) {
        if (event == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(event);
                }
            });
            return;
        }
        dispatch(event);
    }

    public void emit(String type, String entityKind, Long entityId, Long gameId, Long sideId, Long version,
            String message, Map<String, Object> details, Audience audience) {
        UserPrincipal principal = access.currentPrincipal().orElse(null);
        publish(new DomainEvent(
                type,
                Instant.now(),
                principal == null ? null : principal.userId(),
                principal == null ? "system" : principal.name(),
                entityKind,
                entityId,
                gameId,
                sideId,
                version,
                message,
                details,
                audience));
    }

    private void dispatch(DomainEvent event) {
        try {
            push.push(event);
        } catch (RuntimeException exception) {
            log.warn("realtime.push_failed type={} reason={}", event.type(), exception.getMessage());
        }
    }
}
