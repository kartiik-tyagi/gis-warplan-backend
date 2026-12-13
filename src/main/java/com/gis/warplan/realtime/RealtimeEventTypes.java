package com.gis.warplan.realtime;

public final class RealtimeEventTypes {

    public static final String SCENARIO_ACTIVATED = "scenario.activated";
    public static final String SCENARIO_DEACTIVATED = "scenario.deactivated";
    public static final String GAME_ACTIVATED = "game.activated";
    public static final String GAME_DEACTIVATED = "game.deactivated";

    public static final String PLAYING_ORBAT_CREATED = "playing-orbat.created";
    public static final String PLAYING_ORBAT_UPDATED = "playing-orbat.updated";
    public static final String PLAYING_ORBAT_FINALIZED = "playing-orbat.finalized";
    public static final String PLAYING_ORBAT_REOPENED = "playing-orbat.reopened";
    public static final String PLAYING_ORBAT_DELETED = "playing-orbat.deleted";
    public static final String ALLIANCE_CHANGED = "alliance.changed";

    public static final String STANDARD_ORBAT_UPDATED = "standard-orbat.updated";
    public static final String SITUATION_CHANGED = "situation.changed";

    public static final String SESSION_REFRESHED = "session.refreshed";
    public static final String SESSION_REVOKED = "session.revoked";

    public static final String MAP_CATALOG_CHANGED = "map.catalog.changed";
    public static final String PUBLISH_JOB_UPDATED = "publish-job.updated";

    public static final String USER_QUEUE = "/queue/events";

    private RealtimeEventTypes() {
    }
}
