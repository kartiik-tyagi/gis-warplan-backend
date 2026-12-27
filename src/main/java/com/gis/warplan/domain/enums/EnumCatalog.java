package com.gis.warplan.domain.enums;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The fixed dropdown lists. Keys are URL identifiers. Table names stay on the entities.
 * Lists are not seeded. Values are created in Enum Management or from a dropdown.
 * Lists and rows are always returned sorted by label, ignoring case.
 */
public final class EnumCatalog {

    public static final String LRV_TYPE = "lrv-type";
    public static final String LRV_BASE = "lrv-base";

    /** Attribute {@code type} is one of {@code string}, {@code number}, {@code boolean}, {@code roleIds}. */
    public record AttrDef(String key, String type, boolean required) {
    }

    public record Seed(String label, String sideName) {
    }

    public record ListDef(String key, String label, boolean sideSpecific, Class<? extends EnumMutable> type,
            List<AttrDef> attrs, List<Seed> seeds) {
    }

    private static final List<AttrDef> LRV_TYPE_ATTRS = List.of(new AttrDef("allowedRoleIds", "roleIds", false));
    private static final List<AttrDef> LRV_BASE_ATTRS = List.of(
            new AttrDef("latitude", "number", true),
            new AttrDef("longitude", "number", true));

    private static final List<ListDef> LISTS = List.of(
            plain("day-night", "Day / Night", EnumEntities.DayNight.class),
            plain("waypoint-achieved", "Waypoint Achieved", EnumEntities.WaypointAchieved.class),
            plain("isr-payload", "ISR Payload", EnumEntities.IsrPayload.class),
            plain("task-status", "Task Status", EnumEntities.TaskStatus.class),
            plain("air-capability", "Air Capability", EnumEntities.AirCapability.class),
            plain("game-state", "Game State", EnumEntities.GameState.class),
            plain("air-platform-type", "Air Platform Type", EnumEntities.AirPlatformType.class),
            plain("naval-platform-type", "Naval Platform Type", EnumEntities.NavalPlatformType.class),
            side("land-unit", "Land Unit", EnumEntities.LandUnit.class),
            plain("land-unit-level", "Land Unit Level", EnumEntities.StandardLandUnitLevel.class),
            plain("land-unit-type", "Land Unit Type", EnumEntities.StandardLandUnitType.class),
            plain("land-unit-variant", "Land Unit Variant", EnumEntities.LandUnitVariant.class),
            plain("hierarchy-level", "Hierarchy Level", EnumEntities.LandUnitHierarchyLevel.class),
            plain("casualty-type", "Casualty Type", EnumEntities.LandUnitCasualtyType.class),
            plain("standard-operation", "Standard Operation", EnumEntities.LandUnitStandardOperation.class),
            plain("lrv-explosive-type", "Explosive Type", EnumEntities.LrvExplosiveType.class),
            plain("launch-platform", "Launch Platform", EnumEntities.LaunchPlatform.class),
            side(LRV_TYPE, "Flight Profile", EnumEntities.LrvType.class, LRV_TYPE_ATTRS),
            side(LRV_BASE, "LRV Base", EnumEntities.LrvBase.class, LRV_BASE_ATTRS),
            plain("halt-type", "Halt Type", EnumEntities.HaltType.class),
            plain("in-out-uavp", "In / Out UAVP", EnumEntities.InOutUavp.class),
            plain("burst-type", "Burst Type", EnumEntities.BurstType.class),
            plain("cato-target", "CATO Target", EnumEntities.CatoTarget.class),
            plain("message-type", "Message Type", EnumEntities.MessageType.class),
            plain("cato-mission-type", "CATO Mission Type", EnumEntities.CatoMissionType.class),
            plain("theatre-type", "Theatre Type", EnumEntities.TheatreType.class),
            plain("op-order-task", "Op Order Task", EnumEntities.OpOrderTask.class),
            plain("weather", "Weather", EnumEntities.WeatherType.class),
            plain("theatre-wing", "Theatre Wing", EnumEntities.TheatreWingType.class),
            plain("air-weapon-type", "Air Weapon Type", EnumEntities.StandardAirWeaponType.class),
            side("air-weapon-category", "Air Weapon Category", EnumEntities.AirWeaponCategory.class),
            side("air-weapon-target", "Valid Target", EnumEntities.AirWeaponTarget.class),
            side("land-weapon-category", "Land Weapon Category", EnumEntities.LandWeaponCategory.class),
            side("naval-weapon-category", "Naval Weapon Category", EnumEntities.NavalWeaponCategory.class),
            plain("aircraft-category", "Aircraft Category", EnumEntities.AircraftCategory.class),
            plain("aircraft-sub-type", "Aircraft Sub Type", EnumEntities.AircraftSubType.class),
            plain("aircraft-role", "Aircraft Role", EnumEntities.AircraftRole.class),
            plain("naval-unit-status", "Naval Unit Status", EnumEntities.NavalUnitStatus.class),
            plain("movement-type", "Movement Type", EnumEntities.LandUnitMovementType.class),
            side("absb-unit-level", "ABSB Unit Level", EnumEntities.AbsbUnitLevel.class),
            plain("islop-type", "ISLOP Type", EnumEntities.IslopType.class),
            plain("assault-lane-operation", "Assault Lane Operation", EnumEntities.AssaultLaneOpType.class),
            plain("vslop-type", "VSLOP Type", EnumEntities.VslopType.class),
            plain("radar-type", "Radar Type", EnumEntities.RadarType.class),
            plain("radar-frequency-band", "Radar Frequency Band", EnumEntities.RadarFrequencyBand.class),
            plain("request-status", "Request Status", EnumEntities.RequestStatus.class),
            plain("land-unit-involved", "Land Unit Involved", EnumEntities.ScenarioLandUnitInvolvedStatus.class),
            plain("deploy-type", "Deploy Type", EnumEntities.DeployType.class),
            plain("force-service", "Force Service", EnumEntities.ForceService.class),
            side("land-arm-type", "Land Arm Type", EnumEntities.LandArmType.class),
            plain("terrain-type", "Terrain Type", EnumEntities.TerrainType.class),
            plain("land-operation-type", "Land Operation Type", EnumEntities.LandOperationType.class),
            plain("naval-aircraft-role", "Naval Aircraft Role", EnumEntities.NavalAircraftRole.class),
            plain("naval-helicopter-role", "Naval Helicopter Role", EnumEntities.NavalHelicopterRole.class),
            plain("surface-vessel-type", "Surface Vessel Type", EnumEntities.SurfaceVesselType.class),
            plain("submarine-class-type", "Submarine Class Type", EnumEntities.SubmarineClassType.class),
            plain("subsurface-system-type", "Sub-Surface System Type", EnumEntities.SubsurfaceSystemType.class),
            plain("naval-mine-type", "Naval Mine Type", EnumEntities.NavalMineType.class),
            plain("uav-type", "UAV Type", EnumEntities.UavType.class),
            plain("ucav-type", "UCAV Type", EnumEntities.UcavType.class));

    static {
        Set<String> keys = new LinkedHashSet<>();
        for (ListDef list : LISTS) {
            if (!keys.add(list.key())) {
                throw new IllegalStateException("Duplicate enum list " + list.key());
            }
            Set<String> identities = new LinkedHashSet<>();
            for (Seed seed : list.seeds()) {
                String label = seed.label().trim().toLowerCase(Locale.ROOT);
                String identity = list.sideSpecific() ? seed.sideName() + ":" + label : label;
                if (!identities.add(identity)) {
                    throw new IllegalStateException("Duplicate enum seed " + list.key() + " " + identity);
                }
            }
        }
    }

    private EnumCatalog() {
    }

    public static List<ListDef> lists() {
        return LISTS.stream()
                .sorted(Comparator.comparing(ListDef::label, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public static Optional<ListDef> find(String key) {
        if (key == null) {
            return Optional.empty();
        }
        return LISTS.stream().filter(list -> list.key().equals(key)).findFirst();
    }

    private static ListDef plain(String key, String label, Class<? extends EnumMutable> type) {
        return new ListDef(key, label, false, type, List.of(), List.of());
    }

    private static ListDef side(String key, String label, Class<? extends EnumMutable> type) {
        return side(key, label, type, List.of());
    }

    private static ListDef side(String key, String label, Class<? extends EnumMutable> type, List<AttrDef> attrs) {
        return new ListDef(key, label, true, type, List.copyOf(attrs), List.of());
    }
}
