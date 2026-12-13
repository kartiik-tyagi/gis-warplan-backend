package com.gis.warplan.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

class DomainEventTest {

    @Test
    void payloadContainsTypeAndEntity() {
        DomainEvent event = new DomainEvent(
                RealtimeEventTypes.GAME_ACTIVATED,
                Instant.parse("2026-12-13T19:00:00Z"),
                1L,
                "APEX",
                "Game",
                3L,
                3L,
                null,
                null,
                "Game Blue was activated.",
                Map.of("name", "Blue"),
                Audience.allAuthenticated());
        Map<String, Object> payload = event.toPayload();
        assertThat(payload.get("type")).isEqualTo("game.activated");
        assertThat(payload.get("message")).isEqualTo("Game Blue was activated.");
        @SuppressWarnings("unchecked")
        Map<String, Object> entity = (Map<String, Object>) payload.get("entity");
        assertThat(entity.get("id")).isEqualTo(3L);
        assertThat(entity.get("name")).isEqualTo("Blue");
    }
}
