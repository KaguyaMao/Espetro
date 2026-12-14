package org.espetro.team;

import net.minecraft.server.level.ServerPlayer;
import org.espetro.Espetro;
import org.espetro.network.NetworkManager;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 主城组队匹配管理器。
 * 玩家在主城按 J 键呼出组队界面，创建/加入队伍。
 * 游戏开始时，系统根据组队信息将同一队伍分配到同一边。
 */
public final class PartyManager {

    private static PartyManager INSTANCE;

    /** 队伍上限（管理员可通过指令修改）。 */
    private static int maxPartySize = 7;

    private final Map<UUID, PartyData> partiesByOwner = new LinkedHashMap<>();
    /** 成员 → 所属队伍 ID 反向索引。 */
    private final Map<UUID, UUID> playerPartyMap = new HashMap<>();
    private final Map<UUID, Invitation> invitations = new HashMap<>();

    public record Invitation(UUID party, UUID owner, String ownerName, long expiresAt) {}

    private PartyManager() {
        INSTANCE = this;
    }

    public static PartyManager getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new PartyManager();
        }
        return INSTANCE;
    }

    // -------------------- 队伍列表 --------------------

    public Collection<PartyData> getParties() {
        return Collections.unmodifiableCollection(partiesByOwner.values());
    }

    public PartyData getParty(UUID partyId) {
        return partiesByOwner.get(partyId);
    }

    public PartyData getPartyByMember(UUID playerId) {
        UUID partyId = playerPartyMap.get(playerId);
        return partyId != null ? partiesByOwner.get(partyId) : null;
    }

    public boolean isInParty(UUID playerId) {
        return playerPartyMap.containsKey(playerId);
    }

    public int getPartySize(UUID partyId) {
        PartyData p = partiesByOwner.get(partyId);
        return p != null ? p.members.size() : 0;
    }

    // -------------------- 创建 / 解散 --------------------

    public PartyData createParty(ServerPlayer owner, String password) {
        if (isInParty(owner.getUUID())) {
            return null; // 已在队伍中
        }
        UUID partyId = UUID.randomUUID();
        PartyData party = new PartyData(partyId, owner.getUUID(), owner.getName().getString(), password);
        party.members.add(owner.getUUID());
        partiesByOwner.put(partyId, party);
        playerPartyMap.put(owner.getUUID(), partyId);
        broadcastPartyList();
        return party;
    }

    public void disbandParty(UUID partyId) {
        PartyData party = partiesByOwner.remove(partyId);
        if (party == null) return;
        invitations.values().removeIf(invite -> invite.party().equals(partyId));
        for (UUID m : party.members) {
            playerPartyMap.remove(m);
        }
        broadcastPartyList();
    }

    /** 解散最大的队伍，用于平衡分配。返回被解散的队员 UUID 列表。 */
    public List<UUID> disbandLargestParty() {
        if (partiesByOwner.isEmpty()) return List.of();
        PartyData largest = null;
        for (PartyData p : partiesByOwner.values()) {
            if (largest == null || p.members.size() > largest.members.size()) {
                largest = p;
            }
        }
        if (largest == null) return List.of();
        List<UUID> members = new ArrayList<>(largest.members);
        disbandParty(largest.partyId);
        return members;
    }

    // -------------------- 加入 / 离开 --------------------

    public String joinParty(UUID partyId, ServerPlayer player, String password) {
        return joinParty(partyId, player, password, false);
    }

    private String joinParty(UUID partyId, ServerPlayer player, String password, boolean invited) {
        PartyData party = partiesByOwner.get(partyId);
        if (party == null) return "该队伍不存在。";
        if (isInParty(player.getUUID())) return "你已在其他队伍中，请先退出。";
        if (party.locked) return "该队伍已锁定，无法加入。";
        if (party.members.size() >= maxPartySize) return "该队伍已满员（上限 " + maxPartySize + " 人）。";
        if (!invited && party.password != null && !party.password.isEmpty() && !party.password.equals(password)) {
            return "密码错误。";
        }
        party.members.add(player.getUUID());
        playerPartyMap.put(player.getUUID(), partyId);
        invitations.remove(player.getUUID());
        broadcastPartyList();
        return null; // 成功
    }

    public boolean canInvite(UUID player) {
        var party = getPartyByMember(player);
        return party != null && party.ownerId.equals(player) && !party.locked && party.members.size() < maxPartySize;
    }

    public Invitation invitation(UUID player) {
        var invite = invitations.get(player);
        if (invite != null && (invite.expiresAt() < System.currentTimeMillis() || !canInvite(invite.owner()))) {
            invitations.remove(player);
            return null;
        }
        return invite;
    }

    public String invite(ServerPlayer owner, UUID targetId) {
        var target = owner.server.getPlayerList().getPlayer(targetId);
        if (!canInvite(owner.getUUID()) || target == null || isInParty(targetId)) return "当前无法邀请该玩家。";
        var previous = invitation(targetId);
        if (previous != null) return "该玩家已有待处理的邀请。";
        var party = getPartyByMember(owner.getUUID());
        invitations.put(targetId, new Invitation(party.partyId, owner.getUUID(),
            owner.getGameProfile().getName(), System.currentTimeMillis() + 60_000));
        target.sendSystemMessage(net.minecraft.network.chat.Component.literal(
            owner.getGameProfile().getName() + " 邀请你加入队伍。按 ")
            .append(net.minecraft.network.chat.Component.keybind("key.espetro.class"))
            .append(" 打开主菜单，再进入组队匹配回复。"));
        return null;
    }

    public String answerInvite(ServerPlayer player, UUID partyId, boolean accept) {
        var invite = invitation(player.getUUID());
        if (invite == null || !invite.party().equals(partyId)) return "邀请已失效。";
        invitations.remove(player.getUUID());
        if (!accept) return null;
        var current = getParty(partyId);
        if (current == null || !current.ownerId.equals(invite.owner()) || !current.members.contains(invite.owner())
            || player.server.getPlayerList().getPlayer(invite.owner()) == null) return "邀请已失效。";
        return joinParty(partyId, player, "", true);
    }

    public boolean leaveParty(UUID playerId) {
        invitations.remove(playerId);
        UUID partyId = playerPartyMap.remove(playerId);
        if (partyId == null) return false;
        PartyData party = partiesByOwner.get(partyId);
        if (party == null) return false;
        party.members.remove(playerId);
        if (party.members.isEmpty()) {
            partiesByOwner.remove(partyId);
            invitations.values().removeIf(invite -> invite.party().equals(partyId));
        } else if (party.ownerId.equals(playerId)) {
            // 队长退出或掉线时顺位自动移交队长，避免整队权限永久锁死
            UUID nextOwner = party.members.iterator().next();
            party.ownerId = nextOwner;
            var server = Espetro.getServer();
            var nextPlayer = server == null ? null : server.getPlayerList().getPlayer(nextOwner);
            party.ownerName = nextPlayer != null ? nextPlayer.getGameProfile().getName() : nextOwner.toString().substring(0, 8);
            invitations.values().removeIf(invite -> invite.party().equals(partyId));
        }
        broadcastPartyList();
        return true;
    }

    public void removePlayerFromAnyParty(UUID playerId) {
        leaveParty(playerId);
    }

    // -------------------- 踢人 --------------------

    public String kickMember(UUID partyId, UUID kickerId, UUID targetId) {
        PartyData party = partiesByOwner.get(partyId);
        if (party == null) return "队伍不存在。";
        if (!party.ownerId.equals(kickerId)) return "只有队长才能踢人。";
        if (kickerId.equals(targetId)) return "不能踢自己，请使用解散队伍。";

        if (!party.members.remove(targetId)) return "该玩家不在此队伍中。";
        playerPartyMap.remove(targetId, partyId);
        if (party.members.isEmpty()) {
            partiesByOwner.remove(partyId);
        }
        broadcastPartyList();
        return null;
    }

    // -------------------- 锁定 / 密码 --------------------

    public String toggleLock(UUID partyId, UUID ownerId) {
        PartyData party = partiesByOwner.get(partyId);
        if (party == null) return "队伍不存在。";
        if (!party.ownerId.equals(ownerId)) return "只有队长才能操作。";
        party.locked = !party.locked;
        broadcastPartyList();
        return null;
    }

    /** 设置 / 修改 / 清除队伍密码（仅队长）。空字符串 = 清除密码。 */
    public String setPassword(UUID partyId, UUID ownerId, String password) {
        PartyData party = partiesByOwner.get(partyId);
        if (party == null) return "队伍不存在。";
        if (!party.ownerId.equals(ownerId)) return "只有队长才能设置密码。";
        if (password == null || password.isEmpty()) {
            party.password = null;
            party.locked = false;
        } else {
            party.password = password;
            party.locked = false; // 设了密码就不再是"禁止加入"
        }
        broadcastPartyList();
        return null;
    }

    // -------------------- 广播 --------------------

    public void broadcastPartyList() {
        NetworkManager.broadcastPartyList(this);
    }

    public void syncToPlayer(ServerPlayer player) {
        NetworkManager.sendPartyListTo(player);
    }

    // -------------------- 管理 --------------------

    public static int getMaxPartySize() {
        return maxPartySize;
    }

    public static void setMaxPartySize(int size) {
        maxPartySize = Math.max(1, size);
    }

    /** 清空所有组队（游戏开始后调用）。 */
    public void clearAll() {
        partiesByOwner.clear();
        playerPartyMap.clear();
        invitations.clear();
        broadcastPartyList();
    }

    // -------------------- 队伍分配辅助 --------------------

    /**
     * 将在线玩家按组队信息分配到两支队伍。
     * 返回 Map: playerId → "ATTACK"/"DEFEND"
     * 规则：
     *   1. 同一组队的玩家尽量分配到同一边
     *   2. 如果组队导致双方差异过大，解散最大的队伍
     *   3. 剩余无组队玩家均分，单数多出的优先分配到进攻方
     */
    public Map<UUID, String> computeTeamAssignment(List<ServerPlayer> allPlayers) {
        Map<UUID, String> result = new LinkedHashMap<>();
        List<UUID> unassigned = new ArrayList<>();

        // 只统计本局实际参与的玩家，避免离线/观战成员混进队内计数。
        Set<UUID> participating = new HashSet<>();
        for (ServerPlayer p : allPlayers) {
            participating.add(p.getUUID());
        }

        // 按队伍分组
        Map<UUID, List<UUID>> partyGroups = new LinkedHashMap<>();
        Set<UUID> handled = new HashSet<>();
        for (ServerPlayer p : allPlayers) {
            UUID uid = p.getUUID();
            if (handled.contains(uid)) continue;
            PartyData party = getPartyByMember(uid);
            if (party != null) {
                List<UUID> members = new ArrayList<>();
                for (UUID m : party.members) {
                    if (participating.contains(m)) members.add(m);
                }
                if (members.isEmpty()) {
                    unassigned.add(uid);
                    handled.add(uid);
                    continue;
                }
                partyGroups.computeIfAbsent(party.partyId, k -> new ArrayList<>())
                    .addAll(members);
                handled.addAll(members);
            } else {
                unassigned.add(uid);
                handled.add(uid);
            }
        }

        int attack = 0, defend = 0;
        // 按队伍大小降序排列；整队一起入队，保证同队玩家在同一阵营。
        List<List<UUID>> sortedGroups = new ArrayList<>(partyGroups.values());
        sortedGroups.sort((a, b) -> Integer.compare(b.size(), a.size()));

        for (List<UUID> group : sortedGroups) {
            if (attack <= defend) {
                for (UUID uid : group) result.put(uid, "ATTACK");
                attack += group.size();
            } else {
                for (UUID uid : group) result.put(uid, "DEFEND");
                defend += group.size();
            }
        }

        // 先补齐"无组队玩家"，拿到真实的双方人数，之后再判断是否需要拆队。
        // （原先在补齐之前就判平衡，且计数器在 result.remove 之后读取导致永不递减，
        //   于是只要初始人数差 >2 就会把全部组队逐个拆散——同队玩家因此被分到两边。）
        for (UUID uid : unassigned) {
            if (attack <= defend) {
                result.put(uid, "ATTACK");
                attack++;
            } else {
                result.put(uid, "DEFEND");
                defend++;
            }
        }
        unassigned.clear();

        // 平衡检查：真实差距 >2 时，才拆散"人多一方里最大的那支队伍"，其余整队保留。
        while (Math.abs(attack - defend) > 2 && !partyGroups.isEmpty()) {
            String overTeam = attack > defend ? "ATTACK" : "DEFEND";
            PartyData largestParty = null;
            for (UUID pid : partyGroups.keySet()) {
                PartyData p = partiesByOwner.get(pid);
                if (p == null) continue;
                boolean onOverTeam = false;
                for (UUID m : p.members) {
                    if (overTeam.equals(result.get(m))) { onOverTeam = true; break; }
                }
                if (!onOverTeam) continue;
                if (largestParty == null || p.members.size() > largestParty.members.size()) {
                    largestParty = p;
                }
            }
            if (largestParty == null) break;

            // 拆散该队伍：必须先取回原阵营再删除，否则计数不会递减（原 bug）。
            for (UUID m : largestParty.members) {
                String prev = result.remove(m);
                if (prev == null) continue;
                unassigned.add(m);
                if ("ATTACK".equals(prev)) attack--;
                else defend--;
            }
            partyGroups.remove(largestParty.partyId);
        }

        // 被拆散的成员按人数平衡逐个补齐
        for (UUID uid : unassigned) {
            if (attack <= defend) {
                result.put(uid, "ATTACK");
                attack++;
            } else {
                result.put(uid, "DEFEND");
                defend++;
            }
        }

        return result;
    }

    // ==================== 数据结构 ====================

    public static final class PartyData {
        public final UUID partyId;
        public UUID ownerId;
        public String ownerName;
        /** 成员集合（含队长）。 */
        public final Set<UUID> members;
        /** null 或空字符串表示无密码。 */
        public String password;
        public boolean locked;

        PartyData(UUID partyId, UUID ownerId, String ownerName, String password) {
            this.partyId = partyId;
            this.ownerId = ownerId;
            this.ownerName = ownerName;
            this.members = new LinkedHashSet<>();
            this.password = (password == null || password.isEmpty()) ? null : password;
            // 密码 ≠ 锁定：有密码的队伍仍可凭密码加入，锁定由队长单独切换（原实现把两者绑定，
            // 导致设了密码的队伍在 joinParty 的 locked 判定处被直接拒绝）。
            this.locked = false;
        }

        public int size() {
            return members.size();
        }

        public boolean hasPassword() {
            return password != null && !password.isEmpty();
        }
    }
}
