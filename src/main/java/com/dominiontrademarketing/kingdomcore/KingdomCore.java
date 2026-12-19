package com.dominiontrademarketing.kingdomcore;

import org.slf4j.Logger;

import com.dominiontrademarketing.kingdomcore.client.KingdomClient;
import com.dominiontrademarketing.kingdomcore.command.KingdomCommand;
import com.dominiontrademarketing.kingdomcore.command.TownCommands;
import com.dominiontrademarketing.kingdomcore.companion.CompanionManager;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.discord.DiscordBridge;
import com.dominiontrademarketing.kingdomcore.dungeon.DungeonManager;
import com.dominiontrademarketing.kingdomcore.economy.Coins;
import com.dominiontrademarketing.kingdomcore.kingdom.Blueprints;
import com.dominiontrademarketing.kingdomcore.kingdom.KingdomEvents;
import com.dominiontrademarketing.kingdomcore.kingdom.KingdomItems;
import com.dominiontrademarketing.kingdomcore.kingdom.KingdomStations;
import com.dominiontrademarketing.kingdomcore.kingdom.Production;
import com.dominiontrademarketing.kingdomcore.kingdom.ModuleBuilder;
import com.dominiontrademarketing.kingdomcore.land.Clans;
import com.dominiontrademarketing.kingdomcore.land.Land;
import com.dominiontrademarketing.kingdomcore.network.ClientSync;
import com.dominiontrademarketing.kingdomcore.network.KingdomPayloads;
import com.dominiontrademarketing.kingdomcore.npc.NpcManager;
import com.dominiontrademarketing.kingdomcore.npc.Waypoints;
import com.dominiontrademarketing.kingdomcore.party.PartyManager;
import com.dominiontrademarketing.kingdomcore.quest.QuestManager;
import com.dominiontrademarketing.kingdomcore.registry.ModEffects;
import com.dominiontrademarketing.kingdomcore.registry.ModEnemies;
import com.dominiontrademarketing.kingdomcore.registry.ModBosses;
import com.dominiontrademarketing.kingdomcore.boss.RareBossCommands;
import com.dominiontrademarketing.kingdomcore.boss.RareBosses;
import com.dominiontrademarketing.kingdomcore.item.SecretItems;
import com.dominiontrademarketing.kingdomcore.registry.ModEntities;
import com.dominiontrademarketing.kingdomcore.registry.ModItems;
import com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns;
import com.dominiontrademarketing.kingdomcore.enemy.Grove;
import com.dominiontrademarketing.kingdomcore.enemy.TempBlocks;
import com.dominiontrademarketing.kingdomcore.town.TownBuilder;
import com.dominiontrademarketing.kingdomcore.skills.Abilities;
import com.dominiontrademarketing.kingdomcore.skills.Passives;
import com.dominiontrademarketing.kingdomcore.skills.SkillRegistry;
import com.dominiontrademarketing.kingdomcore.skills.Skills;
import com.mojang.logging.LogUtils;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Kingdom Core: the one custom mod for the Kingdom Core server.
 * Classes with skill trees, coins, the Naga dungeon, companions and town NPCs.
 */
@Mod(KingdomCore.MODID)
public class KingdomCore {
    public static final String MODID = "kingdom_core";
    public static final Logger LOGGER = LogUtils.getLogger();

    public KingdomCore(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("Kingdom Core loading");

        ModEntities.register(modEventBus);
        ModEnemies.register(modEventBus);
        ModBosses.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.register(modEventBus);
        ModEffects.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.registry.ModParticles.register(modEventBus);
        ModItems.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.gear.Gear.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.qol.VanillaCuts.registerMod(modEventBus);
        KingdomItems.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.kingdom.HeartPedestal.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.mount.Mounts.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.qol.QolBlocks.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.qol.QolItems.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.mining.MiningContent.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.wild.WildBlocks.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.relic.Relics.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.world.WorldGen.register(modEventBus);
        SkillRegistry.init();
        modEventBus.addListener(KingdomPayloads::register);
        com.dominiontrademarketing.kingdomcore.anim.SkillAnims.register(modEventBus);
        if (FMLEnvironment.dist == Dist.CLIENT) com.dominiontrademarketing.kingdomcore.anim.ArcherFx.configure(modContainer);
        com.dominiontrademarketing.kingdomcore.look.SheathedWeapons.register(modEventBus);
        com.dominiontrademarketing.kingdomcore.look.GearLooks.register(modEventBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.dominiontrademarketing.kingdomcore.anim.MageCastFx.configure(modContainer);
            com.dominiontrademarketing.kingdomcore.anim.WarriorFx.configure(modContainer);
            KingdomClient.init(modEventBus);
        }

        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener(Definitions::onAddReloadListeners);
        bus.addListener(KingdomCommand::register);
        bus.addListener(com.dominiontrademarketing.kingdomcore.travel.Travel::register);
        bus.addListener(TownCommands::register);
        bus.addListener(PartyManager::onIncomingDamage);
        com.dominiontrademarketing.kingdomcore.enemy.SilverBane.register(bus);
        bus.addListener(com.dominiontrademarketing.kingdomcore.companion.CompanionEntity::onIncomingDamage);
        bus.addListener(PartyManager::onLivingDeath);
        bus.addListener(PartyManager::onLogin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.skills.ArcherAmmo::onGetProjectile);
        bus.addListener(NpcManager::onInteract);
        bus.addListener(NpcManager::onLightning);
        bus.addListener(NpcManager::onEntityJoin);
        // (town waypoints are no longer pasted in chat on login: the buildings are on Xaero's maps by name already)
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownLabels::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownAmbience::onEntityJoin);
        bus.addListener(Skills::onLogin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownMobs::onEntityJoin);
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, com.dominiontrademarketing.kingdomcore.town.TrainingDummy::onDamaged);
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownChatter::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownMobs::onLivingDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.town.TownMobs::onFinalizeSpawn);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns::onFinalizeSpawn);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns::onJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.AntiKite::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.ai.EnemyBrain::onJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.ai.EnemyBrain::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.ai.EnemyBrain::onTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns::onServerStarted);
        bus.addListener(com.dominiontrademarketing.kingdomcore.dungeon.BossGates::onServerStarted);
        bus.addListener(com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner::onFinalizeSpawn);
        bus.addListener(QuestManager::onLivingDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.quest.StarterPath::onLivingDeath);
        bus.addListener(QuestManager::onLivingDrops);
        bus.addListener(Coins::onLivingDeath);
        bus.addListener(Passives::onIncomingDamage);
        bus.addListener(Passives::onHeal);
        bus.addListener(Passives::onDeath);
        bus.addListener(Passives::onProjectileImpact);
        bus.addListener(com.dominiontrademarketing.kingdomcore.skills.SpinOffs::onLivingDeath);
        bus.addListener(EventPriority.HIGH, com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills::onPlayerDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills::onKnockBack);
        bus.addListener(com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills::onEntityJoin);
        // Lowest priority so the inventory is only kept if nothing else cancelled the death (like a totem).
        bus.addListener(EventPriority.LOWEST, DungeonManager::onLivingDeath);
        bus.addListener(DungeonManager::onExperienceDrop);
        bus.addListener(com.dominiontrademarketing.kingdomcore.dungeon.BossLoot::onDrops);
        // Dungeon enemy drops go straight into the bag (lowest: after quest items and weapon rolls are added).
        bus.addListener(EventPriority.LOWEST, com.dominiontrademarketing.kingdomcore.dungeon.DungeonFloor::onDrops);
        bus.addListener(com.dominiontrademarketing.kingdomcore.dungeon.DungeonFloor::onProjectileImpact);
        bus.addListener(com.dominiontrademarketing.kingdomcore.qol.SharedLoot::onLivingDeath);
        bus.addListener(DungeonManager::onClone);
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, com.dominiontrademarketing.kingdomcore.rules.KeepGear::onDeath);
        // Death graves: after KeepGear (same priority, registered later), so only what isn't kept goes in the grave.
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, com.dominiontrademarketing.kingdomcore.qol.Graves::onDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.rules.KeepGear::onClone);
        bus.addListener(DungeonManager::onRespawn);
        bus.addListener(com.dominiontrademarketing.kingdomcore.dungeon.PowerScaling::onIncomingDamage);
        bus.addListener(DungeonManager::onLogin);
        bus.addListener(DungeonManager::onIncomingDamage);
        // Gate boss fight rules on top of Twilight Forest: the Hydra moves, telegraphs and opens up; archers can provoke the Alpha Yeti.
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.HydraFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.HydraFight::onAttack);
        bus.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, true, com.dominiontrademarketing.kingdomcore.boss.HydraFight::onAttackSeen);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.HydraFight::onProjectileImpact);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.AlphaYetiRules::onProjectileImpact);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.LichFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.LichFight::onAttack);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.LichFight::onProjectileImpact);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.LichFight::onDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.MinoshroomFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.MinoshroomFight::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.FrostFights::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.FrostFights::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.KnightPhantomFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.NagaFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.NagaFight::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.UrGhastFight::onEntityTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.UrGhastFight::onDeath);
        bus.addListener(com.dominiontrademarketing.kingdomcore.boss.UrGhastFight::onIncomingDamage);
        // Before dungeon protection: the trap lever is the fight's own switch.
        bus.addListener(net.neoforged.bus.api.EventPriority.HIGH, com.dominiontrademarketing.kingdomcore.boss.UrGhastFight::onRightClickBlock);
        bus.addListener(DungeonManager::onEntityJoin);
        // Land protection: town, spawn, boss gates, dungeons and clan kingdoms.
        bus.addListener(Land::onBreak);
        // World enemies: Greenwood elves get angry when you chop their trees.
        bus.addListener(Grove::onBreak);
        bus.addListener(SecretItems::onIncomingDamage);
        bus.addListener(SecretItems::onPlayerTick);
        // Werewolf and vampire curses.
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.Curses::onDamaged);
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.Curses::onDamageDealt);
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.Curses::onIncomingDamage);
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.Curses::onPlayerTick);
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.Curses::onRightClickItem);
        bus.addListener(RareBossCommands::register);
        bus.addListener(com.dominiontrademarketing.kingdomcore.curse.CurseCommands::register);
        bus.addListener(Land::onPlace);
        bus.addListener(Land::onTrample);
        bus.addListener(Land::onRightClickBlock);
        bus.addListener(Land::onRightClickItem);
        bus.addListener(Land::onEntityInteract);
        bus.addListener(Land::onEntityInteractSpecific);
        bus.addListener(Land::onAttack);
        bus.addListener(Land::onIncomingDamage);
        bus.addListener(Land::onExplosion);
        bus.addListener(com.dominiontrademarketing.kingdomcore.land.LandGuards::onPiston);
        bus.addListener(com.dominiontrademarketing.kingdomcore.land.LandGuards::onMobGriefing);
        // Clan kingdoms: blueprints (before land protection so building works), template blocks, watchtowers.
        bus.addListener(EventPriority.HIGH, Blueprints::onRightClickBlock);
        bus.addListener(EventPriority.HIGH, Blueprints::onRightClickItem);
        bus.addListener(EventPriority.LOW, KingdomEvents::onBreak);
        bus.addListener(KingdomEvents::onFinalizeSpawn);
        bus.addListener(KingdomStations::onRightClickBlock);
        bus.addListener(KingdomStations::onEffectApplicable);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.ClanNpcs::onInteract);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.ClanNpcs::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.Raids::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.HeartCrystals::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.KingdomCrests::onEntityJoin);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.WarCamps::onBreak);
        bus.addListener(com.dominiontrademarketing.kingdomcore.kingdom.WarCamps::onExplode);
        bus.addListener(EventPriority.HIGH, com.dominiontrademarketing.kingdomcore.kingdom.WarCamps::onRightClick);
        bus.addListener(KingdomCore::onLogout);
        bus.addListener(KingdomCore::onServerTick);
        bus.addListener(KingdomCore::onServerStopped);
        DiscordBridge.register(bus);
        com.dominiontrademarketing.kingdomcore.discord.PlayerCommandList.register(bus);
        com.dominiontrademarketing.kingdomcore.discord.XelaAsk.register(bus);
        com.dominiontrademarketing.kingdomcore.update.ClientVersion.register(bus);
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.ClientVersionClient.init();
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.TwilightTooltips.init();
        com.dominiontrademarketing.kingdomcore.travel.FastTravel.register(bus);
        com.dominiontrademarketing.kingdomcore.network.StayOpen.register(bus);
        com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.register(bus);
        com.dominiontrademarketing.kingdomcore.qol.Qol.register(bus);
        com.dominiontrademarketing.kingdomcore.qol.PotionStacks.register(modEventBus, bus);
        com.dominiontrademarketing.kingdomcore.qol.VanillaCuts.register(bus);
        com.dominiontrademarketing.kingdomcore.wild.Wild.register(bus);
        com.dominiontrademarketing.kingdomcore.combat.Combat.register(bus);
        com.dominiontrademarketing.kingdomcore.qol.Pets.register(bus);
        com.dominiontrademarketing.kingdomcore.level.Levels.register(bus);
        com.dominiontrademarketing.kingdomcore.skills.ClassStatHooks.register(bus);
        com.dominiontrademarketing.kingdomcore.mining.Mining.register(bus);
        com.dominiontrademarketing.kingdomcore.economy.Bank.register(bus);
        com.dominiontrademarketing.kingdomcore.storage.Storage.register(bus);

        if (SmokeTest.isEnabled()) {
            bus.register(SmokeTest.class);
        }
        PlaytestServer.register(bus);
        com.dominiontrademarketing.kingdomcore.world.BiomeMap.register(bus);
        com.dominiontrademarketing.kingdomcore.world.BiomeRegions.register(bus);
        com.dominiontrademarketing.kingdomcore.world.RavineFill.register(bus);
        com.dominiontrademarketing.kingdomcore.world.OldLandOres.register(bus);
        com.dominiontrademarketing.kingdomcore.world.EntranceRestyle.register(bus);
        com.dominiontrademarketing.kingdomcore.world.CaveLight.register(bus);
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        NpcManager.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.quest.StarterPath.tick(event.getServer());
        Abilities.tick(event.getServer());
        Passives.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.skills.SpinOffs.tick(event.getServer());
        DungeonManager.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.dungeon.DungeonFloor.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.dungeon.BossGates.tick(event.getServer());
        CompanionManager.tick(event.getServer());
        TownBuilder.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.town.TownMobs.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.town.TownAmbience.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.town.TownChatter.tick(event.getServer());
        ModuleBuilder.tick(event.getServer());
        Blueprints.tick(event.getServer());
        KingdomEvents.tick(event.getServer());
        Production.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.ClanNpcs.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.Raids.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.HeartCrystals.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.KingdomCrests.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.KingdomClearing.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.WarCamps.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.kingdom.KingdomGuide.tick(event.getServer());
        Land.tick(event.getServer());
        ClientSync.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.party.MatesSync.tick(event.getServer());
        EnemySpawns.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.world.Depths.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.quest.QuestHunt.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.quest.StoryChains.tick(event.getServer());
        com.dominiontrademarketing.kingdomcore.enemy.CaveSpiders.tick(event.getServer());
        TempBlocks.tick(event.getServer());
        RareBosses.tick(event.getServer());
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        DungeonManager.onLogout(event);
        if (event.getEntity() instanceof ServerPlayer player) {
            CompanionManager.onLogout(player);
            Skills.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.forget(player.getUUID());
            ClientSync.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.party.MatesSync.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.level.Levels.forget(player.getUUID());
            Land.forget(player.getUUID());
            Waypoints.forget(player.getUUID());
            PartyManager.onLogout(player);
            Blueprints.forget(player.getUUID());
            EnemySpawns.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.world.Depths.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.quest.QuestHunt.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.quest.QuestWhere.forget(player.getUUID());
            SecretItems.forget(player.getUUID());
            com.dominiontrademarketing.kingdomcore.curse.Curses.forget(player.getUUID());
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        DungeonManager.reset();
        com.dominiontrademarketing.kingdomcore.travel.FastTravel.reset();
        com.dominiontrademarketing.kingdomcore.boss.HydraFight.reset();
        com.dominiontrademarketing.kingdomcore.boss.AlphaYetiRules.reset();
        com.dominiontrademarketing.kingdomcore.boss.UrGhastFight.reset();
        com.dominiontrademarketing.kingdomcore.boss.NagaFight.reset();
        com.dominiontrademarketing.kingdomcore.boss.KnightPhantomFight.reset();
        com.dominiontrademarketing.kingdomcore.boss.FrostFights.reset();
        com.dominiontrademarketing.kingdomcore.boss.MinoshroomFight.reset();
        com.dominiontrademarketing.kingdomcore.boss.LichFight.reset();
        com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.reset();
        com.dominiontrademarketing.kingdomcore.dungeon.BossGates.reset();
        TownBuilder.reset();
        com.dominiontrademarketing.kingdomcore.town.TownAmbience.reset();
        ModuleBuilder.reset();
        com.dominiontrademarketing.kingdomcore.kingdom.KingdomRoads.reset();
        Land.reset();
        Clans.reset();
        com.dominiontrademarketing.kingdomcore.kingdom.ClanNpcs.reset();
        com.dominiontrademarketing.kingdomcore.kingdom.Raids.reset();
        PartyManager.reset();
        com.dominiontrademarketing.kingdomcore.party.MatesSync.reset();
        Abilities.reset();
        com.dominiontrademarketing.kingdomcore.curse.Curses.reset();
        Abilities.Timers.reset();
        com.dominiontrademarketing.kingdomcore.combat.Combat.reset();
        TempBlocks.reset();
        EnemySpawns.reset();
    }
}
