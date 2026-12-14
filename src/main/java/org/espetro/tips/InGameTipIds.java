package org.espetro.tips;

/**
 * Built-in tip IDs for Espetro's configurable in-game tips system.
 * All entries remain fully editable/toggleable in {@code config/espetro/tips.json}.
 */
public final class InGameTipIds {

    private InGameTipIds() {
    }

    // ==================== 核心新手提示 (Onboarding, dismiss with Y) ====================
    public static final String FIRST_JOIN_SERVER = "onboarding.first_join_server";
    public static final String FIRST_JOIN_MATCH = "onboarding.first_join_match";
    public static final String FIRST_DEPLOY = "onboarding.first_deploy";
    public static final String FIRST_VEHICLE_MOUNT = "onboarding.first_vehicle_mount";
    public static final String FIRST_ENTER_FOB = "onboarding.first_enter_fob";
    public static final String FIRST_FORTIFICATION_DEPLOYED = "onboarding.first_fortification_deployed";

    // ==================== 核心常驻提示 (Persistent, auto-close in 5s) ====================
    public static final String FIRETEAM_ASSIGNED = "persistent.fireteam_assigned";
    public static final String ROLE_DEMOTED = "persistent.role_demoted";
    public static final String PROMOTED_FIRETEAM_LEADER = "persistent.promoted_fireteam_leader";
    public static final String PROMOTED_SQUAD_LEADER = "persistent.promoted_squad_leader";

    // ==================== 队长 / 火力组长 / 指挥官补充提示 ====================
    public static final String FIRST_SQUAD_LEADER = "onboarding.first_squad_leader";
    public static final String FIRST_FIRETEAM_LEADER = "onboarding.first_fireteam_leader";
    public static final String FIRST_COMMANDER = "onboarding.first_commander";
    public static final String FIRST_LEADER_DEPLOYED = "onboarding.first_leader_deployed";

    // ==================== 轮盘操作补充提示 ====================
    public static final String FIRST_TACTICAL_RADIAL = "onboarding.first_tactical_radial";
    public static final String FIRST_VEHICLE_WHEEL = "onboarding.first_vehicle_wheel";
    public static final String FIRST_RESUPPLY_WHEEL = "onboarding.first_resupply_wheel";

    // ==================== 载具兵与载具交互补充提示 ====================
    public static final String FIRST_CREWMAN_CLASS = "onboarding.first_crewman_class";
    public static final String VEHICLE_SEAT_DENIED = "persistent.vehicle_seat_denied";
    public static final String FIRST_LOGISTICS_VEHICLE = "onboarding.first_logistics_vehicle";
    public static final String VEHICLE_ENGINE_LOCKED_DEPLOY = "persistent.vehicle_engine_locked_deploy";
    public static final String FIRST_COMBAT_VEHICLE_CONTROLS = "onboarding.first_combat_vehicle_controls";

    // ==================== 通用实战补充提示 ====================
    public static final String FIRST_DOWNED = "onboarding.first_downed";
    public static final String SQUAD_KICKED = "persistent.squad_kicked";
}
