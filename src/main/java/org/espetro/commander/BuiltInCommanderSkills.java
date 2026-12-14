package org.espetro.commander;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import org.espetro.Espetro;
import org.espetro.api.EspetroAPI;

import java.util.UUID;

/**
 * Espetro 内置纯 Java 指挥官技能注册入口（取代原 KubeJS 默认脚本）。
 */
public final class BuiltInCommanderSkills {

    public static final double DRONE_DETECTION_RANGE = 100.0D;
    public static final int DRONE_DETECTION_DURATION_SECONDS = 10;

    private BuiltInCommanderSkills() {
    }

    /** 注册全部内置指挥官技能；可在启动与重置时幂等调用。 */
    public static void registerAll() {
        registerArtillery155();
        registerDroneDetection();
    }

    private static void registerArtillery155() {
        CommanderSkillDefinition def = CommanderSkillDefinition
            .builder(CommanderSkillRegistry.DEFAULT_ARTILLERY_SKILL_ID)
            .displayName("155火炮支援")
            .description("在战术地图上选择炮击位置或绘制徐进弹幕路径")
            .stats("§8两轮校射 + 8轮覆盖 | 冷却: 180秒")
            .icon("espetro:textures/gui/commander_skills/artillery_155.png")
            .trigger(CommanderSkillDefinition.TriggerType.TARGET_POINT)
            .usableBy(SkillUserRole.COMMANDER)
            .cooldownSeconds(180)
            .build();

        CommanderSkillRegistry.register(def, context -> {
            if (!context.hasTarget()) {
                context.tell("§c请先在战术地图上选择炮击位置。");
                return false;
            }
            ArtilleryStrikeScheduler.ArtilleryProfile profile = ArtilleryStrikeScheduler.ArtilleryProfile.DEFAULT_155;
            long strikeId = context.hasLine()
                ? ArtilleryStrikeScheduler.scheduleLine(
                    context.level(), context.x(), context.z(), context.endX(), context.endZ(), profile)
                : ArtilleryStrikeScheduler.schedulePoint(
                    context.level(), context.x(), context.z(), profile);
            if (strikeId < 0L) {
                context.tell("§c当前活跃火力支援已达上限，请稍后再试。");
                return false;
            }
            context.tell("§a火炮支援已确认：" + (profile.startDelayTicks() / 20) + " 秒后开始射击，"
                + profile.coverWaves() + " 轮覆盖，共 " + profile.totalShellCount() + " 发。");
            Espetro.LOGGER.info("指挥官 {} 排程 155 炮击 #{} ({}), 共 {} 发",
                context.commander().getName().getString(), strikeId,
                context.hasLine() ? "徐进弹幕" : "定点覆盖", profile.totalShellCount());
            return true;
        });
    }

    private static void registerDroneDetection() {
        CommanderSkillDefinition def = CommanderSkillDefinition
            .builder(CommanderSkillRegistry.DRONE_DETECTION_SKILL_ID)
            .displayName("无人机侦测")
            .description("短时间标记附近已经部署的敌方玩家")
            .stats("§8范围: 100格 | 持续: 10秒 | 冷却: 60秒")
            .icon("espetro:textures/gui/commander_skills/drone_detection.png")
            .trigger(CommanderSkillDefinition.TriggerType.ACTIVATE)
            .usableBy(SkillUserRole.COMMANDER, SkillUserRole.SQUAD_LEADER)
            .cooldownSeconds(60)
            .build();

        CommanderSkillRegistry.register(def, context -> {
            String commanderTeam = context.team();
            if (commanderTeam == null || commanderTeam.isBlank()) {
                context.tell("§c你还没有加入阵营。");
                return false;
            }
            UUID commanderId = context.commanderId();
            double rangeSq = DRONE_DETECTION_RANGE * DRONE_DETECTION_RANGE;
            int highlighted = 0;

            for (ServerPlayer target : context.level().players()) {
                if (target.getUUID().equals(commanderId)) {
                    continue;
                }
                if (!EspetroAPI.isPlayerVisibleOnTacticalMap(target)) {
                    continue;
                }
                String targetTeam = Espetro.getPlayerTeam(target);
                if (targetTeam == null || commanderTeam.equals(targetTeam)) {
                    continue;
                }
                double dx = target.getX() - context.x();
                double dy = target.getY() - context.y();
                double dz = target.getZ() - context.z();
                if (dx * dx + dy * dy + dz * dz > rangeSq) {
                    continue;
                }
                target.addEffect(new MobEffectInstance(
                    MobEffects.GLOWING, DRONE_DETECTION_DURATION_SECONDS * 20, 0, false, false));
                highlighted++;
            }

            Espetro.LOGGER.info("无人机侦测完成（{}）: 标记敌方 {} 人",
                context.commander().getName().getString(), highlighted);
            context.tell("§a侦测完成，发现敌人: " + highlighted);
            return true;
        });
    }
}
