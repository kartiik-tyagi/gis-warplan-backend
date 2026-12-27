package com.gis.warplan.domain.enums;

import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One entity per dropdown list. The catalogue is the only place that names these classes. */
public final class EnumEntities {

    private EnumEntities() {
    }

    @Entity
    @Table(name = "enum_day_night")
    public static class DayNight extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_waypoint_achieved")
    public static class WaypointAchieved extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_isr_payload")
    public static class IsrPayload extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_task_status")
    public static class TaskStatus extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_air_capability")
    public static class AirCapability extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_game_state")
    public static class GameState extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_air_platform_type")
    public static class AirPlatformType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_naval_platform_type")
    public static class NavalPlatformType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit")
    public static class LandUnit extends SideEnum {
    }

    @Entity
    @Table(name = "enum_standard_land_unit_level")
    public static class StandardLandUnitLevel extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_standard_land_unit_type")
    public static class StandardLandUnitType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit_variant")
    public static class LandUnitVariant extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit_hierarchy_level")
    public static class LandUnitHierarchyLevel extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit_casualty_type")
    public static class LandUnitCasualtyType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit_standard_operation")
    public static class LandUnitStandardOperation extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_lrv_explosive_type")
    public static class LrvExplosiveType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_launch_platform")
    public static class LaunchPlatform extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_lrv_type")
    @Getter
    @Setter
    public static class LrvType extends SideEnum {

        /** Roles that may pick this type when planning. Empty means no role. */
        @JdbcTypeCode(SqlTypes.JSON)
        private List<Long> allowedRoleIds;
    }

    @Entity
    @Table(name = "enum_lrv_base")
    @Getter
    @Setter
    public static class LrvBase extends SideEnum {

        @Column(nullable = false)
        private Double latitude;

        @Column(nullable = false)
        private Double longitude;
    }

    @Entity
    @Table(name = "enum_air_weapon_category")
    public static class AirWeaponCategory extends SideEnum {
    }

    @Entity
    @Table(name = "enum_land_weapon_category")
    public static class LandWeaponCategory extends SideEnum {
    }

    @Entity
    @Table(name = "enum_naval_weapon_category")
    public static class NavalWeaponCategory extends SideEnum {
    }

    @Entity
    @Table(name = "enum_uav_type")
    public static class UavType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_ucav_type")
    public static class UcavType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_halt_type")
    public static class HaltType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_in_out_uavp")
    public static class InOutUavp extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_burst_type")
    public static class BurstType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_cato_target")
    public static class CatoTarget extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_message_type")
    public static class MessageType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_cato_mission_type")
    public static class CatoMissionType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_theatre_type")
    public static class TheatreType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_op_order_task")
    public static class OpOrderTask extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_weather_type")
    public static class WeatherType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_theatre_wing_type")
    public static class TheatreWingType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_standard_air_weapon_type")
    public static class StandardAirWeaponType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_aircraft_category")
    public static class AircraftCategory extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_aircraft_sub_type")
    public static class AircraftSubType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_aircraft_role")
    public static class AircraftRole extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_naval_unit_status")
    public static class NavalUnitStatus extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_unit_movement_type")
    public static class LandUnitMovementType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_absb_unit_level")
    public static class AbsbUnitLevel extends SideEnum {
    }

    @Entity
    @Table(name = "enum_islop_type")
    public static class IslopType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_assault_lane_op_type")
    public static class AssaultLaneOpType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_vslop_type")
    public static class VslopType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_radar_type")
    public static class RadarType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_radar_frequency_band")
    public static class RadarFrequencyBand extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_request_status")
    public static class RequestStatus extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_scenario_land_unit_involved_status")
    public static class ScenarioLandUnitInvolvedStatus extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_deploy_type")
    public static class DeployType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_force_service")
    public static class ForceService extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_arm_type")
    public static class LandArmType extends SideEnum {
    }

    @Entity
    @Table(name = "enum_terrain_type")
    public static class TerrainType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_land_operation_type")
    public static class LandOperationType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_naval_aircraft_role")
    public static class NavalAircraftRole extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_naval_helicopter_role")
    public static class NavalHelicopterRole extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_surface_vessel_type")
    public static class SurfaceVesselType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_submarine_class_type")
    public static class SubmarineClassType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_subsurface_system_type")
    public static class SubsurfaceSystemType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_naval_mine_type")
    public static class NavalMineType extends PlainEnum {
    }

    @Entity
    @Table(name = "enum_air_weapon_target")
    public static class AirWeaponTarget extends SideEnum {
    }
}
