package com.gis.warplan.domain;

import java.util.List;

/**
 * Development-time functionality catalogue. Must stay identical to
 * frontend {@code src/shared/auth/functionalityCodes.js}.
 */
public final class FunctionalityCodes {

    public static final String MAP_VIEW = "MAP_VIEW";
    public static final String MANAGE_MAP = "MANAGE_MAP";
    public static final String MANAGE_THEMES = "MANAGE_THEMES";
    public static final String MANAGE_SIDES = "MANAGE_SIDES";
    public static final String MANAGE_NODE_TYPES = "MANAGE_NODE_TYPES";
    public static final String MANAGE_ENUMS = "MANAGE_ENUMS";
    public static final String MANAGE_ROLES = "MANAGE_ROLES";
    public static final String MANAGE_USERS = "MANAGE_USERS";
    public static final String MARK_AS_USER = "MARK_AS_USER";
    public static final String MANAGE_STANDARD_ORBAT = "MANAGE_STANDARD_ORBAT";
    public static final String VIEW_ORBAT = "VIEW_ORBAT";
    public static final String MANAGE_AIR = "MANAGE_AIR";
    public static final String MANAGE_LAND = "MANAGE_LAND";
    public static final String MANAGE_NAVAL = "MANAGE_NAVAL";
    public static final String MANAGE_LRV = "MANAGE_LRV";
    public static final String MANAGE_RADAR = "MANAGE_RADAR";
    public static final String MANAGE_SAGW = "MANAGE_SAGW";
    public static final String MANAGE_UAV = "MANAGE_UAV";
    public static final String MANAGE_UCAV = "MANAGE_UCAV";
    public static final String MANAGE_PLAYING_ORBAT = "MANAGE_PLAYING_ORBAT";
    public static final String MANAGE_ALLIANCE = "MANAGE_ALLIANCE";
    public static final String MANAGE_SCENARIO = "MANAGE_SCENARIO";
    public static final String MANAGE_GAME = "MANAGE_GAME";
    public static final String MANAGE_RM_DIRECTIVES = "MANAGE_RM_DIRECTIVES";
    public static final String MANAGE_NATIONAL_AIM = "MANAGE_NATIONAL_AIM";
    public static final String MANAGE_COSC_INSTRUCTIONS = "MANAGE_COSC_INSTRUCTIONS";
    public static final String VIEW_COSC_INSTRUCTIONS = "VIEW_COSC_INSTRUCTIONS";
    public static final String MANAGE_THEATRE_INSTRUCTIONS = "MANAGE_THEATRE_INSTRUCTIONS";
    public static final String VIEW_SCENARIO = "VIEW_SCENARIO";
    public static final String VIEW_RM_DIRECTIVES = "VIEW_RM_DIRECTIVES";
    public static final String VIEW_NATIONAL_AIM = "VIEW_NATIONAL_AIM";
    public static final String MANAGE_VA_VP = "MANAGE_VA_VP";
    public static final String VIEW_VA_VP = "VIEW_VA_VP";
    public static final String DEPLOY_RADAR_SAGW = "DEPLOY_RADAR_SAGW";
    public static final String MANAGE_ICONS = "MANAGE_ICONS";
    public static final String VIEW_AUDIT = "VIEW_AUDIT";
    public static final String CHOOSE_THEME = "CHOOSE_THEME";

    public static final List<String> ALL = List.of(
            MAP_VIEW,
            MANAGE_MAP,
            MANAGE_THEMES,
            MANAGE_SIDES,
            MANAGE_NODE_TYPES,
            MANAGE_ENUMS,
            MANAGE_ROLES,
            MANAGE_USERS,
            MARK_AS_USER,
            MANAGE_STANDARD_ORBAT,
            VIEW_ORBAT,
            MANAGE_AIR,
            MANAGE_LAND,
            MANAGE_NAVAL,
            MANAGE_LRV,
            MANAGE_RADAR,
            MANAGE_SAGW,
            MANAGE_UAV,
            MANAGE_UCAV,
            MANAGE_PLAYING_ORBAT,
            MANAGE_ALLIANCE,
            MANAGE_SCENARIO,
            MANAGE_GAME,
            MANAGE_RM_DIRECTIVES,
            MANAGE_NATIONAL_AIM,
            MANAGE_COSC_INSTRUCTIONS,
            VIEW_COSC_INSTRUCTIONS,
            MANAGE_THEATRE_INSTRUCTIONS,
            VIEW_SCENARIO,
            VIEW_RM_DIRECTIVES,
            VIEW_NATIONAL_AIM,
            MANAGE_VA_VP,
            VIEW_VA_VP,
            DEPLOY_RADAR_SAGW,
            MANAGE_ICONS,
            VIEW_AUDIT,
            CHOOSE_THEME);

    /** Standard-data book permissions (Air, Land, Naval, and each Miscellaneous catalogue). */
    public static final List<String> STANDARD_DATA_BOOKS = List.of(
            MANAGE_AIR,
            MANAGE_LAND,
            MANAGE_NAVAL,
            MANAGE_LRV,
            MANAGE_RADAR,
            MANAGE_SAGW,
            MANAGE_UAV,
            MANAGE_UCAV);

    private FunctionalityCodes() {
    }
}
