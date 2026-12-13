package com.gis.warplan.realtime;

import java.util.List;

public record Audience(Kind kind, List<Long> userIds, Long playingOrbatId, Long gameId, Long sideId) {

    public enum Kind {
        ALL_AUTHENTICATED,
        USER_IDS,
        PLAYING_ORBAT,
        SITUATION,
        STANDARD_ORBAT,
        MAP,
        PUBLISH
    }

    public static Audience allAuthenticated() {
        return new Audience(Kind.ALL_AUTHENTICATED, List.of(), null, null, null);
    }

    public static Audience users(List<Long> userIds) {
        return new Audience(Kind.USER_IDS, userIds == null ? List.of() : List.copyOf(userIds), null, null, null);
    }

    public static Audience user(Long userId) {
        return users(userId == null ? List.of() : List.of(userId));
    }

    public static Audience playingOrbat(Long playingOrbatId, Long gameId, Long sideId) {
        return new Audience(Kind.PLAYING_ORBAT, List.of(), playingOrbatId, gameId, sideId);
    }

    public static Audience situation(Long playingOrbatId, Long gameId) {
        return new Audience(Kind.SITUATION, List.of(), playingOrbatId, gameId, null);
    }

    public static Audience standardOrbat(Long sideId) {
        return new Audience(Kind.STANDARD_ORBAT, List.of(), null, null, sideId);
    }

    public static Audience map() {
        return new Audience(Kind.MAP, List.of(), null, null, null);
    }

    public static Audience publish() {
        return new Audience(Kind.PUBLISH, List.of(), null, null, null);
    }
}
