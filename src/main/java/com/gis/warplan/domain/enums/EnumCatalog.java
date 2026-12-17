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
            plain("waypoint-achieved", "Waypoint achieved", EnumEntities.WaypointAchieved.class),
            plain("isr-payload", "ISR payload", EnumEntities.IsrPayload.class),
            plain("task-status", "Task status", EnumEntities.TaskStatus.class),
            plain("air-capability", "Air capability", EnumEntities.AirCapability.class),
            plain("game-state", "Game state", EnumEntities.GameState.class),
            plain("air-platform-type", "Air platform type", EnumEntities.AirPlatformType.class),
            plain("naval-platform-type", "Naval platform type", EnumEntities.NavalPlatformType.class),
            side("land-unit", "Land unit", EnumEntities.LandUnit.class),
            plain("land-unit-level", "Land unit level", EnumEntities.StandardLandUnitLevel.class),
            plain("land-unit-type", "Land unit type", EnumEntities.StandardLandUnitType.class),
            plain("land-unit-variant", "Land unit variant", EnumEntities.LandUnitVariant.class),
            plain("hierarchy-level", "Hierarchy level", EnumEntities.LandUnitHierarchyLevel.class),
            plain("casualty-type", "Casualty type", EnumEntities.LandUnitCasualtyType.class),
            plain("standard-operation", "Standard operation", EnumEntities.LandUnitStandardOperation.class),
            plain("lrv-explosive-type", "LRV explosive type", EnumEntities.LrvExplosiveType.class),
            side(LRV_TYPE, "LRV type", EnumEntities.LrvType.class, LRV_TYPE_ATTRS),
            side(LRV_BASE, "LRV base", EnumEntities.LrvBase.class, LRV_BASE_ATTRS),
            plain("halt-type", "Halt type", EnumEntities.HaltType.class),
            plain("in-out-uavp", "In / out UAVP", EnumEntities.InOutUavp.class),
            plain("burst-type", "Burst type", EnumEntities.BurstType.class),
            plain("cato-target", "CATO target", EnumEntities.CatoTarget.class),
            plain("message-type", "Message type", EnumEntities.MessageType.class),
            plain("cato-mission-type", "CATO mission type", EnumEntities.CatoMissionType.class),
            plain("theatre-type", "Theatre type", EnumEntities.TheatreType.class),
            plain("op-order-task", "Op order task", EnumEntities.OpOrderTask.class),
            plain("weather", "Weather", EnumEntities.WeatherType.class),
            plain("theatre-wing", "Theatre wing", EnumEntities.TheatreWingType.class),
            plain("air-weapon-type", "Air weapon type", EnumEntities.StandardAirWeaponType.class),
            side("air-weapon-category", "Air weapon category", EnumEntities.AirWeaponCategory.class),
            side("land-weapon-category", "Land weapon category", EnumEntities.LandWeaponCategory.class),
            side("naval-weapon-category", "Naval weapon category", EnumEntities.NavalWeaponCategory.class),
            plain("aircraft-category", "Aircraft category", EnumEntities.AircraftCategory.class),
            plain("aircraft-sub-type", "Aircraft sub type", EnumEntities.AircraftSubType.class),
            plain("aircraft-role", "Aircraft role", EnumEntities.AircraftRole.class),
            plain("naval-unit-status", "Naval unit status", EnumEntities.NavalUnitStatus.class),
            plain("movement-type", "Movement type", EnumEntities.LandUnitMovementType.class),
            side("absb-unit-level", "ABSB unit level", EnumEntities.AbsbUnitLevel.class),
            plain("islop-type", "ISLOP type", EnumEntities.IslopType.class),
            plain("assault-lane-operation", "Assault lane operation", EnumEntities.AssaultLaneOpType.class),
            plain("vslop-type", "VSLOP type", EnumEntities.VslopType.class),
            plain("radar-type", "Radar type", EnumEntities.RadarType.class),
            plain("radar-frequency-band", "Radar frequency band", EnumEntities.RadarFrequencyBand.class),
            plain("request-status", "Request status", EnumEntities.RequestStatus.class),
            plain("land-unit-involved", "Land unit involved", EnumEntities.ScenarioLandUnitInvolvedStatus.class),
            plain("deploy-type", "Deploy type", EnumEntities.DeployType.class),
            plain("force-service", "Force service", EnumEntities.ForceService.class),
            side("land-arm-type", "Land arm type", EnumEntities.LandArmType.class),
            plain("terrain-type", "Terrain type", EnumEntities.TerrainType.class),
            plain("land-operation-type", "Land operation type", EnumEntities.LandOperationType.class),
            plain("naval-aircraft-role", "Naval aircraft role", EnumEntities.NavalAircraftRole.class),
            plain("naval-helicopter-role", "Naval helicopter role", EnumEntities.NavalHelicopterRole.class),
            plain("surface-vessel-type", "Surface vessel type", EnumEntities.SurfaceVesselType.class),
            plain("submarine-class-type", "Submarine class type", EnumEntities.SubmarineClassType.class),
            plain("subsurface-system-type", "Sub-surface system type", EnumEntities.SubsurfaceSystemType.class),
            plain("naval-mine-type", "Naval mine type", EnumEntities.NavalMineType.class),
            plain("uav-type", "UAV type", EnumEntities.UavType.class),
            plain("ucav-type", "UCAV type", EnumEntities.UcavType.class));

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
