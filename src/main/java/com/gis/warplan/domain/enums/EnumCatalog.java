package com.gis.warplan.domain.enums;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The fixed dropdown lists. Keys are URL identifiers. Table names stay on the entities.
 * Lists are not seeded. Values are created in Enum Management or from a dropdown.
 */
public final class EnumCatalog {

    public record Seed(String code, String label, int sortOrder, String sideName) {
    }

    public record ListDef(String key, String label, boolean sideSpecific, Class<? extends EnumMutable> type,
            List<Seed> seeds) {
    }

    private static final List<ListDef> LISTS = List.of(
            plain("day-night", "Day / Night", EnumEntities.DayNight.class),
            plain("waypoint-achieved", "Waypoint achieved", EnumEntities.WaypointAchieved.class),
            plain("isr-payload", "ISR payload", EnumEntities.IsrPayload.class),
            plain("task-status", "Task status", EnumEntities.TaskStatus.class),
            plain("air-capability", "Air capability", EnumEntities.AirCapability.class),
            plain("game-state", "Game state", EnumEntities.GameState.class),
            plain("air-platform-type", "Air platform type", EnumEntities.AirPlatformType.class),
            plain("naval-platform-type", "Naval platform type", EnumEntities.NavalPlatformType.class),
            side("land-unit", "Land unit", EnumEntities.LandUnit.class, List.of()),
            plain("land-unit-level", "Land unit level", EnumEntities.StandardLandUnitLevel.class),
            plain("land-unit-type", "Land unit type", EnumEntities.StandardLandUnitType.class),
            plain("land-unit-variant", "Land unit variant", EnumEntities.LandUnitVariant.class),
            plain("hierarchy-level", "Hierarchy level", EnumEntities.LandUnitHierarchyLevel.class),
            plain("casualty-type", "Casualty type", EnumEntities.LandUnitCasualtyType.class),
            plain("standard-operation", "Standard operation", EnumEntities.LandUnitStandardOperation.class),
            plain("lrv-explosive-type", "LRV explosive type", EnumEntities.LrvExplosiveType.class),
            plain("lrv-type", "LRV type", EnumEntities.LrvType.class),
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
            plain("aircraft-category", "Aircraft category", EnumEntities.AircraftCategory.class),
            plain("aircraft-sub-type", "Aircraft sub type", EnumEntities.AircraftSubType.class),
            plain("aircraft-role", "Aircraft role", EnumEntities.AircraftRole.class),
            plain("naval-unit-status", "Naval unit status", EnumEntities.NavalUnitStatus.class),
            plain("movement-type", "Movement type", EnumEntities.LandUnitMovementType.class),
            side("absb-unit-level", "ABSB unit level", EnumEntities.AbsbUnitLevel.class, List.of()),
            plain("islop-type", "ISLOP type", EnumEntities.IslopType.class),
            plain("assault-lane-operation", "Assault lane operation", EnumEntities.AssaultLaneOpType.class),
            plain("vslop-type", "VSLOP type", EnumEntities.VslopType.class),
            plain("radar-type", "Radar type", EnumEntities.RadarType.class),
            plain("radar-frequency-band", "Radar frequency band", EnumEntities.RadarFrequencyBand.class),
            plain("request-status", "Request status", EnumEntities.RequestStatus.class),
            plain("land-unit-involved", "Land unit involved", EnumEntities.ScenarioLandUnitInvolvedStatus.class),
            plain("deploy-type", "Deploy type", EnumEntities.DeployType.class),
            plain("force-service", "Force service", EnumEntities.ForceService.class),
            plain("land-arm-type", "Land arm type", EnumEntities.LandArmType.class),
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
                if (seed.code().length() > 40 || !seed.code().matches("^[A-Z][A-Z0-9_]{0,39}$")) {
                    throw new IllegalStateException("Bad enum code " + seed.code() + " for " + seed.label());
                }
                String identity = list.sideSpecific() ? seed.sideName() + ":" + seed.code() : seed.code();
                if (!identities.add(identity)) {
                    throw new IllegalStateException("Duplicate enum seed " + list.key() + " " + identity);
                }
            }
        }
    }

    private EnumCatalog() {
    }

    public static List<ListDef> lists() {
        return LISTS;
    }

    public static Optional<ListDef> find(String key) {
        if (key == null) {
            return Optional.empty();
        }
        return LISTS.stream().filter(list -> list.key().equals(key)).findFirst();
    }

    private static ListDef plain(String key, String label, Class<? extends EnumMutable> type, String... labels) {
        return new ListDef(key, label, false, type, numbered(null, labels));
    }

    private static ListDef side(String key, String label, Class<? extends EnumMutable> type, List<Seed> seeds) {
        return new ListDef(key, label, true, type, List.copyOf(seeds));
    }

    private static List<Seed> numbered(String sideName, String... labels) {
        List<Seed> seeds = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            seeds.add(new Seed(codeOf(labels[i]), labels[i], i, sideName));
        }
        return List.copyOf(seeds);
    }

    static String codeOf(String label) {
        String code = label.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (code.length() > 40) {
            code = code.substring(0, 40).replaceAll("_+$", "");
        }
        return code;
    }
}
