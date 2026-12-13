package com.gis.warplan.realtime;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public record DomainEvent(
        String type,
        Instant occurredAt,
        Long actorUserId,
        String actorName,
        String entityKind,
        Long entityId,
        Long gameId,
        Long sideId,
        Long version,
        String message,
        Map<String, Object> details,
        Audience audience) {

    public DomainEvent {
        details = details == null ? Map.of() : Map.copyOf(details);
        occurredAt = occurredAt == null ? Instant.now() : occurredAt;
    }

    public Map<String, Object> toPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", type);
        payload.put("occurredAt", occurredAt.toString());
        Map<String, Object> actor = new LinkedHashMap<>();
        actor.put("userId", actorUserId);
        actor.put("name", actorName);
        payload.put("actor", actor);
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("kind", entityKind);
        entity.put("id", entityId);
        entity.put("gameId", gameId);
        entity.put("sideId", sideId);
        entity.put("version", version);
        if (details != null && !details.isEmpty()) {
            entity.putAll(details);
        }
        payload.put("entity", entity);
        payload.put("message", message);
        return payload;
    }
}
