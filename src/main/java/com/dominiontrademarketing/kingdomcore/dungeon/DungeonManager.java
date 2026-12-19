package com.dominiontrademarketing.kingdomcore.dungeon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.rules.CombatTimer;
import com.dominiontrademarketing.kingdomcore.rules.Cooldowns;
import com.dominiontrademarketing.kingdomcore.rules.DungeonDefinition;
import com.dominiontrademarketing.kingdomcore.rules.DungeonRun;
import com.dominiontrademarketing.kingdomcore.util.Chat;

import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Boss dungeons (Draft flow from the brief):
 * walk up to the gate, choose Public or Private, public runs post a [JOIN] button in chat,
 * 60 second lobby (or the leader starts early), everyone teleports to their own copy of the arena,
 * a short loot window after a win, then everyone goes back to where they were.
 */
public final class DungeonManager {
    public static final ResourceKey<Level> DUNGEON_DIMENSION = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "dungeons"));
    /** Entity tag on everything a run spawns, plus a per-run token tag, so leftovers from a crash can be cleaned up. */
    static final String RUN_TAG = "kingdom_core_run";
    static final String TOKEN_PREFIX = "kingdom_core_token:";
    private static final int SLOT_SPACING = 1024;
    private static final double GATE_RANGE = 4.0;
    private static final int BOSS_MISSING_LIMIT_SECONDS = 10;
    /** Seconds a fallen fighter waits, watching as a spirit, before they may rejoin (person 2026-12-17). */
    public static final int REJOIN_SECONDS = 15;
    /** A spirit who picks nothing this long after the wait is sent home (so an AFK player can't hold a run open). */
    public static final int CHOICE_TIMEOUT_SECONDS = 60;
    /** Entity tags on a waiting spirit: the tag itself, and the game mode to give back (survives a crash). */
    static final String SPIRIT_TAG = "kingdom_core_spirit";
    private static final String SPIRIT_MODE_PREFIX = "kingdom_core_spirit_mode:";
    private static final Set<UUID> PROMPTED = new HashSet<>();
    static final ResourceLocation BOSS_HEALTH = ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "party_boss_health");
    static final ResourceLocation BOSS_DAMAGE = ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "party_boss_damage");
    /** Draft: extra boss health and damage for each player after the first. */
    static final double BOSS_HEALTH_PER_PLAYER = 0.6;
    static final double BOSS_DAMAGE_PER_PLAYER = 0.1;

    private static final Map<Integer, ActiveRun> RUNS = new LinkedHashMap<>();
    private static final CombatTimer COMBAT = new CombatTimer();
    private static final Map<UUID, Snapshot> KEPT_ITEMS = new HashMap<>();
    private static final Map<UUID, String> LAST_GATE_PROMPT = new HashMap<>();
    private static int nextRunId = 1;

    /** One running dungeon: the rules object plus where its arena is. */
    private static final class ActiveRun {
        final DungeonRun run;
        final DungeonDefinition def;
        final String token = UUID.randomUUID().toString();
        int slot = -1;
        BlockPos center;
        /** True while the party is still in the halls and the boss hasn't been spawned. */
        boolean inHalls() {
            return halls != null && !halls.bossAwake;
        }

        /** Every boss still alive in this run (the Knight Phantoms come as six). */
        final Set<UUID> bossIds = new HashSet<>();
        int bossMissingSeconds;
        /** The halls fought before the boss (a dungeon raid), or null when the run goes straight to the boss. */
        @Nullable DungeonHalls halls;

        ActiveRun(DungeonRun run, DungeonDefinition def) {
            this.run = run;
            this.def = def;
        }
    }

    /** Inventory and XP kept through a death in a dungeon. */
    private record Snapshot(List<ItemStack> items, int level, float progress, int total) {}

    private DungeonManager() {}

    // ---------------------------------------------------------------- queries

    /**
     * True while the player is taking part in a run (lobby, fighting, or down and able to rejoin). Not for someone
     * who left or was sent home, even while their party fights on.
     */
    public static boolean isInRun(UUID player) {
        return runOf(player) != null;
    }

    public static boolean inCombat(ServerPlayer player) {
        return COMBAT.inCombat(player.getUUID(), now(player.server));
    }

    @Nullable
    private static ActiveRun runOf(UUID player) {
        for (ActiveRun ar : RUNS.values()) {
            if (ar.run.isActive(player)) return ar;
        }
        return null;
    }

    /** The tracker line for a player taking part in a run ("Defeat the Hydra!", "Hydra defeated!"), or null. */
    @Nullable
    public static String goalFor(UUID player) {
        ActiveRun ar = runOf(player);
        return ar == null ? null : ar.run.goal(player, ar.def.name(), ar.inHalls());
    }

    /** True in the loot window after a win: the fight is over and the player may leave any way they like. */
    public static boolean wonAndWaiting(UUID player) {
        ActiveRun ar = runOf(player);
        return ar != null && ar.run.phase() == DungeonRun.Phase.LOOT;
    }

    /**
     * Takes a player out of a won run without moving them (they're about to travel: /hub, /home, an NPC trip), so
     * nothing of the dungeon follows them: not the run, the spirit form or the way back.
     * @return true if they were in a loot window
     */
    public static boolean leaveAfterWin(ServerPlayer player) {
        if (!wonAndWaiting(player.getUUID())) return false;
        ActiveRun ar = runOf(player.getUUID());
        ar.run.leave(player.getUUID());
        restoreFromSpirit(player);
        KingdomData data = KingdomData.get(player.server);
        data.player(player.getUUID()).returnPoint = null;
        data.setDirty();
        return true;
    }

    private static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    public static List<Component> describeRuns(MinecraftServer server) {
        List<Component> lines = new ArrayList<>();
        for (ActiveRun ar : RUNS.values()) {
            ServerPlayer leader = server.getPlayerList().getPlayer(ar.run.leader());
            String who = leader != null ? leader.getGameProfile().getName() : "?";
            MutableComponent line = Chat.info("#" + ar.run.id() + " " + ar.def.name() + " led by " + who + ", "
                    + ar.run.phase().name().toLowerCase() + " (" + ar.run.members().size() + "/" + ar.run.maxPlayers() + ")"
                    + (ar.halls != null && server.getLevel(DUNGEON_DIMENSION) != null ? ", " + ar.halls.status(server.getLevel(DUNGEON_DIMENSION)) : "") + " ");
            if (ar.run.phase() == DungeonRun.Phase.LOBBY && ar.run.isPublic()) {
                line.append(Chat.button("JOIN", "/kingdom dungeon join " + ar.run.id(), "Join this fight", ChatFormatting.GREEN));
            }
            lines.add(line);
        }
        return lines;
    }

    // ---------------------------------------------------------------- gates

    public static Component setGate(ServerPlayer player, String dungeonId) {
        if (Definitions.dungeon(dungeonId) == null) return Chat.error("No dungeon called " + dungeonId + ".");
        KingdomData data = KingdomData.get(player.server);
        data.gates().put(dungeonId, GlobalPos.of(player.level().dimension(), player.blockPosition()));
        data.setDirty();
        return Component.literal("Gate for " + dungeonId + " set here.").withStyle(ChatFormatting.GREEN);
    }

    public static Component removeGate(ServerPlayer player, String dungeonId) {
        KingdomData data = KingdomData.get(player.server);
        if (data.gates().remove(dungeonId) == null) return Chat.error("No gate set for " + dungeonId + ".");
        data.setDirty();
        return Chat.info("Gate for " + dungeonId + " removed.");
    }

    private static boolean nearGate(ServerPlayer player, String dungeonId) {
        GlobalPos gate = KingdomData.get(player.server).gates().get(dungeonId);
        return gate != null && gate.dimension().equals(player.level().dimension())
                && player.position().distanceTo(gate.pos().getCenter()) <= GATE_RANGE + 2;
    }

    /** Every second: show particles at gates and offer the Enter buttons to anyone standing at one. */
    private static void tickGates(MinecraftServer server) {
        Map<String, GlobalPos> gates = KingdomData.get(server).gates();
        if (gates.isEmpty()) return;
        for (Map.Entry<String, GlobalPos> g : gates.entrySet()) {
            ServerLevel level = server.getLevel(g.getValue().dimension());
            if (level == null) continue;
            BlockPos p = g.getValue().pos();
            if (!level.getPlayers(pl -> pl.blockPosition().closerThan(p, 32)).isEmpty()) {
                if (g.getKey().equals("naga")) {
                    // Venom: a column of green sparks rising through the portal frame, slime drips at its foot.
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX() + 0.5, p.getY() + 2.5, p.getZ() + 0.5, 30, 0.5, 2.0, 0.5, 0.1);
                    level.sendParticles(ParticleTypes.ITEM_SLIME, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 12, 0.5, 0.6, 0.5, 0.05);
                } else {
                    level.sendParticles(ParticleTypes.PORTAL, p.getX() + 0.5, p.getY() + 1, p.getZ() + 0.5, 30, 0.6, 1.0, 0.6, 0.3);
                }
            }
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String at = null;
            for (Map.Entry<String, GlobalPos> g : gates.entrySet()) {
                if (g.getValue().dimension().equals(player.level().dimension())
                        && player.position().distanceTo(g.getValue().pos().getCenter()) <= GATE_RANGE) {
                    at = g.getKey();
                    break;
                }
            }
            if (at == null) {
                LAST_GATE_PROMPT.remove(player.getUUID());
                continue;
            }
            if (at.equals(LAST_GATE_PROMPT.get(player.getUUID())) || isInRun(player.getUUID())) continue;
            LAST_GATE_PROMPT.put(player.getUUID(), at);
            DungeonDefinition def = Definitions.dungeon(at);
            if (def == null) continue;
            // sealed by the story lock: say what's left instead of offering buttons that would refuse
            Component sealed = com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(player, def);
            if (sealed != null) {
                player.sendSystemMessage(sealed);
                continue;
            }
            player.sendSystemMessage(Component.literal("The " + ArenaTheme.get(def.theme()).lairName + ". ").withStyle(ChatFormatting.DARK_PURPLE)
                    .append(Chat.button("Enter: Public", "/kingdom dungeon enter " + at + " public", "Post a JOIN button in chat. 60 second lobby.", ChatFormatting.GREEN))
                    .append(" ")
                    .append(Chat.button("Enter: Private", "/kingdom dungeon enter " + at + " private", "Just you. Starts right away.", ChatFormatting.YELLOW)));
        }
    }

    // ---------------------------------------------------------------- lobby

    public static Component enter(ServerPlayer player, String dungeonId, boolean isPublic) {
        DungeonDefinition def = Definitions.dungeon(dungeonId);
        if (def == null) return Chat.error("No dungeon called " + dungeonId + ".");
        if (EntityType.byString(def.boss()).isEmpty()) return Chat.error("Boss " + def.boss() + " isn't installed.");
        if (player.server.getLevel(DUNGEON_DIMENSION) == null) return Chat.error("The dungeon dimension is missing. Check the server log.");
        if (!nearGate(player, dungeonId)) return Chat.error("Walk up to the " + def.name() + "'s gate to enter.");
        Component blocked = cantJoinReason(player);
        if (blocked != null) return blocked;
        // the story lock: the boss's story comes first (person 2026-12-18), unless you've beaten it before
        Component sealed = com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(player, def);
        if (sealed != null) return sealed;
        warnUnderLevel(player, def);

        long now = now(player.server);
        int id = nextRunId++;
        DungeonRun run = new DungeonRun(id, dungeonId, player.getUUID(), isPublic, def.maxPlayers(), now, def.lobbySeconds() * 20L);
        ActiveRun ar = new ActiveRun(run, def);
        RUNS.put(id, ar);

        if (!isPublic) {
            startFight(player.server, ar);
            return Chat.info("Private challenge started.");
        }
        broadcastLobby(player.server, ar, player.getGameProfile().getName() + " is challenging the " + def.name());
        player.sendSystemMessage(Chat.info("Lobby open for " + def.lobbySeconds() + "s. ")
                .append(Chat.button("Start now", "/kingdom dungeon start", "Start without waiting", ChatFormatting.GOLD))
                .append(" ")
                .append(Chat.button("Leave", "/kingdom dungeon leave", "Leave the lobby", ChatFormatting.GRAY)));
        return Component.empty();
    }

    /** A heads-up (never a lock) when the player is under the boss's ready level (quest/BossPath, fix #10). */
    static void warnUnderLevel(ServerPlayer player, DungeonDefinition def) {
        int ready = com.dominiontrademarketing.kingdomcore.quest.BossPath.readyLevel(def.id());
        int lv = KingdomData.get(player.server).player(player.getUUID()).level;
        if (ready > 0 && lv < ready) {
            player.sendSystemMessage(Component.literal("Heads up: the " + def.name() + " is meant for Lv " + ready + " (you're Lv " + lv
                    + "). Bring friends, or level up first.").withStyle(ChatFormatting.YELLOW));
        }
    }

    public static Component join(ServerPlayer player, int runId) {
        ActiveRun ar = RUNS.get(runId);
        if (ar == null || ar.run.phase() == DungeonRun.Phase.ENDED) return Chat.error("That fight is over.");
        if (ar.run.isMember(player.getUUID())) return Chat.info("You're already in this one.");
        Component blocked = cantJoinReason(player);
        if (blocked != null) return blocked;
        // joining a friend's fight needs the boss's story too: everyone in the fight has earned it
        Component sealed = com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(player, ar.def);
        if (sealed != null) return sealed;
        return switch (ar.run.join(player.getUUID())) {
            case OK -> {
                broadcastLobby(player.server, ar, player.getGameProfile().getName() + " joined the fight against the " + ar.def.name());
                warnUnderLevel(player, ar.def);
                yield Chat.info("You're in. The fight starts in " + Cooldowns.ticksToSeconds(ar.run.lobbyTicksLeft(now(player.server))) + "s. ")
                        .append(Chat.button("Leave", "/kingdom dungeon leave", "Leave the lobby", ChatFormatting.GRAY));
            }
            case FULL -> Chat.error("That fight is full.");
            case PRIVATE -> Chat.error("That fight is private.");
            case LOBBY_CLOSED -> Chat.error("That fight has already started.");
            case ALREADY_IN -> Chat.info("You're already in this one.");
        };
    }

    public static Component startNow(ServerPlayer player) {
        ActiveRun ar = runOf(player.getUUID());
        if (ar == null || ar.run.phase() != DungeonRun.Phase.LOBBY) return Chat.error("You aren't in a dungeon lobby.");
        if (!ar.run.leader().equals(player.getUUID())) return Chat.error("Only the leader can start early.");
        startFight(player.server, ar);
        return Component.empty();
    }

    public static Component leave(ServerPlayer player) {
        ActiveRun ar = runOf(player.getUUID());
        if (ar == null) {
            // Not in a run, but stranded in the dungeon dimension (for example after a crash): send them home.
            if (player.level().dimension().equals(DUNGEON_DIMENSION)) {
                sendHome(player);
                return Chat.info("Sent you back.");
            }
            return Chat.error("You aren't in a dungeon.");
        }
        DungeonRun.Phase phase = ar.run.phase();
        ar.run.leave(player.getUUID());
        if (phase == DungeonRun.Phase.LOBBY) {
            tellMembers(player.server, ar, Chat.info(player.getGameProfile().getName() + " left the lobby."));
        } else {
            sendHome(player);
        }
        afterChange(player.server, ar, true);
        return Chat.info("You left the " + ar.def.name() + " fight.");
    }

    @Nullable
    private static Component cantJoinReason(ServerPlayer player) {
        if (isInRun(player.getUUID())) return Chat.error("You're already in a dungeon or lobby.");
        if (player.level().dimension().equals(DUNGEON_DIMENSION)) return Chat.error("You're already in a dungeon.");
        if (inCombat(player)) return Chat.error("You can't join while in combat. Try again in a few seconds.");
        if (!player.isAlive() || player.isSpectator()) return Chat.error("You can't join right now.");
        return null;
    }

    private static void broadcastLobby(MinecraftServer server, ActiveRun ar, String headline) {
        MutableComponent msg = Component.literal(headline + " (" + ar.run.members().size() + "/" + ar.run.maxPlayers() + ") ")
                .withStyle(ChatFormatting.LIGHT_PURPLE);
        if (ar.run.members().size() < ar.run.maxPlayers()) {
            msg.append(Chat.button("JOIN", "/kingdom dungeon join " + ar.run.id(), "Join the fight", ChatFormatting.GREEN));
        }
        server.getPlayerList().broadcastSystemMessage(msg, false);
    }

    // ---------------------------------------------------------------- fight

    private static void startFight(MinecraftServer server, ActiveRun ar) {
        ServerLevel level = server.getLevel(DUNGEON_DIMENSION);
        // Drop members who went offline while waiting.
        for (UUID id : new ArrayList<>(ar.run.members())) {
            if (server.getPlayerList().getPlayer(id) == null) ar.run.leave(id);
        }
        if (level == null || ar.run.phase() == DungeonRun.Phase.ENDED) {
            ar.run.end(DungeonRun.Result.CANCELLED);
            afterChange(server, ar);
            return;
        }
        ar.slot = freeSlot();
        ar.center = new BlockPos(SLOT_SPACING / 2 + ar.slot * SLOT_SPACING, ArenaBuilder.FLOOR_Y, SLOT_SPACING / 2);
        // Halls left in this slot by an earlier raid go first; then the arena (which clears its own square).
        DungeonHalls.clearSlot(level, ar.center);
        ArenaBuilder.build(level, ar.center, ar.def.arenaRadius(), ar.def.theme());

        if (ar.def.hasHalls()) {
            // A dungeon raid: the party starts in the entry room and fights through the halls; the boss sleeps.
            ar.halls = new DungeonHalls(ar.def, ar.center, ar.token);
            ar.halls.build(level);
        } else {
            List<Entity> bosses = spawnBosses(level, ar.def, ar.center, ar.token, ar.run.members().size(),
                    PowerScaling.strongest(server, ar.run.members()));
            if (bosses.isEmpty()) {
                ar.run.end(DungeonRun.Result.ABORTED);
                tellMembers(server, ar, Chat.error("The " + ar.def.name() + " couldn't be spawned. Check the server log."));
                afterChange(server, ar);
                return;
            }
            for (Entity boss : bosses) ar.bossIds.add(boss.getUUID());
        }
        ar.run.start();

        KingdomData data = KingdomData.get(server);
        int i = 0;
        int count = ar.run.members().size();
        for (UUID id : ar.run.members()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null) continue;
            data.player(id).returnPoint = new PlayerRecord.ReturnPoint(p.level().dimension().location().toString(),
                    p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
            // Raids start in the entry room; plain boss fights spread players along the arena's south edge. Both face north.
            double[] at = ar.halls != null ? ar.halls.start(i, count) : entrance(ar, i, count);
            p.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y, at[1], 180f, 0f);
            i++;
        }
        data.setDirty();
        if (ar.halls != null) {
            int n = ar.halls.roomCount();
            tellMembers(server, ar, Component.literal("Fight through " + n + (n == 1 ? " room" : " rooms") + " to reach the " + ar.def.name() + ".")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            tellMembers(server, ar, Chat.info("This run: " + String.join(" > ", ar.halls.roomNames()) + "."));
            tellMembers(server, ar, Chat.info("Enemies come in waves, from any side. Each gate opens when its room is clear. Clearing a room heals everyone, and if you fall you come back at the room you're on."));
        } else {
            tellMembers(server, ar, Component.literal("Fight! Defeat the " + ar.def.name() + ".").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
    }

    /**
     * Someone walked into the arena after the halls: the arena closes, everyone still in the halls is brought in,
     * and the boss appears.
     */
    private static void wakeBoss(MinecraftServer server, ActiveRun ar, ServerLevel level) {
        List<ServerPlayer> fighting = watchersIn(server, ar);
        List<Entity> bosses = spawnBosses(level, ar.def, ar.center, ar.token, Math.max(1, fighting.size()),
                PowerScaling.strongestOf(fighting));
        if (bosses.isEmpty()) {
            ar.run.end(DungeonRun.Result.ABORTED);
            tellMembers(server, ar, Chat.error("The " + ar.def.name() + " couldn't be spawned. Check the server log."));
            return;
        }
        for (Entity boss : bosses) ar.bossIds.add(boss.getUUID());
        int power = bosses.get(0).getPersistentData().getInt(PowerScaling.LEVEL_KEY);
        tellMembers(server, ar, Chat.info("The " + ar.def.name() + " fights at Lv " + power
                + (power > com.dominiontrademarketing.kingdomcore.rules.BossPower.readyLevel(ar.def.tier()) ? " (it rises to your strongest fighter)." : ".")));
        ar.halls.wake(level);
        int i = 0;
        for (UUID id : ar.run.members()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null || !p.isAlive() || !p.level().dimension().equals(DUNGEON_DIMENSION)) continue;
            double x = p.getX() - ar.center.getX() - 0.5;
            double z = p.getZ() - ar.center.getZ() - 0.5;
            if (isSpirit(p)) {
                double[] at = entrance(ar, 0, 1);
                p.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y + 6, at[1], 180f, 30f);
            } else if (x * x + z * z > Math.pow(ar.def.arenaRadius() - 3, 2)) {
                double[] at = entrance(ar, i++, ar.run.members().size());
                p.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y, at[1], 180f, 0f);
            }
            DungeonHalls.title(p, Component.literal("The " + ar.def.name()).withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD),
                    Component.literal("wakes").withStyle(ChatFormatting.GRAY));
        }
        tellMembers(server, ar, Component.literal("The way back closes. Defeat the " + ar.def.name() + "!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
    }

    /** Fighters of a run who are up and in the dungeon (not spirits). */
    private static List<ServerPlayer> fightersIn(MinecraftServer server, ActiveRun ar) {
        List<ServerPlayer> out = new ArrayList<>();
        for (UUID id : ar.run.inFight()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && p.isAlive() && !isSpirit(p) && p.level().dimension().equals(DUNGEON_DIMENSION)) out.add(p);
        }
        return out;
    }

    /**
     * The fighters of the raid a room enemy belongs to (for shared loot), or nobody. The boss isn't included: its loot
     * is rolled for every fighter by {@link BossLoot}.
     */
    public static List<ServerPlayer> raidMates(Entity dead) {
        if (!dead.getTags().contains(RUN_TAG) || !(dead.level() instanceof ServerLevel level)) return List.of();
        ActiveRun ar = runByToken(dead);
        if (ar == null || EntityType.getKey(dead.getType()).toString().equals(ar.def.boss())) return List.of();
        return fightersIn(level.getServer(), ar);
    }

    /** Everyone in a run who is in the dungeon right now (fighters and spirits). */
    private static List<ServerPlayer> watchersIn(MinecraftServer server, ActiveRun ar) {
        List<ServerPlayer> out = new ArrayList<>();
        for (UUID id : ar.run.members()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && p.level().dimension().equals(DUNGEON_DIMENSION)) out.add(p);
        }
        return out;
    }

    /** Where someone comes back in, or a spirit watches from: the hall being fought, or the arena entrance. */
    private static double[] comeback(ActiveRun ar) {
        return ar.inHalls() ? ar.halls.comeback() : entrance(ar, 0, 1);
    }

    /** Admin and play test: wake or clear the next hall of your raid ({@code all}: every hall, then into the arena). */
    public static Component adminSkip(ServerPlayer player, boolean all) {
        ActiveRun ar = runOf(player.getUUID());
        if (ar == null || ar.run.phase() != DungeonRun.Phase.FIGHT) return Chat.error("You aren't in a dungeon fight.");
        if (ar.halls == null) return Chat.error("The " + ar.def.name() + " has no rooms before the boss.");
        ServerLevel level = player.server.getLevel(DUNGEON_DIMENSION);
        if (level == null) return Chat.error("The dungeon dimension is missing.");
        return ar.halls.skip(level, player, fightersIn(player.server, ar), watchersIn(player.server, ar), all);
    }

    /**
     * Spawns the dungeon's boss (or bosses, in a small circle around the center), made tougher for bigger parties
     * (see {@link #scaleBoss}). Empty if none could be spawned.
     */
    public static List<Entity> spawnBosses(ServerLevel level, DungeonDefinition def, BlockPos center, String token, int players, int strongest) {
        List<Entity> out = new ArrayList<>();
        int power = com.dominiontrademarketing.kingdomcore.rules.BossPower.powerLevel(def.tier(), strongest);
        for (int i = 0; i < def.bossCount(); i++) {
            Entity boss = spawnBoss(level, def, center, token, i);
            if (boss != null) {
                PowerScaling.boss(boss, def, power);
                scaleBoss(boss, players);
                out.add(boss);
            }
        }
        if (out.size() < def.bossCount()) {
            KingdomCore.LOGGER.error("Dungeon {}: only {} of {} bosses spawned", def.id(), out.size(), def.bossCount());
            out.forEach(Entity::discard);
            out.clear();
        }
        return out;
    }

    /**
     * Party scaling (person 2026-12-18: "Make the difficulty tied to how many people are fighting the boss"). Draft:
     * each player after the first adds 60% health and 10% damage. Mostly health, since extra damage on top of more
     * enemies just feels unfair (Diablo 3 dropped its co-op damage boost for that reason).
     */
    static void scaleBoss(Entity boss, int players) {
        if (!(boss instanceof LivingEntity le) || players <= 1) return;
        int extra = players - 1;
        var health = le.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        if (health != null) {
            health.addOrReplacePermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(BOSS_HEALTH,
                    BOSS_HEALTH_PER_PLAYER * extra, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            le.setHealth(le.getMaxHealth());
        }
        var damage = le.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
        if (damage != null) {
            damage.addOrReplacePermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(BOSS_DAMAGE,
                    BOSS_DAMAGE_PER_PLAYER * extra, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    /** Spawns one boss by id, with its home point at the arena center so it stays in the arena. */
    @Nullable
    private static Entity spawnBoss(ServerLevel level, DungeonDefinition def, BlockPos center, String token, int number) {
        Optional<EntityType<?>> type = EntityType.byString(def.boss());
        if (type.isEmpty()) {
            KingdomCore.LOGGER.error("Dungeon {}: unknown boss {}", def.id(), def.boss());
            return null;
        }
        Entity boss = type.get().create(level);
        if (boss == null) return null;
        double x = center.getX() + 0.5;
        double z = center.getZ() + 0.5;
        if (def.bossCount() > 1) {
            // Same circle the Twilight Forest spawner uses for the Knight Phantoms.
            double angle = Math.toRadians(360.0 / def.bossCount() * number);
            x += Math.cos(angle) * 4;
            z += Math.sin(angle) * 4;
        }
        boss.moveTo(x, center.getY(), z, 0f, 0f);
        // Twilight Forest bosses read their home point from "HomePos" (a GlobalPos). Their loot chest goes one block below it.
        CompoundTag tag = new CompoundTag();
        boss.saveWithoutId(tag);
        GlobalPos home = GlobalPos.of(level.dimension(), center);
        GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, home).result().ifPresent(t -> tag.put("HomePos", t));
        // Knight Phantoms each need their own number (0 to 5) to pick their place in the formation.
        if (def.bossCount() > 1) tag.putInt("MyNumber", number);
        boss.load(tag);
        boss.moveTo(x, center.getY(), z, 0f, 0f);
        if (boss instanceof Mob mob) {
            EventHooks.finalizeMobSpawn(mob, level, level.getCurrentDifficultyAt(center), MobSpawnType.EVENT, null);
            mob.setPersistenceRequired();
        }
        boss.addTag(RUN_TAG);
        boss.addTag(TOKEN_PREFIX + token);
        if (!level.addFreshEntity(boss)) return null;
        return boss;
    }

    private static int freeSlot() {
        Set<Integer> used = new HashSet<>();
        for (ActiveRun ar : RUNS.values()) {
            if (ar.slot >= 0 && ar.run.phase() != DungeonRun.Phase.ENDED) used.add(ar.slot);
        }
        int slot = 0;
        while (used.contains(slot)) slot++;
        return slot;
    }

    @Nullable
    private static ActiveRun runByToken(Entity entity) {
        for (String tag : entity.getTags()) {
            if (!tag.startsWith(TOKEN_PREFIX)) continue;
            String token = tag.substring(TOKEN_PREFIX.length());
            for (ActiveRun ar : RUNS.values()) {
                if (ar.token.equals(token) && ar.run.phase() != DungeonRun.Phase.ENDED) return ar;
            }
        }
        return null;
    }

    /** Who gets a boss clear: every fighter of the run, and their party members in the dungeon. */
    static Set<UUID> creditedFor(MinecraftServer server, ActiveRun ar) {
        Set<UUID> out = new LinkedHashSet<>(ar.run.fought());
        ServerLevel level = server.getLevel(DUNGEON_DIMENSION);
        for (UUID id : new ArrayList<>(out)) {
            for (UUID mate : com.dominiontrademarketing.kingdomcore.party.PartyManager.members(id)) {
                ServerPlayer m = server.getPlayerList().getPlayer(mate);
                if (m != null && level != null && m.level() == level && m.blockPosition().closerThan(ar.center, ar.def.arenaRadius() + 64)) out.add(mate);
            }
        }
        return out;
    }

    /**
     * Gives one player a boss clear: the clear itself (quests, story, boss path and gear gates all read it), and if
     * they're online the coins, XP and Twilight Forest advancement. Offline players get the advancement when they log
     * in ({@link #syncClearAdvancements}). Returns true if it was their first clear of this boss.
     */
    public static boolean creditClear(MinecraftServer server, DungeonDefinition def, UUID id) {
        KingdomData data = KingdomData.get(server);
        PlayerRecord record = data.player(id);
        boolean first = record.bossClears.add(def.id());
        data.setDirty();
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) {
            com.dominiontrademarketing.kingdomcore.economy.Coins.give(p, def.coinReward(), def.name() + " defeated");
            com.dominiontrademarketing.kingdomcore.level.Levels.onBossClear(p, def.name(), first);
            grantAdvancement(p, def.advancement());
            if (first) {
                // Say exactly what opened up, like the "new feature unlocked" notes of FFXIV and Diablo (benchmark 2026-12-18)
                p.sendSystemMessage(Component.literal("New clear: " + def.name() + "! Unlocked:").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                for (String line : com.dominiontrademarketing.kingdomcore.quest.BossPath.unlockLines(def.id()))
                    p.sendSystemMessage(Component.literal(" \u2022 " + line).withStyle(ChatFormatting.YELLOW));
                p.sendSystemMessage(Chat.button("[Open Journey]", "/kingdom bosses", "Your next boss and how to get ready", ChatFormatting.AQUA));
            }
            com.dominiontrademarketing.kingdomcore.kingdom.KingdomGuide.onBossClear(p, def.id(), first);
        }
        return first;
    }

    /** Grants the Twilight Forest advancement of every boss a player has cleared (a clear while offline, or older misses). */
    public static void syncClearAdvancements(ServerPlayer player) {
        for (String clear : KingdomData.get(player.server).player(player.getUUID()).bossClears) {
            DungeonDefinition def = Definitions.dungeon(clear);
            if (def != null) grantAdvancement(player, def.advancement());
        }
    }

    /** Admin: give a player a boss clear they missed (coins, XP, advancement, quests and story). */
    public static Component adminCredit(MinecraftServer server, ServerPlayer target, String dungeonId) {
        DungeonDefinition def = Definitions.dungeon(dungeonId);
        if (def == null) return Chat.error("No boss '" + dungeonId + "'. Bosses: " + String.join(", ", Definitions.dungeons().keySet()));
        boolean first = creditClear(server, def, target.getUUID());
        return Chat.info(target.getGameProfile().getName() + (first ? " now has the " : " already had the ") + def.name() + " clear"
                + (first ? " (coins, XP, advancement, quests and story)." : "; the advancement is checked again."));
    }

    private static void onBossKilled(MinecraftServer server, ActiveRun ar) {
        ar.run.bossKilled(now(server), ar.def.lootSeconds() * 20L);
        // The fight is over for everyone: nobody stays "in combat", and the fallen stand up for the loot window.
        for (UUID id : ar.run.fought()) COMBAT.forget(id);
        for (UUID id : new ArrayList<>(ar.run.downed())) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && p.isAlive()) reviveForLoot(p, ar);
        }
        KingdomData data = KingdomData.get(server);
        List<String> names = new ArrayList<>();
        // Everyone who took part gets the full clear (play test 2026-12-18: a friend got the Hydra, the person didn't):
        // every fighter of the run, fallen or not, plus their party members watching in the arena. Every fighter
        // has done this boss's story (or beaten it before): the story lock in enter/join sees to that.
        for (UUID id : creditedFor(server, ar)) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) names.add(p.getGameProfile().getName());
            creditClear(server, ar.def, id);
        }
        data.setDirty();
        server.getPlayerList().broadcastSystemMessage(Component.literal("The " + ar.def.name() + " has been defeated by " + String.join(", ", names) + "!")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
        tellMembers(server, ar, Chat.info("Loot window: " + ar.def.lootSeconds() + "s. Your loot went straight into your bag (each of you rolled your own). ")
                .append(Chat.button("Leave now", "/kingdom dungeon leave", "Go back to where you were", ChatFormatting.GRAY)));
    }

    /**
     * After a win a fallen fighter (a spirit, or someone just respawning) is put back on their feet in the arena for
     * the loot window, and goes home with everyone else.
     */
    private static void reviveForLoot(ServerPlayer player, ActiveRun ar) {
        if (!ar.run.revive(player.getUUID())) return;
        restoreFromSpirit(player);
        ServerLevel level = player.server.getLevel(DUNGEON_DIMENSION);
        if (level != null && ar.center != null) {
            double[] at = entrance(ar, 0, 1);
            player.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y, at[1], 180f, 0f);
        }
        player.setHealth(player.getMaxHealth());
        player.sendSystemMessage(Chat.info("The " + ar.def.name() + " is down! You're back on your feet until everyone heads home."));
    }

    /** Grants every criterion of a Twilight Forest progress advancement, so its biomes unlock too. */
    private static void grantAdvancement(ServerPlayer player, String id) {
        if (id == null || id.isEmpty()) return;
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return;
        AdvancementHolder holder = player.server.getAdvancements().get(rl);
        if (holder == null) {
            KingdomCore.LOGGER.warn("Advancement {} not found", id);
            return;
        }
        AdvancementProgress progress = player.getAdvancements().getOrStartProgress(holder);
        for (String criterion : progress.getRemainingCriteria()) {
            player.getAdvancements().award(holder, criterion);
        }
    }

    /** Ends a run if its rules say it's over, sends people home and clears the arena. */
    private static void afterChange(MinecraftServer server, ActiveRun ar) {
        afterChange(server, ar, false);
    }

    /** @param byLeaving the last fighter left with /kingdom dungeon leave (nobody actually fell) */
    private static void afterChange(MinecraftServer server, ActiveRun ar, boolean byLeaving) {
        if (ar.run.phase() != DungeonRun.Phase.ENDED) return;
        switch (ar.run.result()) {
            case WIPE -> tellFought(server, ar, byLeaving
                    ? Chat.info("Nobody is left fighting, so the " + ar.def.name() + " run is over and the arena resets.")
                    : Chat.error("Everyone is down, so the " + ar.def.name() + " run is over. You keep all your items and everything you picked up."));
            case CANCELLED -> server.getPlayerList().broadcastSystemMessage(Chat.info("The " + ar.def.name() + " challenge was called off."), false);
            case ABORTED -> tellFought(server, ar, Chat.error("The " + ar.def.name() + " run was stopped."));
            default -> { }
        }
        for (UUID id : ar.run.members()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && p.isAlive() && p.level().dimension().equals(DUNGEON_DIMENSION)) sendHome(p);
        }
        clearArena(server, ar);
        RUNS.remove(ar.run.id());
    }

    private static void clearArena(MinecraftServer server, ActiveRun ar) {
        ServerLevel level = server.getLevel(DUNGEON_DIMENSION);
        if (level == null || ar.center == null) return;
        for (Entity e : level.getEntitiesOfClass(Entity.class, ArenaBuilder.bounds(ar.center, ar.def.arenaRadius()), e -> !(e instanceof Player))) {
            e.discard();
        }
        if (ar.halls != null) {
            ar.halls.end();
            for (Entity e : level.getEntitiesOfClass(Entity.class, DungeonHalls.bounds(ar.center, ar.def.arenaRadius()), e -> !(e instanceof Player))) {
                e.discard();
            }
        }
        for (UUID id : ar.bossIds) {
            Entity boss = level.getEntity(id);
            if (boss != null) boss.discard();
        }
    }

    /** Sends a player back to where they entered from, and forgets the return point. */
    public static void sendHome(ServerPlayer player) {
        restoreFromSpirit(player);
        KingdomData data = KingdomData.get(player.server);
        PlayerRecord record = data.player(player.getUUID());
        PlayerRecord.ReturnPoint rp = record.returnPoint;
        record.returnPoint = null;
        data.setDirty();
        ServerLevel target = null;
        if (rp != null) {
            ResourceLocation dim = ResourceLocation.tryParse(rp.dimension());
            if (dim != null) target = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, dim));
        }
        if (target == null || target.dimension().equals(DUNGEON_DIMENSION)) {
            ServerLevel overworld = player.server.overworld();
            BlockPos spawn = overworld.getSharedSpawnPos();
            player.teleportTo(overworld, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
            return;
        }
        player.teleportTo(target, rp.x(), rp.y(), rp.z(), rp.yaw(), rp.pitch());
    }

    private static void tellMembers(MinecraftServer server, ActiveRun ar, Component msg) {
        for (UUID id : ar.run.members()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) p.sendSystemMessage(msg);
        }
    }

    private static void tellFought(MinecraftServer server, ActiveRun ar, Component msg) {
        tellMembers(server, ar, msg);
    }

    private static String nameOf(String dungeonId) {
        DungeonDefinition def = Definitions.dungeon(dungeonId);
        return def != null ? def.name() : dungeonId;
    }

    // ---------------------------------------------------------------- ticking

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) return;
        tickGates(server);
        long now = now(server);
        ServerLevel dungeons = server.getLevel(DUNGEON_DIMENSION);
        for (ActiveRun ar : new ArrayList<>(RUNS.values())) {
            DungeonRun run = ar.run;
            switch (run.phase()) {
                case LOBBY -> {
                    long secs = Cooldowns.ticksToSeconds(run.lobbyTicksLeft(now));
                    if (run.lobbyExpired(now)) {
                        startFight(server, ar);
                    } else if (secs == 30 || secs == 10) {
                        tellMembers(server, ar, Chat.info("The fight starts in " + secs + "s."));
                    }
                }
                case FIGHT -> {
                    tickFallen(server, ar, dungeons, now);
                    // Anyone who left the arena some other way is out.
                    for (UUID id : new ArrayList<>(run.inFight())) {
                        ServerPlayer p = server.getPlayerList().getPlayer(id);
                        if (p == null || !p.isAlive()) continue;
                        if (!p.level().dimension().equals(DUNGEON_DIMENSION)) {
                            run.markOut(id);
                            KingdomData data = KingdomData.get(server);
                            data.player(id).returnPoint = null;
                            data.setDirty();
                        }
                    }
                    if (ar.inHalls()) {
                        if (dungeons != null && run.phase() == DungeonRun.Phase.FIGHT
                                && ar.halls.tick(dungeons, fightersIn(server, ar), watchersIn(server, ar))) {
                            wakeBoss(server, ar, dungeons);
                        }
                        break;
                    }
                    int present = 0;
                    if (dungeons != null) {
                        for (UUID id : ar.bossIds) if (dungeons.getEntity(id) != null) present++;
                    }
                    if (present == 0) {
                        if (++ar.bossMissingSeconds >= BOSS_MISSING_LIMIT_SECONDS) {
                            KingdomCore.LOGGER.warn("Dungeon run {}: boss went missing, ending run", run.id());
                            run.end(DungeonRun.Result.ABORTED);
                        }
                    } else {
                        ar.bossMissingSeconds = 0;
                        // A boss that vanished while the others are still here (same arena, so its chunk is loaded) is gone for good.
                        if (present < ar.bossIds.size()) ar.bossIds.removeIf(id -> dungeons.getEntity(id) == null);
                    }
                }
                case LOOT -> {
                    // Nobody waits as a spirit after a win: anyone who respawns now stands up in the arena.
                    for (UUID id : new ArrayList<>(run.downed())) {
                        ServerPlayer p = server.getPlayerList().getPlayer(id);
                        if (p != null && p.isAlive()) reviveForLoot(p, ar);
                    }
                    // The boss's own shared chest (Twilight Forest) would give one player everything: loot is per player now.
                    if (dungeons != null && ar.center != null) BossLoot.removeChests(dungeons, ar.center);
                    if (run.lootExpired(now) || run.lootAbandoned()) {
                        run.end(DungeonRun.Result.WIN);
                    } else {
                        long secs = Cooldowns.ticksToSeconds(run.lootTicksLeft(now));
                        for (UUID id : run.members()) {
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (p != null && p.level().dimension().equals(DUNGEON_DIMENSION)) {
                                p.displayClientMessage(Component.literal("Returning in " + secs + "s").withStyle(ChatFormatting.GOLD), true);
                            }
                        }
                    }
                }
                case ENDED -> { }
            }
            afterChange(server, ar);
        }
    }

    // ---------------------------------------------------------------- events

    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (!(dead.level() instanceof ServerLevel level)) return;
        MinecraftServer server = level.getServer();

        if (dead.getTags().contains(RUN_TAG)) {
            ActiveRun ar = runByToken(dead);
            if (ar != null && ar.run.phase() == DungeonRun.Phase.FIGHT && ar.bossIds.remove(dead.getUUID())) {
                if (ar.bossIds.isEmpty()) {
                    BossLoot.give(server, ar.run.fought(), dead, event.getSource(), ar.def.bossCount());
                    onBossKilled(server, ar);
                } else {
                    tellMembers(server, ar, Component.literal(ar.bossIds.size() + " left!").withStyle(ChatFormatting.GOLD));
                }
            }
            return;
        }

        if (dead instanceof ServerPlayer player && level.dimension().equals(DUNGEON_DIMENSION)) {
            // No items are lost in a dungeon: keep the inventory and XP for the respawn.
            List<ItemStack> items = new ArrayList<>();
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) items.add(player.getInventory().getItem(i).copy());
            Snapshot snap = new Snapshot(items, player.experienceLevel, player.experienceProgress, player.totalExperience);
            KEPT_ITEMS.put(player.getUUID(), snap);
            // Also saved with the player, so a server restart while they're on the death screen loses nothing (audit 2026-12-19).
            saveKept(player, snap);
            player.getInventory().clearContent();
            ActiveRun ar = runOf(player.getUUID());
            if (ar != null) {
                if (ar.run.fall(player.getUUID(), now(server), REJOIN_SECONDS * 20L)) {
                    PROMPTED.remove(player.getUUID());
                    int left = ar.run.rejoinsLeft(player.getUUID());
                    player.sendSystemMessage(Chat.info("You fell. Respawn to watch as a spirit; you can rejoin the fight in "
                            + REJOIN_SECONDS + "s (" + left + (left == 1 ? " rejoin" : " rejoins") + " left after this)."));
                    tellMembers(server, ar, Chat.info(player.getGameProfile().getName() + " fell and can rejoin in " + REJOIN_SECONDS + "s."));
                } else if (ar.run.isMember(player.getUUID()) && ar.run.phase() == DungeonRun.Phase.FIGHT) {
                    player.sendSystemMessage(Chat.error("You fell with no rejoins left. You'll be sent back; your items are safe."));
                }
                afterChange(server, ar);
            }
        }
    }

    public static void onExperienceDrop(LivingExperienceDropEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && KEPT_ITEMS.containsKey(player.getUUID())) event.setCanceled(true);
    }

    private static final String KEPT_KEY = "kingdom_core_dungeon_kept";

    /** Writes a fallen fighter's inventory and XP into their persisted data (survives a restart on the death screen). */
    static void saveKept(ServerPlayer player, Snapshot snap) {
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < snap.items().size(); i++) {
            ItemStack stack = snap.items().get(i);
            if (stack.isEmpty()) continue;
            CompoundTag t = new CompoundTag();
            t.putInt("Slot", i);
            t.put("Item", stack.save(player.registryAccess()));
            list.add(t);
        }
        CompoundTag kept = new CompoundTag();
        kept.put("Items", list);
        kept.putInt("Level", snap.level());
        kept.putFloat("Progress", snap.progress());
        kept.putInt("Total", snap.total());
        CompoundTag persisted = player.getPersistentData().getCompound(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG);
        persisted.put(KEPT_KEY, kept);
        player.getPersistentData().put(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG, persisted);
    }

    /** The snapshot saved on the player that died (the old entity of a respawn), or null. */
    @Nullable
    static Snapshot loadKept(ServerPlayer player, net.minecraft.world.entity.player.Player original) {
        CompoundTag persisted = original.getPersistentData().getCompound(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG);
        if (!persisted.contains(KEPT_KEY)) return null;
        CompoundTag kept = persisted.getCompound(KEPT_KEY);
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) items.add(ItemStack.EMPTY);
        net.minecraft.nbt.ListTag list = kept.getList("Items", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int k = 0; k < list.size(); k++) {
            CompoundTag t = list.getCompound(k);
            int slot = t.getInt("Slot");
            if (slot >= 0 && slot < items.size()) items.set(slot, ItemStack.parseOptional(player.registryAccess(), t.getCompound("Item")));
        }
        return new Snapshot(items, kept.getInt("Level"), kept.getFloat("Progress"), kept.getInt("Total"));
    }

    /** Boot check: a saved snapshot reads back slot for slot with its XP, and is cleared after. */
    public static String keptSelfTest(ServerPlayer p) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) items.add(ItemStack.EMPTY);
        items.set(3, new ItemStack(net.minecraft.world.item.Items.BREAD, 7));
        items.set(10, new ItemStack(net.minecraft.world.item.Items.POTION));
        saveKept(p, new Snapshot(items, 12, 0.5f, 345));
        Snapshot back = loadKept(p, p);
        clearKept(p);
        List<String> bad = new ArrayList<>();
        if (back == null) return "FAIL nothing saved";
        if (!back.items().get(3).is(net.minecraft.world.item.Items.BREAD) || back.items().get(3).getCount() != 7) bad.add("bread not in slot 3");
        if (!back.items().get(10).is(net.minecraft.world.item.Items.POTION)) bad.add("potion not in slot 10");
        if (back.level() != 12 || back.total() != 345) bad.add("xp " + back.level() + "/" + back.total());
        if (loadKept(p, p) != null) bad.add("not cleared");
        return bad.isEmpty() ? "OK" : "FAIL " + bad;
    }

    static void clearKept(ServerPlayer player) {
        CompoundTag persisted = player.getPersistentData().getCompound(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG);
        if (!persisted.contains(KEPT_KEY)) return;
        persisted.remove(KEPT_KEY);
        player.getPersistentData().put(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG, persisted);
    }

    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath() || !(event.getEntity() instanceof ServerPlayer player)) return;
        Snapshot kept = KEPT_ITEMS.remove(player.getUUID());
        if (kept == null) kept = loadKept(player, event.getOriginal());
        clearKept(player);
        if (kept == null) return;
        for (int i = 0; i < kept.items().size() && i < player.getInventory().getContainerSize(); i++) {
            player.getInventory().setItem(i, kept.items().get(i));
        }
        player.experienceLevel = kept.level();
        player.experienceProgress = kept.progress();
        player.totalExperience = kept.total();
    }

    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player)) return;
        BossLoot.handWaiting(player);
        ActiveRun downedIn = runOf(player.getUUID());
        if (downedIn != null && downedIn.run.isDowned(player.getUUID())) {
            if (downedIn.run.phase() == DungeonRun.Phase.LOOT) reviveForLoot(player, downedIn);
            else becomeSpirit(player, downedIn);
            return;
        }
        if (KingdomData.get(player.server).player(player.getUUID()).returnPoint != null && !isFighting(player.getUUID())) {
            sendHome(player);
            player.sendSystemMessage(Chat.info("You fell in the dungeon and were sent back. Your items are safe."));
        }
    }

    // ---------------------------------------------------------------- falling and rejoining

    /** Where fighters stand at the start and come back in: the south edge, facing the boss. */
    private static double[] entrance(ActiveRun ar, int i, int count) {
        double angle = Math.PI / 2 + (i - (count - 1) / 2.0) * 0.15;
        double dist = ar.def.arenaRadius() - 4;
        return new double[] {ar.center.getX() + 0.5 + Math.cos(angle) * dist, ar.center.getZ() + 0.5 + Math.sin(angle) * dist};
    }

    /** A fallen fighter watches the fight as a spirit (spectator, kept inside the arena) until they choose. */
    static void becomeSpirit(ServerPlayer player, ActiveRun ar) {
        ServerLevel level = player.server.getLevel(DUNGEON_DIMENSION);
        if (level == null || ar.center == null) return;
        if (!player.getTags().contains(SPIRIT_TAG)) {
            player.getTags().removeIf(t -> t.startsWith(SPIRIT_MODE_PREFIX));
            player.addTag(SPIRIT_MODE_PREFIX + player.gameMode.getGameModeForPlayer().getName());
            player.addTag(SPIRIT_TAG);
        }
        player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        double[] at = comeback(ar);
        player.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y + 6, at[1], 180f, 30f);
    }

    /** Gives a spirit their game mode back (safe to call on anyone). */
    static void restoreFromSpirit(ServerPlayer player) {
        if (!player.getTags().contains(SPIRIT_TAG)) return;
        net.minecraft.world.level.GameType mode = net.minecraft.world.level.GameType.SURVIVAL;
        for (String t : player.getTags()) {
            if (t.startsWith(SPIRIT_MODE_PREFIX)) mode = net.minecraft.world.level.GameType.byName(t.substring(SPIRIT_MODE_PREFIX.length()), mode);
        }
        if (mode == net.minecraft.world.level.GameType.SPECTATOR) mode = net.minecraft.world.level.GameType.SURVIVAL;
        player.getTags().removeIf(t -> t.equals(SPIRIT_TAG) || t.startsWith(SPIRIT_MODE_PREFIX));
        player.setGameMode(mode);
        PROMPTED.remove(player.getUUID());
    }

    public static boolean isSpirit(ServerPlayer player) {
        return player.getTags().contains(SPIRIT_TAG);
    }

    /** "Rejoin the fight": back at the arena entrance with 3 seconds of protection. */
    public static Component rejoin(ServerPlayer player) {
        ActiveRun ar = runOf(player.getUUID());
        if (ar == null || !ar.run.isDowned(player.getUUID())) return Chat.error("You aren't waiting to rejoin a fight.");
        if (!player.isAlive()) return Chat.error("Respawn first.");
        long left = ar.run.rejoinTicksLeft(player.getUUID(), now(player.server));
        if (left > 0) return Chat.info("You can rejoin in " + Cooldowns.ticksToSeconds(left) + "s.");
        ServerLevel level = player.server.getLevel(DUNGEON_DIMENSION);
        if (level == null || !ar.run.rejoin(player.getUUID(), now(player.server))) return Chat.error("The fight is over.");
        restoreFromSpirit(player);
        double[] at = comeback(ar);
        player.teleportTo(level, at[0], ArenaBuilder.FLOOR_Y, at[1], 180f, 0f);
        player.setHealth(player.getMaxHealth());
        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 60, 4, false, false, true));
        tellMembers(player.server, ar, Chat.info(player.getGameProfile().getName() + " is back in the fight!"));
        int n = ar.run.rejoinsLeft(player.getUUID());
        return Chat.info("Back in! " + n + (n == 1 ? " rejoin" : " rejoins") + " left this run.");
    }

    /** The choice screen once the wait is over. */
    private static void promptRejoin(ServerPlayer player, ActiveRun ar) {
        int n = ar.run.rejoinsLeft(player.getUUID());
        var d = new com.dominiontrademarketing.kingdomcore.network.ClientSync.Dialog("You fell", "minecraft:totem_of_undying");
        d.subtitle(ar.def.name());
        d.greet(ar.run.inFight().isEmpty() ? (ar.inHalls() ? "The rooms wait. Cleared rooms stay cleared." : "The boss is waiting. It keeps the damage you did.")
                : "Your party is still fighting.");
        d.chip(n + (n == 1 ? " rejoin" : " rejoins") + " left after this", n > 0 ? "info" : "warn");
        d.chip("Items safe", "good");
        d.action("minecraft:iron_sword", "Rejoin the fight", ar.inHalls() ? "Back at the room you're on, full health" : "Back at the entrance, full health", "kingdom dungeon rejoin");
        d.action("minecraft:oak_door", "Leave the dungeon", "Back to where you came in", "kingdom dungeon leave");
        d.close("Keep watching");
        com.dominiontrademarketing.kingdomcore.network.ClientSync.openDialog(player, d);
        player.sendSystemMessage(Chat.info("Ready: ")
                .append(Chat.button("Rejoin", "/kingdom dungeon rejoin", "Back into the fight at the entrance", ChatFormatting.GREEN))
                .append(Component.literal(" "))
                .append(Chat.button("Leave", "/kingdom dungeon leave", "Back to where you came in", ChatFormatting.GRAY)));
    }

    /** Every second: spirits see the countdown, get the choice, stay in the arena, and time out if away. */
    private static void tickFallen(MinecraftServer server, ActiveRun ar, ServerLevel dungeons, long now) {
        for (UUID id : new ArrayList<>(ar.run.downed())) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            long readyAt = ar.run.rejoinAt(id);
            if (now >= readyAt + CHOICE_TIMEOUT_SECONDS * 20L) {
                ar.run.markOut(id);
                if (p != null) {
                    p.sendSystemMessage(Chat.info("You didn't rejoin, so you were sent back. Your items are safe."));
                    if (p.isAlive() && p.level().dimension().equals(DUNGEON_DIMENSION)) sendHome(p);
                }
                continue;
            }
            if (p == null || !p.isAlive() || !isSpirit(p)) continue;
            boolean away = ar.inHalls() ? !ar.halls.inside(p.getX(), p.getZ())
                    : p.distanceToSqr(ar.center.getX() + 0.5, p.getY(), ar.center.getZ() + 0.5) > Math.pow(ar.def.arenaRadius() + 6, 2);
            if (dungeons != null && ar.center != null && p.level() == dungeons && away) {
                double[] at = comeback(ar);
                p.teleportTo(dungeons, at[0], ArenaBuilder.FLOOR_Y + 6, at[1], p.getYRot(), p.getXRot());
            }
            long left = ar.run.rejoinTicksLeft(id, now);
            if (left > 0) {
                p.displayClientMessage(Component.literal("Rejoin in " + Cooldowns.ticksToSeconds(left) + "s").withStyle(ChatFormatting.GOLD), true);
            } else {
                p.displayClientMessage(Component.literal("Rejoin or leave: /kingdom dungeon rejoin").withStyle(ChatFormatting.GREEN), true);
                if (PROMPTED.add(id)) promptRejoin(p, ar);
            }
        }
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        syncClearAdvancements(player);
        boolean hasReturn = KingdomData.get(player.server).player(player.getUUID()).returnPoint != null;
        if ((hasReturn || isSpirit(player) || player.level().dimension().equals(DUNGEON_DIMENSION)) && !isFighting(player.getUUID())) {
            sendHome(player);
            player.sendSystemMessage(Chat.info("You were sent back from the dungeon."));
        }
    }

    /** Ends the player's "in combat" time now (CI boot check: its game clock doesn't move between parts). */
    public static void forgetCombat(UUID player) {
        COMBAT.forget(player);
    }

    /** Starts the player's "in combat" time now (boot checks of things that are blocked mid-fight). */
    public static void markCombat(ServerPlayer player) {
        COMBAT.mark(player.getUUID(), now(player.server));
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        LAST_GATE_PROMPT.remove(id);
        COMBAT.forget(id);
        ActiveRun ar = runOf(id);
        if (ar == null || !(event.getEntity() instanceof ServerPlayer player)) return;
        ar.run.leave(id);
        if (ar.run.phase() == DungeonRun.Phase.LOBBY) {
            tellMembers(player.server, ar, Chat.info(player.getGameProfile().getName() + " left the lobby."));
        }
        afterChange(player.server, ar);
    }

    private static boolean isFighting(UUID player) {
        ActiveRun ar = runOf(player);
        return ar != null && ar.run.isFighting(player);
    }

    /** Players are in combat for 10 seconds after dealing or taking damage from a mob or player. */
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity attacker = event.getSource().getEntity();
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        long now = now(level.getServer());
        if (event.getEntity() instanceof ServerPlayer victim && attacker instanceof LivingEntity) COMBAT.mark(victim.getUUID(), now);
        if (attacker instanceof ServerPlayer hitter && event.getEntity() != hitter) COMBAT.mark(hitter.getUUID(), now);
    }

    /** Leftover bosses from a run that no longer exists (after a crash or restart) are removed when they load. */
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !event.getLevel().dimension().equals(DUNGEON_DIMENSION)) return;
        Entity e = event.getEntity();
        if (event.loadedFromDisk() && e.getTags().contains(RUN_TAG) && runByToken(e) == null) {
            event.setCanceled(true);
        }
    }

    /**
     * For the CI boot check: build a dungeon's arena (each in its own far-off slot) and spawn its bosses,
     * then report what happened. Every boss must spawn and keep the home point that holds it in the arena.
     */
    public static String selfTest(MinecraftServer server, String dungeonId, int slot) {
        DungeonDefinition def = Definitions.dungeon(dungeonId);
        if (def == null) return "FAIL no dungeon definition '" + dungeonId + "'";
        ServerLevel level = server.getLevel(DUNGEON_DIMENSION);
        if (level == null) return "FAIL dungeon dimension missing";
        BlockPos center = new BlockPos(SLOT_SPACING / 2 + (90 + slot) * SLOT_SPACING, ArenaBuilder.FLOOR_Y, SLOT_SPACING / 2);
        DungeonHalls.clearSlot(level, center);
        ArenaBuilder.build(level, center, def.arenaRadius(), def.theme());
        String token = UUID.randomUUID().toString();
        List<Entity> bosses = spawnBosses(level, def, center, token, 3, 0);
        if (bosses.isEmpty()) return "FAIL boss " + def.boss() + " did not spawn";
        // Party scaling: three players means +120% health on every boss.
        boolean scaled = true;
        for (Entity boss : bosses) {
            if (boss instanceof LivingEntity le) {
                var health = le.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
                scaled &= health != null && health.getModifier(BOSS_HEALTH) != null && Math.abs(le.getHealth() - le.getMaxHealth()) < 0.01f
                        && le.getMaxHealth() > health.getBaseValue() * 2.1
                        // Boss power (at its ready level): built for about BossPower.hits sword hits, and hits harder.
                        && PowerScaling.effectiveHealth(le) >= com.dominiontrademarketing.kingdomcore.rules.BossPower.hits(def.id())
                                * com.dominiontrademarketing.kingdomcore.rules.BossPower.hit(com.dominiontrademarketing.kingdomcore.rules.BossPower.readyLevel(def.tier())) * 2.1
                        && PowerScaling.damageOf(le) > 1;
            }
        }
        boolean allHome = true;
        for (Entity boss : bosses) {
            CompoundTag saved = new CompoundTag();
            boss.saveWithoutId(saved);
            allHome &= saved.contains("HomePos");
        }
        BlockState floor = level.getBlockState(center.below());
        BlockState barrier = level.getBlockState(center.offset(def.arenaRadius() + 3, 2, 0));
        // Every fighter rolls their own loot: two rolls for two players must both give something.
        int[] loot = new int[2];
        if (bosses.get(0) instanceof LivingEntity boss) {
            var fake = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
            for (int i = 0; i < 2; i++) {
                for (ItemStack stack : BossLoot.roll(level, boss, level.damageSources().playerAttack(fake), fake, def.bossCount())) loot[i] += stack.getCount();
            }
        }
        // Dungeon protection mustn't block boss mechanics: knocking projectiles back (the Lich's orbs) and hitting a
        // boss's parts (the Naga's body, the Hydra's heads, the Snow Queen's shields). Ghast traps need their lever.
        List<String> blocked = new ArrayList<>();
        var tester = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        tester.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 2.5);
        Entity orb = EntityType.byString("twilightforest:lich_bolt").orElse(EntityType.SNOWBALL).create(level);
        if (orb != null) {
            orb.moveTo(center.getX() + 0.5, center.getY() + 1, center.getZ() + 1.5);
            var hit = new net.neoforged.neoforge.event.entity.player.AttackEntityEvent(tester, orb);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(hit);
            if (hit.isCanceled()) blocked.add("projectile");
            orb.discard();
        }
        int parts = 0;
        for (Entity boss : bosses) {
            if (!boss.isMultipartEntity() || boss.getParts() == null) continue;
            for (var part : boss.getParts()) {
                parts++;
                var hit = new net.neoforged.neoforge.event.entity.player.AttackEntityEvent(tester, part);
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(hit);
                // The Hydra's own handler takes every swing on its parts and deals the damage itself (BossSoloSelfTest checks it lands).
                if (hit.isCanceled() && !com.dominiontrademarketing.kingdomcore.boss.BossParts.isHydra(boss)) blocked.add("part " + EntityType.getKey(part.getType()));
                break;
            }
        }
        if (ArenaTheme.get(def.theme()).ghastTraps) {
            int levers = 0;
            for (BlockPos p : BlockPos.betweenClosed(center.offset(-def.arenaRadius(), 0, -def.arenaRadius()), center.offset(def.arenaRadius(), 0, def.arenaRadius()))) {
                if (level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.LEVER)) levers++;
            }
            if (levers < 4) blocked.add("only " + levers + " ghast trap levers");
        }
        // Every class can hurt it: sword, arrow, skill or staff bolt (the Hydra's parts, the Lich unshielded, the Alpha
        // Yeti provoked by arrows).
        String solo = com.dominiontrademarketing.kingdomcore.boss.BossSoloSelfTest.run(level, bosses, center);
        if (!solo.startsWith("ok")) blocked.add("class damage " + solo);
        // The Ur-Ghast's own fight: ghastling kills charge a trap, the lever grounds it, grounded hits land harder.
        String fight = "";
        if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob && com.dominiontrademarketing.kingdomcore.boss.UrGhastFight.isUrGhast(mob)) {
            fight = com.dominiontrademarketing.kingdomcore.boss.UrGhastFight.selfTest(level, mob);
            if (!fight.startsWith("ok")) blocked.add("ur-ghast fight " + fight);
            fight = " fight=" + fight;
        } else if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob && com.dominiontrademarketing.kingdomcore.boss.NagaFight.isNaga(mob)) {
            // The Naga's: a charge that misses dazes it, and dazed it takes more.
            fight = com.dominiontrademarketing.kingdomcore.boss.NagaFight.selfTest(level, mob);
            if (!fight.startsWith("ok")) blocked.add("naga fight " + fight);
            fight = " fight=" + fight;
        } else if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob && com.dominiontrademarketing.kingdomcore.boss.LichFight.isLich(mob)) {
            // The Lich's: every class cracks the shield.
            fight = com.dominiontrademarketing.kingdomcore.boss.LichFight.selfTest(level, mob);
            if (!fight.startsWith("ok")) blocked.add("lich fight " + fight);
            fight = " fight=" + fight;
        } else if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob && com.dominiontrademarketing.kingdomcore.boss.MinoshroomFight.isMinoshroom(mob)) {
            // The Minoshroom's: a missed charge leaves it winded.
            fight = com.dominiontrademarketing.kingdomcore.boss.MinoshroomFight.selfTest(level, mob);
            if (!fight.startsWith("ok")) blocked.add("minoshroom fight " + fight);
            fight = " fight=" + fight;
        } else if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob
                && (com.dominiontrademarketing.kingdomcore.boss.FrostFights.isYeti(mob) || com.dominiontrademarketing.kingdomcore.boss.FrostFights.isQueen(mob))) {
            // The snow bosses': tired Yeti takes more, a dodged Snow Queen drop staggers her.
            fight = com.dominiontrademarketing.kingdomcore.boss.FrostFights.selfTest(level, mob);
            if (!fight.startsWith("ok")) blocked.add("frost fight " + fight);
            fight = " fight=" + fight;
        } else if (bosses.get(0) instanceof net.minecraft.world.entity.Mob mob && com.dominiontrademarketing.kingdomcore.boss.KnightPhantomFight.isKnight(mob)) {
            fight = com.dominiontrademarketing.kingdomcore.boss.KnightPhantomFight.selfTest(mob);
            if (!fight.startsWith("ok")) blocked.add("knight fight " + fight);
            fight = " fight=" + fight;
        }
        String result = "boss=" + EntityType.getKey(bosses.get(0).getType()) + " x" + bosses.size() + " homePos=" + allHome + " scaled=" + scaled
                + " mechanics=" + (blocked.isEmpty() ? "ok(parts " + parts + ")" : "blocked" + blocked) + " classes=" + solo + fight
                + " loot=" + loot[0] + "+" + loot[1]
                + " floor=" + floor.getBlock() + " barrier=" + barrier.getBlock();
        bosses.forEach(Entity::discard);
        boolean ok = allHome && scaled && blocked.isEmpty() && loot[0] > 0 && loot[1] > 0 && !floor.isAir() && barrier.is(net.minecraft.world.level.block.Blocks.BARRIER) && bosses.size() == def.bossCount();
        if (def.hasHalls()) {
            String halls = hallsSelfTest(server, level, def, center, token);
            result += " halls=" + halls;
            ok &= halls.startsWith("ok");
        }
        // Every participant gets the clear, even a helper who hasn't beaten the boss before this one.
        UUID helper = UUID.nameUUIDFromBytes(("credit-test-" + dungeonId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        KingdomData.get(server).player(helper).bossClears.clear();
        boolean credited = creditClear(server, def, helper) && !creditClear(server, def, helper)
                && KingdomData.get(server).player(helper).bossClears.contains(def.id());
        result += " credit=" + credited;
        ok &= credited;
        return (ok ? "OK " : "FAIL ") + result;
    }

    /**
     * The raid part of the self test: the rooms build with every exit barred and the arena open to the tunnel; each
     * room wakes with the right number of tagged enemies inside it; ambush rooms shut the way back; every wave comes
     * in turn; killing the last wave opens the gate (and the way back), pays out and moves on; supply rooms leave a
     * chest; waking the boss closes the arena again. Also checks the loot roll gives every fighter their own loot.
     */
    private static String hallsSelfTest(MinecraftServer server, ServerLevel level, DungeonDefinition def, BlockPos center, String token) {
        DungeonHalls halls = new DungeonHalls(def, center, token);
        halls.build(level);
        List<String> bad = new ArrayList<>();
        int rooms = halls.roomCount();
        if (rooms < 1) bad.add("no rooms picked");
        for (int i = 0; i < rooms; i++) if (!halls.sealed(level, i)) bad.add("room " + (i + 1) + " not barred");
        if (!halls.tunnelOpen(level)) bad.add("arena not open to the tunnel");
        List<String> holes = halls.shellHoles(level);
        if (!holes.isEmpty()) bad.add(holes.size() + " holes in walls/roof, e.g. " + String.join(" ", holes.subList(0, Math.min(5, holes.size()))));
        BlockPos start = new BlockPos(center.getX() + halls.layout.startX(), ArenaBuilder.FLOOR_Y, center.getZ() + halls.layout.startZ());
        if (!level.getBlockState(start).isAir() || level.getBlockState(start.below()).isAir()) bad.add("entry room has no floor or is blocked");
        if (level.getBlockState(start.above(halls.layout.entry().height())).isAir()) bad.add("entry room has no roof");
        List<ServerPlayer> none = List.of();
        int waves = 0;
        for (int i = 0; i < rooms; i++) {
            var room = halls.room(i);
            var rect = halls.layout.room(i);
            if (level.getBlockState(new BlockPos(center.getX() + rect.cx(), ArenaBuilder.FLOOR_Y + rect.height(), center.getZ() + rect.cz())).isAir()
                    && level.getBlockState(new BlockPos(center.getX() + rect.cx() + 1, ArenaBuilder.FLOOR_Y + rect.height(), center.getZ() + rect.cz())).isAir()) {
                bad.add(room.name() + " has no roof");
            }
            halls.startRoom(level, none, none);
            int want = room.spawnList(0, 1).size() + room.eliteList(0).size() + (room.hasGuardian() ? 1 : 0);
            int up = halls.enemiesUp(level);
            if (up != want) bad.add(room.name() + " woke " + up + "/" + want);
            boolean ambush = halls.layout.kind(i) == com.dominiontrademarketing.kingdomcore.rules.HallLayout.Kind.AMBUSH;
            if (ambush && !halls.entranceSealed(level, i)) bad.add(room.name() + " ambush didn't shut the way back");
            int seen = 0;
            for (int guard = 0; guard < 8 && halls.current == i; guard++) {
                if (halls.active) seen = Math.max(seen, halls.wave() + 1);
                int outside = 0;
                for (Mob m : halls.mobsUp()) {
                    if (!m.getTags().contains(TOKEN_PREFIX + token)) bad.add(room.name() + ": untagged " + EntityType.getKey(m.getType()));
                    if (halls.layout.hallAt(m.getX() - center.getX() - 0.5, m.getZ() - center.getZ() - 0.5) != i) outside++;
                }
                if (outside > 0) bad.add(room.name() + " wave " + (halls.wave() + 1) + ": " + outside + " enemies outside the room");
                // Down every enemy: the next tick brings the next wave, or counts the room as cleared.
                halls.killRoom();
                halls.tick(level, none, none);
            }
            waves += seen;
            if (seen != room.waveCount()) bad.add(room.name() + " fought " + seen + "/" + room.waveCount() + " waves");
            if (halls.sealed(level, i)) bad.add(room.name() + " gate stayed shut after clearing");
            if (ambush && halls.entranceSealed(level, i)) bad.add(room.name() + " way back stayed shut after clearing");
            if (halls.current != i + 1) bad.add(room.name() + " didn't count as cleared");
            if (room.supplies()) {
                if (!halls.supplied(i)) bad.add(room.name() + " handed out no supplies");
            }
        }
        halls.wake(level);
        if (halls.tunnelOpen(level)) bad.add("arena didn't close when the boss woke");
        halls.end();
        for (Entity e : level.getEntitiesOfClass(Entity.class, DungeonHalls.bounds(center, def.arenaRadius()), e -> !(e instanceof Player))) e.discard();
        return bad.isEmpty() ? "ok(" + rooms + " rooms, " + waves + " waves: " + String.join(" > ", halls.roomNames()) + ")" : "bad" + bad;
    }

    /** Clears all runs, for server stop. Players are returned on their next login. */
    public static void reset() {
        RUNS.clear();
        BossLoot.reset();
        KEPT_ITEMS.clear();
        PROMPTED.clear();
        LAST_GATE_PROMPT.clear();
        nextRunId = 1;
    }
}
