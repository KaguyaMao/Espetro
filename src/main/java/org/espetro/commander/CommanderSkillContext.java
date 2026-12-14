package org.espetro.commander;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.espetro.Espetro;
import org.espetro.team.CommanderSkillManager;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 指挥官技能服务端执行上下文（纯 Java 不可变视图）。
 */
public final class CommanderSkillContext {
    private final CommanderSkillDefinition definition;
    @Nullable
    private final CommanderSkillManager.ArtillerySupportRequest request;
    private final ServerPlayer commander;
    private final String team;
    private final ServerLevel level;
    private final double x;
    private final double y;
    private final double z;
    private final BlockPos blockPos;
    private final boolean hasTarget;
    private final double endX;
    private final double endZ;
    private final boolean hasLine;

    public static CommanderSkillContext activate(CommanderSkillDefinition definition,
                                                 ServerPlayer commander, String team) {
        return new CommanderSkillContext(definition, null, commander, team, commander.serverLevel(),
            commander.getX(), commander.getY(), commander.getZ(), commander.blockPosition(),
            false, 0.0D, 0.0D, false);
    }

    public static CommanderSkillContext pointTarget(CommanderSkillDefinition definition,
                                                    CommanderSkillManager.ArtillerySupportRequest request,
                                                    ServerPlayer commander, ServerLevel level, BlockPos targetPos) {
        return new CommanderSkillContext(definition, request, commander, request.team(), level,
            request.x(), request.y(), request.z(), targetPos, true, 0.0D, 0.0D, false);
    }

    public static CommanderSkillContext lineTarget(CommanderSkillDefinition definition,
                                                   CommanderSkillManager.ArtillerySupportRequest request,
                                                   ServerPlayer commander, ServerLevel level, BlockPos startPos,
                                                   double endX, double endZ) {
        return new CommanderSkillContext(definition, request, commander, request.team(), level,
            request.x(), request.y(), request.z(), startPos, true, endX, endZ, true);
    }

    private CommanderSkillContext(CommanderSkillDefinition definition,
                                  @Nullable CommanderSkillManager.ArtillerySupportRequest request,
                                  ServerPlayer commander, String team, ServerLevel level,
                                  double x, double y, double z, BlockPos blockPos,
                                  boolean hasTarget, double endX, double endZ, boolean hasLine) {
        this.definition = definition;
        this.request = request;
        this.commander = commander;
        this.team = team;
        this.level = level;
        this.x = x;
        this.y = y;
        this.z = z;
        this.blockPos = blockPos;
        this.hasTarget = hasTarget;
        this.endX = endX;
        this.endZ = endZ;
        this.hasLine = hasLine;
    }

    public CommanderSkillDefinition definition() { return definition; }
    @Nullable public CommanderSkillManager.ArtillerySupportRequest request() { return request; }
    public ServerPlayer commander() { return commander; }
    public UUID commanderId() { return commander.getUUID(); }
    public String team() { return team; }
    public ServerLevel level() { return level; }
    public MinecraftServer server() { return level.getServer(); }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public BlockPos blockPos() { return blockPos; }
    public boolean hasTarget() { return hasTarget; }
    public double endX() { return endX; }
    public double endZ() { return endZ; }
    public boolean hasLine() { return hasLine; }

    public void tell(String message) {
        Espetro.sendToPlayer(commander, message);
    }

    public void broadcastTeam(String message) {
        if (team != null && !team.isBlank()) {
            Espetro.broadcastToTeam(team, message);
        }
    }
}
