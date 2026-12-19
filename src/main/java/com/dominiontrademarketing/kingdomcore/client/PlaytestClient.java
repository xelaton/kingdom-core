package com.dominiontrademarketing.kingdomcore.client;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.boss.RareBosses;
import com.dominiontrademarketing.kingdomcore.npc.NpcEntity;
import com.dominiontrademarketing.kingdomcore.npc.NpcManager;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * CI agent play test, client half. A real client (started with -Dkingdom_core.playtestClient=&lt;world file&gt; under a
 * virtual screen) joins the real server, waits for the server half to write where everything is, then plays the beta
 * checklist like a player: talks to every town NPC and opens their shops, opens every key screen, picks each class at
 * the Class Master, learns skills and casts them, enters the Naga gate, summons every enemy and rare boss, founds a
 * clan, plants the Heart, builds the Keep from a blueprint, talks to the Steward and starts a raid. Every live screen
 * gets the same layout check as the boot check's screens, and screenshots go to screenshots/. Writes
 * playtest-report.md and .json, logs KINGDOM_CORE_PLAYTEST: PASS or FAIL, then quits.
 */
public final class PlaytestClient {
    public static final String PREFIX = "KINGDOM_CORE_PLAYTEST: ";
    private static final int MAX_TICKS = 20 * 60 * 30;

    /** One thing the script does. {@code t} counts ticks since the step started; return true when it is done. */
    private interface Step {
        boolean tick(Minecraft mc, int t);
    }

    private static Path worldFile;
    private static JsonObject world;
    private static final List<Step> STEPS = new ArrayList<>();
    private static int index;
    private static int stepTicks;
    private static int totalTicks;
    private static boolean finished;
    private static String section = "start";
    private static final Map<String, List<String>> PROBLEMS = new LinkedHashMap<>();
    private static final Map<String, List<String>> NOTES = new LinkedHashMap<>();
    private static final Map<String, List<String>> CHAT_BY_SECTION = new LinkedHashMap<>();
    private static final List<String> SHOTS = new ArrayList<>();
    private static final List<String> CHAT = new ArrayList<>();
    private static int chatMark;
    private static int shotCount;
    private static long coinsBefore;
    private static int castMark;
    /** Skill animations played before an animated class's casts. */
    private static int animMark;

    /**
     * Section keys for targeted play tests (CI runs only the sections a change touches; see
     * tools/playtest/sections.json). Join, Setup and Finish always run.
     */
    private static final Map<String, String> SECTION_KEYS = new LinkedHashMap<>();
    static {
        SECTION_KEYS.put("Town, HUD and building names", "town");
        SECTION_KEYS.put("Map: landmark names on Xaero's minimap and world map", "map");
        SECTION_KEYS.put("Town NPCs: dialogs, shops, unbreakable rolled weapon", "npcs");
        SECTION_KEYS.put("Mounts: Stablemaster, whistle, ride, Mount Journal", "mounts");
        SECTION_KEYS.put("Key screens (J quest log, N bestiary, K skills, O party, H guide, I kingdom book)", "screens");
        SECTION_KEYS.put("Kingdom menu: one key, a tab for every screen, buttons in the inventory", "menu");
        SECTION_KEYS.put("Classes and skills (Class Master)", "classes");
        SECTION_KEYS.put("Party", "party");
        SECTION_KEYS.put("Loot pouch, item magnet, loot beams, death grave, daily contracts, world events, titles", "qol");
        SECTION_KEYS.put("Held weapons", "weapons");
        SECTION_KEYS.put("Naga gate and arena", "naga");
        SECTION_KEYS.put("Fast travel (Xaero's map button, town and Naga gate)", "travel");
        SECTION_KEYS.put("Party and clan mates: outline, head markers, map faces; enemies on the minimap", "mates");
        SECTION_KEYS.put("World enemies", "enemies");
        SECTION_KEYS.put("Rare bosses", "bosses");
        SECTION_KEYS.put("Clan: Heart, Keep, Steward and raid", "clan");
        SECTION_KEYS.put("Player levels: XP, level up, HUD bar, Level screen", "levels");
        SECTION_KEYS.put("Combat: Better Combat swings, dodge, damage numbers, heavy attack", "combat");
        SECTION_KEYS.put("Wild sites: natural ruins and camps, guards, your own share, the journal", "wild");
        SECTION_KEYS.put("Caves: marked cave entrances you can walk down", "caves");
        SECTION_KEYS.put("World ambience: fireflies, falling leaves, pollen, birds", "ambience");
        SECTION_KEYS.put("Watchtowers: a tower on a hilltop, the view from the top, ringing the bell", "towers");
        SECTION_KEYS.put("Wild roads: the road on from a town road's end", "roads");
        SECTION_KEYS.put("Lighting: how bright the town, the night, the wilds and an unlit cave room look", "lighting");
    }
    /** Sections that need another one first in a targeted run (fast travel needs the Naga gate visited). */
    private static final Map<String, List<String>> SECTION_NEEDS = Map.of("travel", List.of("naga"));
    /** Where each top-level section starts in STEPS while the script is built (name, first step index). */
    private static final List<Map.Entry<String, Integer>> SECTION_STARTS = new ArrayList<>();
    /** Sections left out of a targeted run, for the report. */
    private static final List<String> SKIPPED = new ArrayList<>();

    private PlaytestClient() {}

    public static void register() {
        String file = System.getProperty("kingdom_core.playtestClient");
        if (file == null || file.isBlank()) return;
        worldFile = Path.of(file);
        NeoForge.EVENT_BUS.addListener(PlaytestClient::onTick);
        NeoForge.EVENT_BUS.addListener(PlaytestClient::onChat);
        script();
        keepOnlySelectedSections();
    }

    /**
     * Targeted run: playtest-sections.txt in the game folder lists section keys (comma or newline
     * separated). Sections not listed are taken out before the run starts. No file, or "all": every section.
     */
    private static void keepOnlySelectedSections() {
        java.util.Set<String> want = new java.util.HashSet<>();
        try {
            Path f = Path.of("playtest-sections.txt");
            if (Files.exists(f)) {
                for (String k : Files.readString(f).split("[,\\s]+")) if (!k.isBlank()) want.add(k.trim().toLowerCase(Locale.ROOT));
            }
        } catch (java.io.IOException e) {
            KingdomCore.LOGGER.warn("{}couldn't read playtest-sections.txt, running every section", PREFIX, e);
        }
        if (want.isEmpty() || want.contains("all")) return;
        for (String k : List.copyOf(want)) want.addAll(SECTION_NEEDS.getOrDefault(k, List.of()));
        for (String k : want) {
            if (!SECTION_KEYS.containsValue(k)) KingdomCore.LOGGER.warn("{}unknown play test section key: {}", PREFIX, k);
        }
        // remove from the back so earlier start indexes stay right
        for (int i = SECTION_STARTS.size() - 1; i >= 0; i--) {
            String name = SECTION_STARTS.get(i).getKey();
            String key = SECTION_KEYS.get(name);
            if (key == null || want.contains(key)) continue;
            int from = SECTION_STARTS.get(i).getValue();
            int to = i + 1 < SECTION_STARTS.size() ? SECTION_STARTS.get(i + 1).getValue() : STEPS.size();
            STEPS.subList(from, to).clear();
            SKIPPED.add(0, name);
        }
        KingdomCore.LOGGER.info("{}targeted run: {} of {} sections ({}), skipped: {}", PREFIX,
                SECTION_KEYS.size() - SKIPPED.size(), SECTION_KEYS.size(), String.join(", ", want), SKIPPED);
    }

    // ------------------------------------------------------------ the beta checklist

    private static void script() {
        List<Step> s = STEPS;
        section(s, "Join the server");
        s.add(PlaytestClient::joinTick);
        waitFor(s, "the server to finish the town and boss gates", () -> loadWorld(), 20 * 60 * 12);
        waitTicks(s, 20);
        later(s, PlaytestClient::firstJoin);

        section(s, "Setup (admin commands)");
        for (String c : List.of("gamerule doDaylightCycle false", "time set noon", "gamerule doWeatherCycle false", "weather clear",
                "gamerule doMobSpawning false", "gamemode survival", "effect give @s minecraft:resistance infinite 4 true",
                "effect give @s minecraft:saturation infinite 0 true", "effect give @s minecraft:regeneration infinite 2 true",
                "kingdom admin coins 500000")) {
            cmd(s, c);
        }
        waitFor(s, "coins to reach the client", () -> ClientState.coins() >= 500000, 200);

        section(s, "Town, HUD and building names");
        later(s, x -> {
            int[] sp = pos("spawn");
            int[] c = pos("center");
            tp(x, sp[0] + 0.5, sp[1], sp[2] + 0.5, c[0], c[1] + 4, c[2]);
            shot(x, "town-main-gate");
            cmd(x, "gamemode spectator"); // hang in the air for the overview
            tp(x, c[0] + 0.5, c[1] + 45, c[2] + 70.5, c[0], c[1], c[2]);
            shot(x, "town-from-above");
            cmd(x, "gamemode survival");
            tp(x, c[0] + 0.5, c[1] + 2, c[2] + 0.5, c[0], c[1] + 2, c[2] - 20);
            shot(x, "town-center-hud");
            // quest tracker: quest name, one guidance row (arrow, target, distance and direction), objectives with counts
            cmd(x, "kingdom quest accept spider_nest");
            waitFor(x, "the quest tracker's guidance row", () -> {
                JsonObject q = ClientState.shownQuest();
                return q != null && q.has("step") && q.getAsJsonObject("step").has("target");
            }, 200);
            waitTicks(x, 10);
            shot(x, "hud-quest-tracker");
            check(x, () -> {
                JsonObject step = ClientState.shownQuest() == null ? null : ClientState.shownQuest().getAsJsonObject("step");
                if (step == null) return "no tracked quest step";
                if (!step.has("x") && ClientState.str(step, "where").isEmpty() && ClientState.str(step, "note").isEmpty())
                    return "tracked hunt has no arrow and no Where line: " + step;
                return null;
            });
            cmd(x, "kingdom quest abandon spider_nest");
            // the town's showcase spots, as a player sees them (market, bounty board, castle, throne room...)
            if (world.has("views")) {
                for (Map.Entry<String, com.google.gson.JsonElement> v : world.getAsJsonObject("views").entrySet()) {
                    JsonArray ja = v.getValue().getAsJsonArray();
                    int[] a = new int[6];
                    for (int i = 0; i < 6; i++) a[i] = ja.get(i).getAsInt();
                    tp(x, a[0] + 0.5, a[1], a[2] + 0.5, a[3] + 0.5, a[4], a[5] + 0.5);
                    waitTicks(x, 20);
                    shot(x, "view-" + v.getKey());
                }
            }
            run(x, () -> {
                int labels = 0;
                for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                    if (e instanceof net.minecraft.world.entity.Display.TextDisplay) labels++;
                }
                note("building name labels in view range: " + labels);
            });
        });

        section(s, "Map: landmark names on Xaero's minimap and world map");
        later(s, PlaytestClient::mapNames);

        section(s, "Town NPCs: dialogs, shops, unbreakable rolled weapon");
        later(s, PlaytestClient::townNpcs);

        section(s, "Mounts: Stablemaster, whistle, ride, Mount Journal");
        later(s, PlaytestClient::mounts);

        section(s, "Key screens (J quest log, N bestiary, K skills, O party, H guide, I kingdom book)");
        for (String[] k : new String[][] {{"key.kingdom_core.quests", "QuestLogScreen", "quest-log"},
                {"key.kingdom_core.open_bestiary", "BestiaryScreen", "bestiary"},
                {"key.kingdom_core.skills", "SkillScreen", "skills-no-class"},
                {"key.kingdom_core.party", "", "party"},
                {"key.kingdom_core.guide", "DialogScreen", "guide"}}) {
            keyScreen(s, k[0], k[1], k[2]);
        }
        // the bestiary's other tabs: rare bosses and world enemies
        press(s, "key.kingdom_core.open_bestiary");
        waitFor(s, "the bestiary", () -> screenName().equals("BestiaryScreen"), 60);
        for (String[] t : new String[][] {{"Rare bosses", "bestiary-rare"}, {"Enemies", "bestiary-enemies"}}) {
            click(s, t[0] + " tab", l -> l.equals(t[0]));
            waitTicks(s, 10);
            check(s, () -> Minecraft.getInstance().screen instanceof BestiaryScreen b && b.entryCount() > 0 ? null : "the " + t[0] + " tab is empty");
            layout(s, t[1]);
            shot(s, t[1]);
        }
        close(s);
        run(s, () -> chatMark = CHAT.size());
        press(s, "key.kingdom_core.open_kingdom_book");
        waitTicks(s, 30);
        run(s, () -> note("I without a clan: " + (Minecraft.getInstance().screen == null ? "no screen, chat: " + chatSince() : screenName())));
        shot(s, "kingdom-book-no-clan");
        close(s);

        section(s, "Kingdom menu: one key, a tab for every screen, buttons in the inventory");
        close(s);
        press(s, "key.kingdom_core.menu");
        waitFor(s, "the Kingdom menu from its key", () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) != null, 60);
        layout(s, "menu");
        shot(s, "menu");
        // Six groups on top; a group with several screens shows them on a second row. Every screen is reached by
        // clicking its group, then its tab.
        String[][] menu = {{"Journey", "Bosses"}, {"Journey", "Gear"}, {"Journey", "Level"}, {"Journey", "Guide"},
                {"Quests", "Quests"}, {"Character", "Skills"}, {"Character", "Pouch"}, {"Character", "Vault"}, {"Character", "Mounts"}, {"Character", "Companions"}, {"Character", "Party"},
                {"World", "Town"}, {"World", "Travel"}, {"Journal", "Lore"}, {"Journal", "Bestiary"}, {"Kingdom", "Kingdom"}};
        for (String[] gt : menu) {
            String group = gt[0], tab = gt[1];
            click(s, group + " group", l -> l.equals(group));
            waitFor(s, "the " + group + " group", () -> {
                KingdomMenu.Tab t = KingdomMenu.tabOf(Minecraft.getInstance().screen);
                return t != null && t.group().label.equals(group);
            }, 60);
            if (!tab.equals(group)) {
                click(s, tab + " tab", l -> l.equals(tab));
                waitFor(s, "the " + tab + " tab", () -> {
                    KingdomMenu.Tab t = KingdomMenu.tabOf(Minecraft.getInstance().screen);
                    return t != null && t.label().equals(tab);
                }, 60);
            }
            layout(s, "menu-" + tab.toLowerCase(Locale.ROOT));
            shot(s, "menu-" + tab.toLowerCase(Locale.ROOT));
        }
        close(s);
        // our own bosses have a trophy like the Twilight Forest ones (person: "make it match, i want a trophy here
        // too"): the Bosses path icon is the placeable head, and it stands as a block (picture of one at eye height)
        for (String id : com.dominiontrademarketing.kingdomcore.registry.ModItems.TROPHIES) {
            check(s, () -> ClientState.icon("kingdom_core:" + id).getItem() instanceof net.minecraft.world.item.BlockItem ? null
                    : id + " is not a block you can place");
            cmd(s, "execute at @s run setblock ~ ~1 ~2 kingdom_core:" + id + "[facing=north]");
            run(s, () -> {
                Minecraft.getInstance().player.setYRot(0);
                Minecraft.getInstance().player.setXRot(0);
            });
            waitTicks(s, 10);
            check(s, () -> {
                Minecraft mc = Minecraft.getInstance();
                var at = mc.player.blockPosition().offset(0, 1, 2);
                return mc.level.getBlockState(at).getBlock() instanceof com.dominiontrademarketing.kingdomcore.boss.gate.TrophyBlock ? null
                        : id + " didn't stand as a block at " + at.toShortString() + " (chat: " + chatSince() + ")";
            });
            shot(s, "trophy-" + id.replace('_', '-'));
            cmd(s, "execute at @s run setblock ~ ~1 ~2 minecraft:air");
        }
        run(s, () -> Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(Minecraft.getInstance().player)));
        waitTicks(s, 5);
        check(s, () -> widget(Minecraft.getInstance().screen, l -> l.equals("Quests")) != null ? null
                : "no Kingdom menu buttons beside the inventory (buttons: " + widgetsText(Minecraft.getInstance().screen) + ")");
        shot(s, "inventory-menu-buttons");
        click(s, "inventory Character button", l -> l.equals("Character"));
        waitFor(s, "a Character screen from the inventory button", () -> {
            KingdomMenu.Tab t = KingdomMenu.tabOf(Minecraft.getInstance().screen);
            return t != null && t.group() == KingdomMenu.Group.CHARACTER;
        }, 40);
        close(s);
        // Companions tab: open a companion's page, call it, give it a look and a name; both show on it in the world.
        cmd(s, "kingdom admin companion give wolfhound");
        cmd(s, "kingdom companion");
        waitFor(s, "the Companions tab", () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.COMPANIONS, 60);
        click(s, "the Wolfhound's row", l -> l.startsWith("Wolfhound"));
        waitFor(s, "the Wolfhound's page", () -> widget(Minecraft.getInstance().screen, l -> l.equals("Give a name")) != null, 60);
        check(s, () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.COMPANIONS ? null : "a companion's page lost the menu tabs");
        // (the look rows can be below the fold on a small window, so this looks at every row, shown or not)
        check(s, () -> ("| " + widgetsText(Minecraft.getInstance().screen) + " |").contains("| Snow |") ? null
                : "no Snow look on the Wolfhound's page (buttons: " + widgetsText(Minecraft.getInstance().screen) + ")");
        layout(s, "companion page");
        shot(s, "companion-page");
        // "Give a name" opens the chat with the command typed in, ready for the name
        click(s, "Give a name", l -> l.equals("Give a name"));
        waitFor(s, "the chat ready for a name", () -> Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen, 40);
        close(s);
        cmd(s, "kingdom companion summon wolfhound");
        waitFor(s, "the Wolfhound beside me", () -> myCompanion() != null, 100);
        cmd(s, "kingdom companion look wolfhound snow");
        waitFor(s, "the Snow coat on the Wolfhound", () -> myCompanion() instanceof com.dominiontrademarketing.kingdomcore.companion.AnimalCompanionEntity a
                && a.texture().endsWith("companion_wolfhound_snow.png"), 60);
        cmd(s, "kingdom companion name wolfhound Biscuit");
        waitFor(s, "the name Biscuit on its name tag", () -> myCompanion() != null && myCompanion().getCustomName() != null
                && myCompanion().getCustomName().getString().startsWith("Biscuit"), 60);
        waitFor(s, "the page again, with the name", () -> Minecraft.getInstance().screen instanceof DialogScreen
                && widget(Minecraft.getInstance().screen, l -> l.equals("Change the name")) != null, 60);
        layout(s, "companion page, named");
        shot(s, "companion-page-named");
        close(s);
        run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT));
        waitTicks(s, 20);
        shot(s, "companion-renamed-snow");
        run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
        cmd(s, "kingdom admin companion take wolfhound");
        waitFor(s, "the Wolfhound to go home", () -> myCompanion() == null, 60);

        section(s, "Player levels: XP, level up, HUD bar, Level screen");
        cmd(s, "kingdom admin level 1");
        waitTicks(s, 10);
        cmd(s, "kingdom admin xp 900");
        waitFor(s, "the level to reach the HUD", () -> ClientState.level() >= 4, 60);
        // one small banner at the top, not a screen-filling title (play test 2026-12-18)
        check(s, () -> RewardToasts.seen("Level up: Level") ? null : "no level up banner at the top");
        waitTicks(s, 5);
        shot(s, "level-up");
        cmd(s, "kingdom level");
        waitFor(s, "the Level screen", () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.LEVEL, 60);
        layout(s, "level");
        shot(s, "level-screen");
        close(s);
        cmd(s, "kingdom admin level 1");
        waitTicks(s, 5);

        section(s, "Classes and skills (Class Master)");
        later(s, PlaytestClient::classes);

        section(s, "Party");
        cmd(s, "kingdom party");
        waitTicks(s, 20);
        run(s, () -> note("Party with one real player only: inviting needs a second client. The boot check covers parties with two fake players. Chat: " + chatSince()));
        shot(s, "party-chat");
        close(s);

        section(s, "Loot pouch, item magnet, loot beams, death grave, daily contracts, world events, titles");
        later(s, PlaytestClient::qualityOfLife);

        section(s, "Held weapons");
        heldWeapons(s);
        gearTooltips(s);
        gearLookbook(s);

        section(s, "Combat: Better Combat swings, dodge, damage numbers, heavy attack");
        combat(s);

        section(s, "Naga gate and arena");
        later(s, PlaytestClient::nagaGate);

        section(s, "Fast travel (Xaero's map button, town and Naga gate)");
        later(s, PlaytestClient::fastTravel);

        section(s, "Party and clan mates: outline, head markers, map faces; enemies on the minimap");
        later(s, PlaytestClient::mates);

        section(s, "World enemies");
        later(s, PlaytestClient::enemies);

        section(s, "Rare bosses");
        later(s, PlaytestClient::rareBosses);

        section(s, "Clan: Heart, Keep, Steward and raid");
        later(s, PlaytestClient::clan);

        section(s, "Caves: marked cave entrances you can walk down");
        later(s, PlaytestClient::caves);

        section(s, "Wild sites: natural ruins and camps, guards, your own share, the journal");
        later(s, PlaytestClient::wildSites);

        section(s, "World ambience: fireflies, falling leaves, pollen, birds");
        later(s, PlaytestClient::ambience);

        section(s, "Watchtowers: a tower on a hilltop, the view from the top, ringing the bell");
        later(s, PlaytestClient::towers);

        section(s, "Wild roads: the road on from a town road's end");
        later(s, PlaytestClient::roads);

        section(s, "Lighting: how bright the town, the night, the wilds and an unlit cave room look");
        later(s, PlaytestClient::lighting);

        section(s, "Finish");
        waitTicks(s, 60);
        s.add((mc, t) -> {
            finish(mc);
            return true;
        });
    }

    private static boolean joinTick(Minecraft mc, int t) {
        if (mc.screen instanceof DisconnectedScreen) {
            problem("disconnected: " + mc.screen.getTitle().getString() + " " + widgetsText(mc.screen));
            finish(mc);
            return true;
        }
        if (mc.player != null && mc.level != null && mc.getOverlay() == null && t > 40) return true;
        if (t > 20 * 60 * 6) {
            problem("never got into the world (screen " + screenName() + ")");
            return true;
        }
        return false;
    }

    private static void firstJoin(List<Step> s) {
        waitFor(s, "the first-join guide", () -> Minecraft.getInstance().screen instanceof DialogScreen, 200);
        layout(s, "first-join guide");
        shot(s, "first-join-guide");
        close(s);
        waitTicks(s, 20);
        // the HUD stays small (2 screen px per font px at 1080p) even on GUI scale Auto, like other RPGs' HUDs
        check(s, () -> {
            double gs = Minecraft.getInstance().getWindow().getGuiScale();
            return gs <= Nav.hudScale() ? null : "the HUD is drawn at GUI scale " + gs + " (should be at most " + Nav.hudScale() + ")";
        });
        // the bottom cluster (hotbar, health, level, coins, skills) and the Tab list are one step bigger than the rest
        check(s, () -> {
            double px = Nav.bottomScale() * Minecraft.getInstance().getWindow().getGuiScale();
            if (Math.abs(px - Math.round(px)) > 0.001) return "the hotbar and bars are drawn at " + px + " screen px per font px (would smear)";
            return px >= Nav.hudScale() ? null : "the hotbar and bars are drawn smaller (" + px + ") than the rest of the HUD";
        });
        shot(s, "hud-after-join");
        // the health bar itself is on screen, not only its "20 / 20" (person, 2026-12-19: "Healthbar glitched": the
        // scaled bottom HUD clipped the bar away). Counts red bar pixels in the strip left of the numbers.
        check(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            double k = mc.getWindow().getGuiScale();
            float bs = Nav.bottomScale();
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            // the bar's GUI box (VitalsHud: left = w/2-91, 10 px above the XP bar), then scaled about the bottom middle
            // (inside of the red fill only: the bar is BAR_H 17 tall, 18 px above the XP bar's top at h - 31)
            double bx0 = w / 2.0 - 70, bx1 = w / 2.0 + 20, by0 = h - 31 - 18 + 6, by1 = h - 31 - 18 + 12;
            int x0 = (int) ((w / 2.0 + (bx0 - w / 2.0) * bs) * k), x1 = (int) ((w / 2.0 + (bx1 - w / 2.0) * bs) * k);
            int y0 = (int) ((h - (h - by0) * bs) * k), y1 = (int) ((h - (h - by1) * bs) * k);
            int red = 0, n = 0;
            try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                for (int y = Math.max(0, y0); y < Math.min(img.getHeight(), y1); y += 2) {
                    for (int x = Math.max(0, x0); x < Math.min(img.getWidth(), x1); x += 2) {
                        int p = img.getPixelRGBA(x, y);
                        int r = p & 0xFF, gr = p >> 8 & 0xFF, b = p >> 16 & 0xFF;
                        n++;
                        if (r > 120 && r > gr * 2 && r > b * 2) red++;
                    }
                }
            }
            note("health bar: " + red + " red of " + n + " pixels (bottom scale " + bs + ")");
            return n > 0 && red * 3 >= n ? null : "the health bar isn't drawn (only " + red + " red of " + n + " pixels where it should be)";
        });
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            if (!ClientState.hasData()) problem("no Kingdom Core data reached the client");
            note("joined as " + mc.player.getGameProfile().getName() + " at " + mc.player.blockPosition().toShortString()
                    + ", " + modsLoaded());
        });
    }

    private static void townNpcs(List<Step> s) {
        JsonObject npcs = world.getAsJsonObject("npcs");
        if (npcs.size() == 0) problem("the server saved no town NPCs");
        for (NpcManager.Role role : NpcManager.Role.values()) {
            if (!npcs.has(role.id())) {
                problem("no " + role.title() + " in town");
                continue;
            }
            int[] p = arr(npcs.getAsJsonArray(role.id()));
            if (role == NpcManager.Role.BLACKSMITH) {
                cmd(s, "item replace entity @s weapon.mainhand with minecraft:iron_sword 1");
            }
            talkTo(s, role.title(), p);
            layout(s, role.title() + " dialog");
            shot(s, "npc-" + role.id());
            if (role == NpcManager.Role.BLACKSMITH) {
                // gear never wears out, so there is no repair button; the sword has rolled its stats by now
                check(s, () -> widget(Minecraft.getInstance().screen, l -> l.startsWith("Repair")) != null ? "Blacksmith still offers repairs" : null);
                check(s, () -> {
                    ItemStack held = Minecraft.getInstance().player.getMainHandItem();
                    if (held.isDamageableItem()) return "the sword can still wear out";
                    if (!com.dominiontrademarketing.kingdomcore.gear.WeaponRolls.isRolled(held)) return "the sword never rolled its stats";
                    note("rolled sword: " + held.getHoverName().getString());
                    return null;
                });
                close(s);
                blacksmithMenu(s, p);
                talkTo(s, role.title(), p);
            }
            if (role == NpcManager.Role.BANKER) {
                // menus stay open after an action and show the new state (person, 2026-12-19: "I hate how a menu
                // closes everytime you do an action"): deposit a little, then take it all back, without leaving
                for (String[] step : new String[][] {{"Deposit ", "Withdraw"}, {"Withdraw everything", "Deposit"}}) {
                    s.add((mc, t) -> {
                        Predicate<String> want = l -> l.startsWith(step[0]) && !l.contains("everything") || l.equals(step[0]) || l.startsWith(step[0] + " (");
                        AbstractWidget b = widgetAny(mc.screen, want);
                        if (b == null && t < 40) return false;
                        if (b == null) {
                            problem("Banker: no '" + step[0] + "' button (buttons: " + widgetsText(mc.screen) + ")");
                            return true;
                        }
                        // a long list scrolls: scroll down to the button the way a player does, then press it
                        if (!b.visible && t < 60) {
                            mc.screen.mouseScrolled(mc.screen.width / 2.0, mc.screen.height / 2.0, 0, -1);
                            return false;
                        }
                        if (!b.visible) problem("Banker: '" + step[0] + "' stays scrolled out of view");
                        else clickWidget(b);
                        return true;
                    });
                    waitTicks(s, 30);
                    check(s, () -> {
                        Screen sc = Minecraft.getInstance().screen;
                        if (!(sc instanceof DialogScreen) || !sc.getTitle().getString().equals(role.title())) {
                            return "Banker: the menu closed after '" + step[0] + "' (screen " + screenName() + ")";
                        }
                        return widgetAny(sc, l -> l.startsWith(step[1])) != null ? null
                                : "Banker: after '" + step[0] + "' the menu didn't show the new state (no '" + step[1] + "' button)";
                    });
                }
                shot(s, "npc-banker-after-actions");
            }
            // shops: the button that opens one, or the NPC opens it straight away
            s.add((mc, t) -> {
                if (mc.screen instanceof ShopScreen) return true;
                AbstractWidget b = widget(mc.screen, l -> l.matches("(?i)^(buy |browse|shop|trade|see (the )?wares).*"));
                if (b != null) {
                    note(role.title() + ": opening the shop with '" + b.getMessage().getString() + "'");
                    clickWidget(b);
                }
                return true;
            });
            waitTicks(s, 25);
            s.add((mc, t) -> {
                if (mc.screen instanceof ShopScreen) {
                    List<Step> more = new ArrayList<>();
                    layout(more, role.title() + " shop");
                    shot(more, "shop-" + role.id());
                    run(more, () -> {
                        coinsBefore = ClientState.coins();
                        chatMark = CHAT.size();
                        // buy the first thing on the shelf the way a player does: pick its row, then press Buy
                        ShopScreen sc = (ShopScreen) Minecraft.getInstance().screen;
                        double[] at = sc.firstItemCenter();
                        sc.mouseClicked(at[0], at[1], 0);
                        double[] buy = sc.buyButtonCenter();
                        sc.mouseClicked(buy[0], buy[1], 0);
                    });
                    waitTicks(more, 30);
                    check(more, () -> ClientState.coins() < coinsBefore ? null
                            : role.title() + " shop: clicking the first item didn't buy it (chat: " + chatSince() + ")");
                    basicsTab(more, role);
                    sellTabs(more, role);
                    insert(more);
                }
                return true;
            });
            close(s);
        }
    }

    /**
     * With a class the Blacksmith is the tabbed workbench (person 2026-12-18: upgrades "all at the bottom", More rows
     * "hidden", "remake the blacksmith menu"): Upgrade is the first tab and already open, every other job is one
     * labelled tab away, and each tab passes the layout and readability checks. The class is cleared again after.
     */
    private static void blacksmithMenu(List<Step> s, int[] p) {
        final String[] classBefore = new String[1];
        run(s, () -> classBefore[0] = ClientState.classId());
        cmd(s, "kingdom admin class warrior");
        waitFor(s, "class warrior to be chosen", () -> "warrior".equals(ClientState.classId()), 100);
        talkTo(s, NpcManager.Role.BLACKSMITH.title(), p);
        waitFor(s, "the Blacksmith's workbench", () -> Minecraft.getInstance().screen instanceof WorkbenchScreen, 100);
        check(s, () -> {
            if (!(Minecraft.getInstance().screen instanceof WorkbenchScreen w)) return "the Blacksmith didn't open the tabbed workbench for a Warrior";
            List<String> tabs = w.tabNames();
            note("Blacksmith tabs: " + tabs + ", rows on the first: " + w.rowCount());
            if (tabs.isEmpty() || !tabs.get(0).equals("Upgrade")) return "the Blacksmith's first tab isn't Upgrade: " + tabs;
            for (String need : List.of("Alloys", "Extras", "Salvage", "Shop")) {
                if (!tabs.contains(need)) return "the Blacksmith has no " + need + " tab: " + tabs;
            }
            return w.rowCount() == 0 ? "the Upgrade tab lists no gear pieces" : null;
        });
        layout(s, "Blacksmith workbench");
        shot(s, "npc-blacksmith-workbench");
        for (String tab : List.of("Alloys", "Extras")) {
            run(s, () -> {
                if (Minecraft.getInstance().screen instanceof WorkbenchScreen w) w.openTab(tab);
            });
            waitTicks(s, 5);
            check(s, () -> Minecraft.getInstance().screen instanceof WorkbenchScreen w && w.rowCount() > 0 ? null
                    : "the Blacksmith's " + tab + " tab is empty");
            layout(s, "Blacksmith workbench " + tab);
            shot(s, "npc-blacksmith-workbench-" + tab.toLowerCase(Locale.ROOT));
        }
        close(s);
        later(s, x -> {
            String back = classBefore[0] == null || classBefore[0].isEmpty() ? "none" : classBefore[0];
            cmd(x, "kingdom admin class " + back);
            waitFor(x, "the class to be put back", () -> ClientState.classId().equals("none".equals(back) ? "" : back), 100);
        });
    }

    /**
     * Shops that buy things back (Market Trader): open the Sell tab, sell a stack of cobblestone like a player
     * (pick its row, press Sell all), then undo it from the Buyback tab. Screenshots of both tabs.
     */
    /**
     * Shops with a Wood tab (the Market Trader sells basics: wood, stone, food, farming, crafting): open the tab, pick
     * the first log like a player and buy it; the logs must land in the bag and the coins go down.
     */
    private static void basicsTab(List<Step> s, NpcManager.Role role) {
        s.add((mc, t) -> {
            if (!(mc.screen instanceof ShopScreen sc) || sc.categoryTabCenter("Wood") == null) return true;
            List<Step> more = new ArrayList<>();
            run(more, () -> {
                ShopScreen sh = (ShopScreen) Minecraft.getInstance().screen;
                double[] tab = sh.categoryTabCenter("Wood");
                sh.mouseClicked(tab[0], tab[1], 0);
            });
            waitTicks(more, 5);
            layout(more, role.title() + " wood tab");
            shot(more, "shop-" + role.id() + "-wood");
            run(more, () -> {
                coinsBefore = ClientState.coins();
                chatMark = CHAT.size();
                ShopScreen sh = (ShopScreen) Minecraft.getInstance().screen;
                double[] at = sh.firstItemCenter();
                sh.mouseClicked(at[0], at[1], 0);
                basicsBefore = Minecraft.getInstance().player.getInventory().countItem(sh.selectedStack().getItem());
                basicsItem = sh.selectedStack().getItem();
                double[] buy = sh.buyButtonCenter();
                sh.mouseClicked(buy[0], buy[1], 0);
            });
            waitTicks(more, 30);
            check(more, () -> {
                var p = Minecraft.getInstance().player;
                if (basicsItem == null || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(basicsItem).getPath().endsWith("_log"))
                    return role.title() + ": the Wood tab's first row isn't a log (" + basicsItem + ")";
                int got = p.getInventory().countItem(basicsItem) - basicsBefore;
                if (got <= 0 || ClientState.coins() >= coinsBefore) return role.title() + ": buying logs gave " + got + " (chat: " + chatSince() + ")";
                note(role.title() + ": bought " + got + " logs for " + (coinsBefore - ClientState.coins()) + " coins");
                return null;
            });
            // Food tab: every row says how much it heals
            run(more, () -> {
                ShopScreen sh = (ShopScreen) Minecraft.getInstance().screen;
                double[] tab = sh.categoryTabCenter("Food");
                if (tab != null) sh.mouseClicked(tab[0], tab[1], 0);
            });
            waitTicks(more, 5);
            shot(more, "shop-" + role.id() + "-food");
            insert(more);
            return true;
        });
    }

    private static int basicsBefore;
    private static net.minecraft.world.item.Item basicsItem;

    private static void sellTabs(List<Step> s, NpcManager.Role role) {
        s.add((mc, t) -> {
            if (!(mc.screen instanceof ShopScreen sc) || sc.modeTabCenter("sell") == null) return true;
            List<Step> more = new ArrayList<>();
            String shopId = sc.shopId();
            cmd(more, "give @s minecraft:cobblestone 64");
            cmd(more, "give @s minecraft:rotten_flesh 40");
            waitTicks(more, 10);
            // reopen so the Sell tab lists what was just given, straight on the Sell tab
            cmd(more, "kingdom shop open " + shopId + " sell");
            waitTicks(more, 20);
            check(more, () -> Minecraft.getInstance().screen instanceof ShopScreen sh && sh.mode().equals("sell") ? null
                    : role.title() + ": the Sell tab didn't open");
            layout(more, role.title() + " sell tab");
            shot(more, "shop-" + role.id() + "-sell");
            run(more, () -> {
                coinsBefore = ClientState.coins();
                chatMark = CHAT.size();
                ShopScreen sh = (ShopScreen) Minecraft.getInstance().screen;
                double[] row = sh.sellRowCenter("minecraft:cobblestone");
                if (row == null) return;
                sh.mouseClicked(row[0], row[1], 0);
                double[] all = sh.sellAllButtonCenter();
                if (all != null) sh.mouseClicked(all[0], all[1], 0);
            });
            waitTicks(more, 30);
            check(more, () -> chatSince().contains("Sold") ? null
                    : role.title() + ": Sell all on the cobblestone didn't sell it (chat: " + chatSince() + ")");
            check(more, () -> ClientState.coins() > coinsBefore ? null
                    : role.title() + ": a stack of cobblestone paid no coin");
            run(more, () -> {
                if (!(Minecraft.getInstance().screen instanceof ShopScreen sh)) return;
                double[] tab = sh.modeTabCenter("buyback");
                if (tab != null) sh.mouseClicked(tab[0], tab[1], 0);
            });
            waitTicks(more, 5);
            layout(more, role.title() + " buyback tab");
            shot(more, "shop-" + role.id() + "-buyback");
            run(more, () -> {
                chatMark = CHAT.size();
                if (!(Minecraft.getInstance().screen instanceof ShopScreen sh)) return;
                double[] b = sh.buyBackButtonCenter();
                if (b != null) sh.mouseClicked(b[0], b[1], 0);
            });
            waitTicks(more, 30);
            check(more, () -> chatSince().contains("Bought back") ? null
                    : role.title() + ": Buy back didn't return the cobblestone (chat: " + chatSince() + ")");
            insert(more);
            return true;
        });
    }

    private static void classes(List<Step> s) {
        JsonObject npcs = world.getAsJsonObject("npcs");
        int[] p = npcs.has("class_master") ? arr(npcs.getAsJsonArray("class_master")) : pos("center");
        talkTo(s, NpcManager.Role.CLASS_MASTER.title(), p);
        shot(s, "class-master");
        close(s);
        later(s, x -> {
            JsonArray classes = ClientState.classes();
            if (classes.isEmpty()) problem("no classes reached the client");
            for (JsonElement e : classes) {
                String id = ClientState.str(e.getAsJsonObject(), "id");
                // skills like Shadow Step move you, so walk back to the Class Master first
                talkTo(x, NpcManager.Role.CLASS_MASTER.title(), p);
                close(x);
                // spin-off classes are earned in play (the boot check tests that); here they only have to work
                if (!ClientState.str(e.getAsJsonObject(), "parent").isEmpty()) cmd(x, "kingdom admin class unlock " + id);
                cmd(x, "kingdom class choose " + id);
                waitFor(x, "class " + id + " to be chosen", () -> id.equals(ClientState.classId()), 100);
                later(x, y -> learnAndCast(y, id));
            }
        });
    }

    private static void learnAndCast(List<Step> s, String classId) {
        JsonObject cls = ClientState.classDef(classId);
        if (cls == null) {
            problem("class " + classId + " missing on the client");
            return;
        }
        List<JsonObject> skills = new ArrayList<>();
        for (JsonElement e : cls.getAsJsonArray("skills")) skills.add(e.getAsJsonObject());
        skills.sort(Comparator.comparingInt(o -> ClientState.integer(o, "tier")));
        // skill tiers open with player level (economy.json skill_tier_levels): high enough for every tier, then back
        cmd(s, "kingdom admin level 30");
        waitTicks(s, 5);
        for (JsonObject k : skills) {
            if (!ClientState.bool(k, "owned")) cmd(s, "kingdom skills buy " + ClientState.str(k, "id"));
        }
        waitTicks(s, 20);
        cmd(s, "kingdom admin level 1");
        List<String> actives = new ArrayList<>();
        for (JsonObject k : skills) if (ClientState.bool(k, "active")) actives.add(ClientState.str(k, "id"));
        for (int i = 0; i < Math.min(4, actives.size()); i++) cmd(s, "kingdom skills equip " + actives.get(i) + " " + (i + 1));
        waitTicks(s, 20);
        check(s, () -> {
            JsonObject now = ClientState.classDef(classId);
            long owned = 0;
            for (JsonElement e : now.getAsJsonArray("skills")) if (ClientState.bool(e.getAsJsonObject(), "owned")) owned++;
            note(classId + ": learned " + owned + "/" + now.getAsJsonArray("skills").size() + " skills");
            return owned == now.getAsJsonArray("skills").size() ? null : classId + ": only " + owned + " skills learned (chat: " + chatSince() + ")";
        });
        keyScreen(s, "key.kingdom_core.skills", "SkillScreen", "skills-" + classId);
        // a practice dummy in front, then every skill key
        cmd(s, "summon minecraft:husk ^ ^ ^3 {NoAI:1b,PersistenceRequired:1b,Tags:[\"pt_dummy\"],Health:1000f,attributes:[{id:\"minecraft:generic.max_health\",base:1000}]}");
        waitTicks(s, 20);
        run(s, () -> castMark = CHAT.size());
        // classes with skill animations cast facing the camera, with a screenshot a few ticks into each animation
        boolean animated = com.dominiontrademarketing.kingdomcore.anim.SkillAnims.ANIMATED_CLASSES.contains(classId);
        if (animated) run(s, () -> {
            animMark = com.dominiontrademarketing.kingdomcore.anim.SkillAnimClient.played();
            Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
        });
        for (int i = 1; i <= 4; i++) {
            press(s, "key.kingdom_core.ability_" + i);
            waitTicks(s, i == 2 || animated ? 4 : 25);
            if (i == 2) shot(s, "cast-" + classId);
            else if (animated) {
                shot(s, "skill-anim-" + classId + "-" + i);
                waitTicks(s, 21);
            }
        }
        if (animated) {
            run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
            check(s, () -> {
                // every skill that went on cooldown was cast, and each cast should have played its animation here
                int cast = 0;
                for (JsonElement sl : ClientState.classDef(classId).getAsJsonArray("slots")) {
                    if (!sl.getAsString().isEmpty() && ClientState.cooldown(sl.getAsString()) != null) cast++;
                }
                int played = com.dominiontrademarketing.kingdomcore.anim.SkillAnimClient.played() - animMark;
                note(classId + ": skill animations played " + played + " for " + cast + " casts");
                return cast > 0 && played >= cast ? null
                        : classId + ": skill animations played " + played + " times for " + cast + " casts (see the log for \"Skill animation\")";
            });
        }
        check(s, () -> {
            // a key worked if its skill went on cooldown or announced itself ("Fireball!"); "No target" style
            // answers are fine too (Blink can move you away from the dummy), as long as most keys fired
            List<String> fired = new ArrayList<>();
            List<String> quiet = new ArrayList<>();
            JsonObject now = ClientState.classDef(classId);
            String chat = String.join("\n", CHAT.subList(Math.min(castMark, CHAT.size()), CHAT.size()));
            for (JsonElement sl : now.getAsJsonArray("slots")) {
                String id = sl.getAsString();
                if (id.isEmpty()) continue;
                JsonObject sk = ClientState.skill(now, id);
                String name = sk == null ? id : ClientState.str(sk, "name");
                if (ClientState.cooldown(id) != null || chat.contains(name + "!")) fired.add(name);
                else quiet.add(name);
            }
            note(classId + ": skill keys that fired: " + fired + (quiet.isEmpty() ? "" : ", didn't: " + quiet));
            return fired.size() * 2 < fired.size() + quiet.size()
                    ? classId + ": most skill keys did nothing (fired " + fired + ", chat: " + chatSince() + ")" : null;
        });
        shot(s, "hud-cooldowns-" + classId);
        cmd(s, "kill @e[tag=pt_dummy]");
    }

    private static void nagaGate(List<Step> s) {
        JsonObject gates = world.getAsJsonObject("gates");
        if (!gates.has("naga")) {
            problem("the Naga gate wasn't built");
            return;
        }
        int[] g = arr(gates.getAsJsonArray("naga"));
        // A section that fought just before (classes in a split run) leaves the player in combat, and
        // dungeons can't be joined in combat: wait the combat timer out first.
        waitTicks(s, (int) com.dominiontrademarketing.kingdomcore.rules.CombatTimer.COMBAT_TICKS + 30);
        // Stand 3 blocks from the gate stone: inside the enter range (6), clear of the shrine's posts, stumps and frame.
        tp(s, g[0] + 0.5, g[1], g[2] + 3.5, g[0], g[1] + 2, g[2]);
        shot(s, "naga-gate");
        // The story lock: with the Naga story not done, the gate refuses and says which story part is next.
        run(s, () -> chatMark = CHAT.size());
        cmd(s, "kingdom dungeon enter naga private");
        waitTicks(s, 40);
        check(s, () -> {
            boolean inside = Minecraft.getInstance().level.dimension().location().toString().equals("kingdom_core:dungeons");
            boolean told = CHAT.subList(Math.min(chatMark, CHAT.size()), CHAT.size()).stream()
                    .anyMatch(l -> l.contains("sealed until you finish its story") && l.contains("Venom Tracks"));
            if (inside) return "the Naga gate let a player in who hasn't done the Naga story";
            return told ? null : "the sealed Naga gate didn't say which story part is next (chat: " + chatSince() + ")";
        });
        shot(s, "naga-gate-sealed");
        // every boss, not just the Naga: later steps and sections enter other bosses' gates too (the Hydra raid win)
        cmd(s, "kingdom admin story unlock @s all");
        waitTicks(s, 10);
        cmd(s, "kingdom dungeon enter naga private");
        waitFor(s, "the Naga arena", () -> Minecraft.getInstance().level.dimension().location().toString().equals("kingdom_core:dungeons"), 400);
        waitTicks(s, 60);
        // The Naga is a dungeon raid: the party starts in the entry room with the halls ahead and the boss asleep.
        shot(s, "naga-halls-entry");
        check(s, () -> nagas() == 0 ? null : "the Naga is awake before the halls are cleared");
        cmd(s, "effect give @s minecraft:resistance infinite 4 true");
        cleanFloor(s);
        cmd(s, "kingdom admin dungeon skip"); // wakes room 1 and puts us at its entrance
        waitTicks(s, 60);
        check(s, () -> {
            int enemies = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.monster.Enemy && BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getNamespace().equals("kingdom_core")) enemies++;
            }
            note("hall 1 enemies in view: " + enemies);
            return enemies < 3 ? "hall 1 woke with only " + enemies + " enemies in view (chat: " + chatSince() + ")" : null;
        });
        shot(s, "naga-halls-hall1");
        cmd(s, "kingdom admin dungeon skip"); // downs wave 1: wave 2 comes in from another side
        waitTicks(s, 40);
        check(s, () -> chatSince().contains("Downed wave 1") ? null : "skip didn't down wave 1 (chat: " + chatSince() + ")");
        shot(s, "naga-halls-wave2");
        cmd(s, "kingdom admin dungeon skip all"); // clears the halls and steps into the arena, which wakes the Naga
        waitFor(s, "the Naga waking", () -> nagas() > 0, 200);
        shot(s, "naga-arena-lobby");
        waitTicks(s, 160);
        check(s, () -> {
            int bosses = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("twilightforest:naga")) bosses++;
            }
            note("Naga in view: " + bosses);
            return bosses == 0 ? "no Naga in the arena (chat: " + chatSince() + ")" : null;
        });
        shot(s, "naga-arena-fight");
        nagaKite(s);
        fallEndsSoloRun(s);
        waitTicks(s, 40);
        raidWin(s, gates, g);
        waitTicks(s, 40);
    }

    /**
     * The person's bow fight (2026-12-19): staying far away and shooting kept the Naga "staggered 24/7", because every
     * charge that hit nobody counted as dodged. Here we keep away from it for 20 seconds (jumping between two spots
     * 28 blocks apart whenever it gets within 10) and check it is almost never dazed, and that it spits at us.
     */
    private static void nagaKite(List<Step> s) {
        double[] home = new double[3];
        int[] dazedTicks = {0};
        int[] seen = {0};
        int[] hops = {0};
        run(s, () -> {
            var p = Minecraft.getInstance().player;
            home[0] = p.getX();
            home[1] = p.getY();
            home[2] = p.getZ();
            chatMark = CHAT.size();
        });
        s.add((mc, t) -> {
            Entity naga = null;
            for (Entity e : mc.level.entitiesForRendering()) {
                if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("twilightforest:naga")) naga = e;
            }
            if (naga != null) {
                seen[0]++;
                try {
                    if (Boolean.TRUE.equals(naga.getClass().getMethod("isDazed").invoke(naga))) dazedTicks[0]++;
                } catch (ReflectiveOperationException ignored) {
                    // no handle: counted as not dazed, and the boot check's fight=FAIL names it
                }
                if (t % 4 == 0 && naga.distanceTo(mc.player) < 10) {
                    double ax = home[0] + 14, bx = home[0] - 14;
                    double x = Math.abs(naga.getX() - ax) > Math.abs(naga.getX() - bx) ? ax : bx;
                    hops[0]++;
                    mc.player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f", x, home[1], home[2]));
                }
            }
            return t >= 400;
        });
        check(s, () -> {
            boolean spat = CHAT.stream().anyMatch(l -> l.contains("spits at anyone who keeps away")); // told once per fight, maybe before this step
            note("Naga kite test: dazed " + dazedTicks[0] + " of " + seen[0] + " ticks seen, " + hops[0] + " hops away, spat at: " + spat);
            if (seen[0] < 100) return null; // it wasn't in view long enough to tell
            if (dazedTicks[0] * 4 > seen[0]) return "kiting from range kept the Naga dazed " + dazedTicks[0] + " of " + seen[0] + " ticks (stun lock)";
            return spat ? null : "the Naga never spat at a player keeping 10+ blocks away (chat: " + chatSince() + ")";
        });
        cmd(s, "effect give @s minecraft:instant_health 1 5 true");
        run(s, () -> Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f", home[0], home[1], home[2])));
        waitTicks(s, 20);
    }

    private static int hydras() {
        int n = 0;
        for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
            if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("twilightforest:hydra")) n++;
        }
        return n;
    }

    private static String goalText() {
        JsonObject goal = ClientState.goal();
        return goal == null ? "" : ClientState.str(goal, "text");
    }

    /**
     * Winning a raid (person's play test 2026-12-18, the Hydra): the tracker follows the run (rooms, boss, won), the
     * dead boss's empty bar is gone while it is still dying, and the dungeon lets go of you: /hub works in the loot
     * window and nothing of the run follows you out. The clear is taken away again so later sections start clean.
     */
    private static void raidWin(List<Step> s, JsonObject gates, int[] nagaGate) {
        if (!gates.has("hydra")) {
            problem("the Hydra gate wasn't built");
            return;
        }
        int[] g = arr(gates.getAsJsonArray("hydra"));
        waitTicks(s, (int) com.dominiontrademarketing.kingdomcore.rules.CombatTimer.COMBAT_TICKS + 30);
        // the gate point is the block players stand in, on the gate stone
        tp(s, g[0] + 0.5, g[1], g[2] + 0.5, g[0], g[1] + 2, g[2] - 3);
        waitTicks(s, 20);
        cmd(s, "kingdom dungeon enter hydra private");
        waitFor(s, "the Hydra raid", () -> Minecraft.getInstance().level.dimension().location().toString().equals("kingdom_core:dungeons"), 400);
        waitFor(s, "the tracker to show the rooms", () -> goalText().equals("Clear the rooms to reach the Hydra"), 100);
        cmd(s, "kingdom admin dungeon skip all");
        waitFor(s, "the Hydra waking", () -> hydras() > 0, 300);
        waitFor(s, "the tracker to show the boss", () -> goalText().equals("Defeat the Hydra!"), 100);
        waitTicks(s, 40);
        boolean[] barUp = {false};
        run(s, () -> {
            barUp[0] = RewardToasts.bossBarShowing();
            note("Hydra boss bar up during the fight: " + barUp[0]);
        });
        shot(s, "hydra-arena-fight");
        cmd(s, "kill @e[type=twilightforest:hydra]");
        waitFor(s, "the win", () -> CHAT.subList(Math.min(chatMark, CHAT.size()), CHAT.size()).stream().anyMatch(l -> l.contains("has been defeated")), 100);
        waitFor(s, "the tracker to show the win", () -> goalText().equals("Hydra defeated! Heading back soon"), 100);
        // two seconds into the Hydra's ten second death: it is still there, its empty bar must not be
        waitTicks(s, 40);
        check(s, () -> {
            note("Hydra still dying: " + (hydras() > 0) + ", boss bar up: " + RewardToasts.bossBarShowing());
            if (!barUp[0]) return null; // no bar was drawn during the fight either, so this run can't tell
            return RewardToasts.bossBarShowing() ? "the dead Hydra's empty boss bar is still on screen" : null;
        });
        shot(s, "hydra-win-loot-window");
        // the fight is won: going to town mid loot window must just work
        cmd(s, "hub");
        waitFor(s, "town after /hub in the loot window", () -> {
            var mc = Minecraft.getInstance();
            return mc.player != null && !mc.player.isSpectator() && mc.level.dimension().location().toString().equals("minecraft:overworld");
        }, 200);
        check(s, () -> CHAT.subList(Math.min(chatMark, CHAT.size()), CHAT.size()).stream().anyMatch(l -> l.contains("Win or fall"))
                ? "/hub was refused after the win (chat: " + chatSince() + ")" : null);
        // the server can take a few seconds to load the town before its next HUD update goes out
        waitFor(s, "the tracker to drop the raid after leaving", () -> !goalText().contains("Hydra") && !goalText().contains("Defeat the"), 300);
        waitFor(s, "the HUD to stop counting us as in a dungeon", () -> !ClientState.bool(ClientState.get(), "inDungeon"), 100);
        close(s);
        cmd(s, "kingdom admin revokeclear hydra");
        // standing on the Hydra's gate stone found its fast travel point: later sections expect only the Naga's
        cmd(s, "kingdom admin forgetspot gate_hydra");
        // end where the Naga part used to: at the Naga gate
        tp(s, nagaGate[0] + 0.5, nagaGate[1], nagaGate[2] + 3.5, nagaGate[0], nagaGate[1] + 2, nagaGate[2]);
    }

    /**
     * Dungeon floors stay clean (person 2026-12-18): an enemy's drops go straight into the bag (here a guaranteed bow
     * from a skeleton nobody landed the kill on, so it goes to the nearest fighter), and an arrow stuck in the floor
     * vanishes after two seconds. Done in the quiet entry room so no hall archers are shooting.
     */
    private static void cleanFloor(List<Step> s) {
        int[] bowsBefore = new int[1];
        check(s, () -> {
            bowsBefore[0] = Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.BOW);
            return null;
        });
        cmd(s, "summon minecraft:skeleton ~2 ~ ~2 {NoAI:1b,HandItems:[{id:\"minecraft:bow\",count:1},{}],HandDropChances:[2.0f,0.0f]}");
        cmd(s, "summon minecraft:arrow ~-2 ~2 ~-2 {pickup:0b,Motion:[0.0,-1.5,0.0]}");
        waitTicks(s, 10);
        cmd(s, "kill @e[type=minecraft:skeleton,distance=..8]");
        waitTicks(s, 20);
        check(s, () -> {
            int items = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.item.ItemEntity && e.distanceTo(Minecraft.getInstance().player) < 12) items++;
            }
            int bows = Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.BOW);
            note("dungeon floor: items on the floor " + items + ", bows in bag " + bowsBefore[0] + " -> " + bows);
            // the bow may go to the bag or the pouch (or be turned into coins): what matters is the floor
            return items > 0 ? items + " dropped item(s) lying on the dungeon floor" : null;
        });
        // anything else that lands on the floor (boss minions' drops, a full bag spilling) is swept up within seconds
        cmd(s, "summon minecraft:item ~3 ~1 ~ {Item:{id:\"minecraft:rotten_flesh\",count:3},PickupDelay:32767s}");
        cmd(s, "summon minecraft:experience_orb ~-3 ~1 ~ {Value:5s}");
        waitTicks(s, 110);
        check(s, () -> {
            int loose = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if ((e instanceof net.minecraft.world.entity.item.ItemEntity || e instanceof net.minecraft.world.entity.ExperienceOrb)
                        && e.distanceTo(Minecraft.getInstance().player) < 12) loose++;
            }
            note("dungeon floor: loose items and orbs left after the sweep " + loose);
            return loose == 0 ? null : loose + " loose item(s) or orb(s) still on the dungeon floor after 5 seconds";
        });
        waitTicks(s, 80);
        check(s, () -> {
            int arrows = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.projectile.AbstractArrow && e.distanceTo(Minecraft.getInstance().player) < 12) arrows++;
            }
            note("dungeon floor: arrows left " + arrows);
            return arrows == 0 ? null : arrows + " arrow(s) still stuck in the dungeon floor";
        });
    }

    private static int nagas() {
        int n = 0;
        for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
            if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("twilightforest:naga")) n++;
        }
        return n;
    }

    /**
     * Dying in a boss fight (person 2026-12-17): respawn as a spirit watching the arena, the choice screen after
     * 15 seconds, then "Rejoin the fight" puts you back at the entrance in survival, still in the run.
     */
    /**
     * The quality-of-life batch as a player meets it: bones dropped 4 blocks away drift over (magnet) and go in the
     * pouch, not the inventory; the pouch screen; a loot beam over an enchanted sword; dying in town makes a grave,
     * the respawn brings a Grave Compass and the HUD arrow, and right-clicking the grave gives everything back;
     * the quest log shows today's contracts.
     */
    private static void qualityOfLife(List<Step> s) {
        // no two Kingdom Core keys on the same default key + modifier
        check(s, PlaytestClient::keyClashes);
        cmd(s, "clear @s");
        cmd(s, "kill @e[type=minecraft:item,distance=..24]");
        // bones already in the pouch from earlier sections (enemy loot) count as the baseline
        long[] bonesBefore = {0};
        cmd(s, "kingdom pouch");
        waitFor(s, "the pouch screen (before)", () -> Minecraft.getInstance().screen instanceof PouchScreen, 100);
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof PouchScreen p) bonesBefore[0] = p.count("minecraft:bone");
            Minecraft.getInstance().setScreen(null);
        });
        // 2.5 blocks away: past vanilla's pick-up reach, so only the magnet brings it in. Further out it could drop off a
        // ledge (where the skills section left the player) and land out of the magnet's 6-block range.
        cmd(s, "summon minecraft:item ~2.5 ~0.5 ~ {Item:{id:\"minecraft:bone\",count:6}}");
        waitTicks(s, 80);
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.BONE) == 0 ? null
                : "bones went into the inventory instead of the pouch");
        check(s, () -> Minecraft.getInstance().level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                Minecraft.getInstance().player.getBoundingBox().inflate(24)).isEmpty() ? null : "the magnet didn't bring the bones over");
        cmd(s, "kingdom pouch");
        waitFor(s, "the pouch screen", () -> Minecraft.getInstance().screen instanceof PouchScreen, 100);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.count("minecraft:bone") == bonesBefore[0] + 6 ? null
                : "the pouch screen doesn't show 6 more bones (had " + bonesBefore[0] + ", shows "
                        + (Minecraft.getInstance().screen instanceof PouchScreen q ? q.count("minecraft:bone") : -1) + ")");
        layout(s, "pouch");
        shot(s, "loot-pouch");
        close(s);
        // the Vault: store a sword from the hotbar, see it with the compare pane, take it back out
        cmd(s, "clear @s minecraft:iron_sword");
        cmd(s, "give @s minecraft:iron_sword");
        cmd(s, "kingdom vault");
        waitFor(s, "the Vault screen", () -> Minecraft.getInstance().screen instanceof VaultScreen, 100);
        int[] vaultBefore = {0};
        int[] swordSlot = {-1};
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof VaultScreen v) vaultBefore[0] = v.itemCount();
            swordSlot[0] = Minecraft.getInstance().player.getInventory().findSlotMatchingItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
            for (int i = 0; i < 36 && swordSlot[0] < 0; i++) {
                if (Minecraft.getInstance().player.getInventory().getItem(i).is(net.minecraft.world.item.Items.IRON_SWORD)) swordSlot[0] = i;
            }
            if (swordSlot[0] >= 0) Minecraft.getInstance().player.connection.sendCommand("kingdom vault put " + swordSlot[0]);
        });
        waitFor(s, "the sword in the Vault", () -> Minecraft.getInstance().screen instanceof VaultScreen v && v.itemCount() == vaultBefore[0] + 1, 100);
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.IRON_SWORD) == 0 ? null
                : "the sword is still in the inventory after storing it");
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof VaultScreen v) v.selectFirst("minecraft:iron_sword");
        });
        waitTicks(s, 4);
        layout(s, "vault");
        shot(s, "vault");
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof VaultScreen v) v.takeSelected();
        });
        waitFor(s, "the sword back in the inventory", () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.IRON_SWORD) == 1, 100);
        check(s, () -> Minecraft.getInstance().screen instanceof VaultScreen v && v.itemCount() == vaultBefore[0] ? null : "the Vault still lists the sword");
        close(s);
        // quick transfers: click a stack in the pouch screen's inventory to put it in, click the pouch to take it out;
        // a pickaxe stays; Stash takes loot and junk but leaves planks.
        // Start with no cobblestone in the pouch: in a full run the shop section's Buyback puts its stack back here.
        cmd(s, "kingdom pouch take minecraft:cobblestone -1");
        waitTicks(s, 6);
        cmd(s, "clear @s minecraft:cobblestone");
        close(s);
        cmd(s, "give @s minecraft:cobblestone 40");
        cmd(s, "give @s minecraft:iron_pickaxe");
        cmd(s, "give @s minecraft:oak_planks 12");
        cmd(s, "kingdom pouch");
        waitFor(s, "the pouch screen", () -> Minecraft.getInstance().screen instanceof PouchScreen, 100);
        shot(s, "pouch-with-inventory");
        run(s, () -> clickInvSlot(net.minecraft.world.item.Items.IRON_PICKAXE));
        run(s, () -> clickInvSlot(net.minecraft.world.item.Items.COBBLESTONE));
        waitTicks(s, 20);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.count("minecraft:cobblestone") == 40 ? null
                : "clicking cobblestone in the pouch screen didn't put 40 in the pouch");
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE) == 0 ? null
                : "cobblestone still in the inventory after clicking it in");
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.IRON_PICKAXE) == 1 ? null
                : "the pickaxe went in the pouch");
        // search: the grid narrows to the matching items, a search with no match says so, and clearing brings all back
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof PouchScreen p) p.search("cobble");
        });
        waitTicks(s, 4);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.shownIds().equals(java.util.List.of("minecraft:cobblestone")) ? null
                : "searching the pouch for \"cobble\" shows " + (Minecraft.getInstance().screen instanceof PouchScreen q ? q.shownIds() : "no pouch"));
        layout(s, "pouch-search");
        shot(s, "pouch-search");
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof PouchScreen p) p.search("no such thing");
        });
        waitTicks(s, 4);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.shownIds().isEmpty() ? null : "a search with no match still shows items");
        shot(s, "pouch-search-empty");
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof PouchScreen p) p.search("");
        });
        waitTicks(s, 4);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.shownIds().contains("minecraft:cobblestone") && p.shownIds().size() >= 1 ? null
                : "clearing the search didn't bring the pouch items back");
        cmd(s, "kingdom pouch take minecraft:cobblestone 0");
        waitTicks(s, 10);
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE) == 40 ? null
                : "taking the cobblestone back out didn't work");
        run(s, () -> {
            // into the main inventory (the hotbar keeps junk), then Stash
            var inv = Minecraft.getInstance().player.getInventory();
            int from = inv.findSlotMatchingItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE));
            if (from >= 0 && from < 9) Minecraft.getInstance().gameMode.handleInventoryMouseClick(
                    Minecraft.getInstance().player.inventoryMenu.containerId, 36 + from, 0,
                    net.minecraft.world.inventory.ClickType.QUICK_MOVE, Minecraft.getInstance().player);
        });
        waitTicks(s, 6);
        click(s, "Stash", l -> l.startsWith("Stash"));
        waitTicks(s, 20);
        check(s, () -> Minecraft.getInstance().screen instanceof PouchScreen p && p.count("minecraft:cobblestone") == 40 ? null
                : "Stash didn't put the cobblestone back in");
        check(s, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.OAK_PLANKS) == 12 ? null
                : "Stash took the planks");
        close(s);
        // the inventory's Pouch and Stash buttons
        run(s, () -> Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(Minecraft.getInstance().player)));
        waitTicks(s, 10);
        check(s, () -> widgetsText(Minecraft.getInstance().screen).contains("Pouch") ? null : "no Pouch button on the inventory");
        check(s, () -> widgetsText(Minecraft.getInstance().screen).contains("Stash") ? null : "no Stash button on the inventory");
        shot(s, "inventory-pouch-button");
        close(s);
        cmd(s, "clear @s");

        // a loot beam over good loot (it can't be picked up, so the magnet leaves it)
        cmd(s, "summon minecraft:item ^ ^ ^6 {PickupDelay:32767,Item:{id:\"minecraft:diamond_sword\",count:1,"
                + "components:{\"minecraft:enchantments\":{levels:{\"minecraft:sharpness\":3}}}}}");
        waitTicks(s, 30);
        shot(s, "loot-beam");
        cmd(s, "kill @e[type=minecraft:item,distance=..24]");

        // dying in town: the grave
        cmd(s, "give @s minecraft:torch 20");
        cmd(s, "give @s minecraft:oak_log 16");
        // jewelry is worn gear: it stays on through a death (it used to fall on the ground as loose items)
        cmd(s, "curios replace ring 0 @s with kingdom_core:ruby_ring 1");
        cmd(s, "curios replace necklace 0 @s with kingdom_core:valor_amulet 1");
        cmd(s, "curios replace charm 0 @s with kingdom_core:misers_charm 1");
        waitFor(s, "the ring, amulet and charm on", () -> wornAccessories().size() == 3, 100);
        cmd(s, "kill @s");
        waitFor(s, "the death screen", () -> Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.DeathScreen, 100);
        run(s, () -> {
            Minecraft.getInstance().player.respawn();
            Minecraft.getInstance().setScreen(null);
        });
        waitFor(s, "the Grave Compass", () -> {
            var mc = Minecraft.getInstance();
            if (mc.player == null) return false;
            for (ItemStack st : mc.player.getInventory().items) if (st.getHoverName().getString().equals("Grave Compass")) return true;
            return false;
        }, 200);
        for (String c : List.of("effect give @s minecraft:resistance infinite 4 true", "effect give @s minecraft:saturation infinite 0 true",
                "effect give @s minecraft:regeneration infinite 2 true")) cmd(s, c);
        waitTicks(s, 20);
        check(s, () -> {
            JsonObject g = ClientState.goal();
            return g != null && ClientState.str(g, "text").contains("grave") && g.has("x") ? null : "the HUD doesn't point at the grave (" + g + ")";
        });
        shot(s, "grave-compass-hud");
        check(s, () -> {
            List<String> worn = wornAccessories();
            return worn.size() == 3 ? null : "after dying only these accessories are still worn: " + worn + " (want ring, amulet, charm)";
        });
        check(s, () -> {
            for (ItemStack st : Minecraft.getInstance().player.getInventory().items)
                if (PLAYTEST_JEWELRY.contains(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath())) return "an accessory came back in the bag, not worn: " + st;
            return null;
        });
        cmd(s, "curios clear @s");
        later(s, x -> {
            JsonObject g = ClientState.goal();
            if (g == null || !g.has("x")) return;
            double gx = g.get("x").getAsDouble(), gy = g.get("y").getAsDouble(), gz = g.get("z").getAsDouble();
            tp(x, gx + 2.5, gy, gz - 2.5, gx, gy + 0.5, gz);
            shot(x, "grave");
            run(x, () -> {
                Minecraft mc = Minecraft.getInstance();
                net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(gx, gy, gz);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                        net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false));
            });
            waitTicks(x, 20);
            check(x, () -> {
                var inv = Minecraft.getInstance().player.getInventory();
                int torches = inv.countItem(net.minecraft.world.item.Items.TORCH), logs = inv.countItem(net.minecraft.world.item.Items.OAK_LOG);
                return torches == 20 && logs == 16 ? null : "grave gave back " + torches + " torches and " + logs + " logs (chat: " + chatSince() + ")";
            });
            check(x, () -> Minecraft.getInstance().player.getInventory().countItem(net.minecraft.world.item.Items.COMPASS) == 0 ? null
                    : "the Grave Compass is still there after opening the grave");
            shot(x, "grave-opened");
        });

        // today's contracts in the quest log
        run(s, () -> Minecraft.getInstance().setScreen(new QuestLogScreen()));
        waitTicks(s, 10);
        check(s, () -> ClientState.contracts() != null && ClientState.contracts().getAsJsonArray("list").size() == 3 ? null
                : "no daily contracts reached the client");
        layout(s, "daily contracts");
        shot(s, "daily-contracts");
        close(s);

        // optional world events: off by default, the quest log toggle turns them on, an event shows on the HUD
        check(s, () -> !ClientState.bool(ClientState.contracts(), "events") ? null : "world events were on before opting in");
        cmd(s, "kingdom events on");
        waitTicks(s, 20);
        check(s, () -> ClientState.bool(ClientState.contracts(), "events") ? null : "world events didn't turn on");
        run(s, () -> Minecraft.getInstance().setScreen(new QuestLogScreen()));
        waitTicks(s, 10);
        layout(s, "daily contracts with the world events toggle");
        close(s);
        cmd(s, "kingdom admin event start bandit_ambush");
        waitTicks(s, 40);
        check(s, () -> {
            JsonObject g = ClientState.goal();
            String text = g == null ? "" : ClientState.str(g, "text");
            return text.startsWith("World event") ? null : "HUD goal during a world event was '" + text + "' (chat: " + chatSince() + ")";
        });
        shot(s, "world-event");
        cmd(s, "kingdom admin event stop");
        cmd(s, "kingdom events off");
        waitTicks(s, 20);
        check(s, () -> !ClientState.bool(ClientState.contracts(), "events") ? null : "world events didn't turn off");

        // titles and collections: the dialog opens and fits
        cmd(s, "kingdom titles");
        waitTicks(s, 20);
        check(s, () -> Minecraft.getInstance().screen instanceof DialogScreen ? null
                : "titles screen didn't open (screen: " + Minecraft.getInstance().screen + ")");
        layout(s, "titles and collections");
        shot(s, "titles-and-collections");
        close(s);

        // the Profile tab: your face, rank, title, clan and life-time numbers
        cmd(s, "kingdom profile");
        waitFor(s, "the Profile tab", () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.PROFILE, 60);
        layout(s, "profile");
        shot(s, "profile");
        close(s);
        cmd(s, "clear @s");
    }

    /**
     * Solo, so falling means everyone is down: the run ends (person 2026-12-18: "if all participants die in a
     * dungeon, it ends. They keep their loot"). After the respawn we're back in the overworld with our bag intact.
     * Waiting as a spirit and rejoining while a friend still fights needs two clients; DungeonRunTest covers it.
     */
    private static void fallEndsSoloRun(List<Step> s) {
        cmd(s, "give @s minecraft:emerald 3");
        run(s, () -> chatMark = CHAT.size());
        cmd(s, "kill @s");
        waitFor(s, "the death screen", () -> Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.DeathScreen, 100);
        run(s, () -> {
            Minecraft.getInstance().player.respawn();
            Minecraft.getInstance().setScreen(null);
        });
        waitFor(s, "back in the overworld", () -> {
            var mc = Minecraft.getInstance();
            return mc.player != null && !mc.player.isSpectator() && mc.level.dimension().location().toString().equals("minecraft:overworld");
        }, 300);
        waitTicks(s, 20);
        check(s, () -> CHAT.subList(Math.min(chatMark, CHAT.size()), CHAT.size()).stream().anyMatch(l -> l.contains("Everyone is down")) ? null : "no run-over message after everyone fell (chat: " + chatSince() + ")");
        check(s, () -> {
            var inv = Minecraft.getInstance().player.getInventory();
            int emeralds = 0;
            for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(net.minecraft.world.item.Items.EMERALD)) emeralds += inv.getItem(i).getCount();
            note("emeralds kept after the wipe: " + emeralds);
            return emeralds >= 3 ? null : "items were lost when the run ended (" + emeralds + " emeralds)";
        });
        shot(s, "dungeon-wipe-home");
        cmd(s, "clear @s minecraft:emerald");
        // dying cleared the Resistance the Naga section gave; later sections (rare bosses) count on it, as they did
        // when the old rejoin flow gave it back
        cmd(s, "effect give @s minecraft:resistance infinite 4 true");
    }

    /**
     * Opens Xaero's world map (M), clicks its Fast Travel button, checks the Naga gate was unlocked by the earlier
     * visit, travels to town, then (cooldown reset) back to the Naga gate from the map screen.
     */
    private static void fastTravel(List<Step> s) {
        run(s, () -> note("fast travel key: " + TravelClient.keyName()));
        waitTicks(s, 220); // let the "in combat" time from the arena run out
        close(s);
        run(s, () -> chatMark = CHAT.size());
        openXaeroMap(s);
        run(s, () -> note("map buttons: " + widgetsText(Minecraft.getInstance().screen)));
        shot(s, "xaero-map-fast-travel-button");
        click(s, "Fast Travel", l -> l.equals("Fast Travel"));
        waitFor(s, "the Fast Travel map", () -> Minecraft.getInstance().screen instanceof TravelScreen, 100);
        run(s, () -> { // keep going without Xaero's button, so the rest still gets checked
            if (!(Minecraft.getInstance().screen instanceof TravelScreen)) Minecraft.getInstance().player.connection.sendCommand("kingdom travel");
        });
        waitFor(s, "the Fast Travel map", () -> Minecraft.getInstance().screen instanceof TravelScreen, 100);
        travelTo(s, "town", pos("spawn"), 8, "fast-travel-map", "fast-travel-arrived-town");
        cmd(s, "kingdom travel resetcooldown");
        cmd(s, "kingdom travel");
        waitFor(s, "the Fast Travel map", () -> Minecraft.getInstance().screen instanceof TravelScreen, 100);
        JsonObject gates = world.getAsJsonObject("gates");
        if (gates.has("naga")) travelTo(s, "gate_naga", arr(gates.getAsJsonArray("naga")), 24, "fast-travel-map-gate", "fast-travel-arrived-naga");
        else problem("no Naga gate to travel to");
        cmd(s, "kingdom travel resetcooldown");
    }

    /** Presses Xaero's world map key (M) and waits for the map screen. */
    private static void openXaeroMap(List<Step> s) {
        run(s, () -> {
            KeyMapping map = null;
            for (KeyMapping k : Minecraft.getInstance().options.keyMappings) {
                String n = k.getName().toLowerCase(Locale.ROOT);
                if (n.contains("xaero") && n.contains("map") && k.getKey().getValue() == org.lwjgl.glfw.GLFW.GLFW_KEY_M) map = k;
            }
            if (map == null) problem("no Xaero's world map key on M");
            else {
                note("Xaero map key: " + map.getName());
                KeyMapping.click(map.getKey());
            }
        });
        waitFor(s, "Xaero's world map", () -> Minecraft.getInstance().screen != null, 100);
        waitTicks(s, 20);
        run(s, () -> {
            Screen sc = Minecraft.getInstance().screen;
            note("map screen: " + (sc == null ? "none" : sc.getClass().getName()));
            if (sc == null || !TravelClient.isXaeroWorldMap(sc)) problem("M didn't open Xaero's world map (screen " + screenName() + ")");
        });
    }

    /**
     * Standing in town: the server's landmarks reach the client, become Xaero's waypoints, and their names are
     * written on the minimap and on the world map (M). Also checks our world map sum against the block Xaero's
     * itself says is under the mouse. Play test 2026-12-17: the map was "serving 0 purpose" without names.
     */
    private static void mapNames(List<Step> s) {
        waitTicks(s, 60);
        run(s, () -> {
            var all = com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.all();
            long buildings = all.stream().filter(l -> l.kind().equals("building")).count();
            long gates = all.stream().filter(l -> l.kind().equals("gate")).count();
            int waypoints = com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.xaeroWaypoints();
            int[] mm = com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.minimapMarkers();
            note("landmarks: " + all.size() + " (" + buildings + " buildings, " + gates + " gates), our Xaero's waypoints: " + waypoints
                    + ", minimap: " + (mm == null ? "no minimap" : mm[0] + " icons, " + mm[1] + " names, goal " + (mm[2] == 1 ? (mm[3] == 1 ? "on the edge" : "on the map") : "not drawn")));
            if (buildings == 0) problem("no town buildings in the map landmarks");
            if (gates == 0) problem("no boss gates in the map landmarks");
            // before any boss is beaten only the Naga's gate is on the map; the rest show as the chain is beaten
            if (all.stream().anyMatch(l -> l.kind().equals("gate") && !l.id().equals("gate_naga"))) problem("a later boss gate is on the map before the Naga is beaten");
            // play test 2026-12-18: Xaero's letter pins (and their floating letters in the world) are gone; we draw our own icons
            if (waypoints > 0) problem("Kingdom Core still puts " + waypoints + " waypoints in Xaero's (letter pins in the world)");
            if (mm == null || mm[0] < 1) problem("no landmark icons on the minimap in town");
            if (com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.goal() != null && (mm == null || mm[2] != 1)) {
                problem("the HUD goal isn't marked on the minimap");
            }
        });
        shot(s, "map-minimap-names");
        openXaeroMap(s);
        waitTicks(s, 40);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            var window = mc.getWindow();
            // move the mouse off the middle so Xaero's works out the block under it, then compare with our sum
            org.lwjgl.glfw.GLFW.glfwSetCursorPos(window.getWindow(), window.getScreenWidth() / 2.0 + 120, window.getScreenHeight() / 2.0 + 70);
        });
        waitTicks(s, 10);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            Screen sc = mc.screen;
            if (sc == null) return;
            double[] cam = com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.camera(sc);
            int[] xaero = com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.xaeroMouseBlock(sc);
            if (cam == null || xaero == null) {
                problem("couldn't read Xaero's world map camera");
                return;
            }
            double[] ours = com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.toBlock(cam, mc.mouseHandler.xpos(), mc.mouseHandler.ypos());
            note("world map camera " + Math.round(cam[0]) + ", " + Math.round(cam[1]) + " at " + String.format(Locale.ROOT, "%.2f", cam[2])
                    + " px/block; mouse block Xaero's " + xaero[0] + ", " + xaero[1] + " vs ours " + (int) Math.floor(ours[0]) + ", " + (int) Math.floor(ours[1])
                    + "; names drawn " + com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastDrawn()
                    + " of " + com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastOnScreen() + " on screen");
            if (Math.abs(Math.floor(ours[0]) - xaero[0]) > 1 || Math.abs(Math.floor(ours[1]) - xaero[1]) > 1) {
                problem("our world map positions don't match Xaero's (names would be in the wrong place)");
            }
            if (com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastIcons() < 1) problem("no landmark icons on the world map");
            if (com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastDrawn() < 1) problem("no landmark names on the world map");
            var biomes = com.dominiontrademarketing.kingdomcore.client.map.BiomeLabels.all();
            String under = com.dominiontrademarketing.kingdomcore.client.map.BiomeLabels.biomeAt(ours[0], ours[1]);
            String here = mc.level.getBiome(mc.player.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("?");
            note("biome names: " + biomes.size() + " areas from the server, " + com.dominiontrademarketing.kingdomcore.client.map.BiomeLabels.lastDrawn()
                    + " drawn; under the mouse: " + under + "; standing in " + here + " (map grid says "
                    + com.dominiontrademarketing.kingdomcore.client.map.BiomeLabels.biomeAt(mc.player.getX(), mc.player.getZ()) + ")");
            if (biomes.isEmpty()) problem("no biome names reached the client");
            if (under == null) problem("no biome under the mouse on the world map");
        });
        shot(s, "map-world-names");
        mapMarkers(s);
        close(s);
    }

    /**
     * On the open world map: zoomed out the town folds into one icon (no building dots), the Map key opens and turning
     * a kind off removes its icons, and hovering an icon shows its tooltip. Screenshots each (before/after for the
     * marker clean-up, play test 2026-12-18).
     */
    private static void mapMarkers(List<Step> s) {
        double[] saved = new double[1];
        run(s, () -> saved[0] = xaeroDestScale(-1));
        run(s, () -> xaeroDestScale(0.35));
        waitTicks(s, 40);
        run(s, () -> {
            Screen sc = Minecraft.getInstance().screen;
            double[] cam = sc == null ? null : com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.camera(sc);
            note("zoomed out: " + (cam == null ? "?" : String.format(Locale.ROOT, "%.2f", cam[2])) + " px/block, icons "
                    + com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastIcons() + ", folded "
                    + com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastFolded() + ", names "
                    + com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastDrawn());
            if (cam != null && cam[2] < 1.5) {
                long buildingsShown = com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.all().stream()
                        .filter(l -> com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.visibleAt(l, cam[2]) && l.isBuilding()).count();
                if (buildingsShown > 0) problem("zoomed out, the town's buildings still show instead of one town icon");
            }
            if (com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastIcons() < 1) problem("no icons on the zoomed-out world map");
            // point at the town icon for the tooltip shot
            var town = com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.all().stream().filter(l -> l.kind().equals("town")).findFirst();
            if (cam != null && town.isPresent()) {
                double[] p = com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.toGui(cam, town.get().x() + 0.5, town.get().z() + 0.5);
                double gsc = Minecraft.getInstance().getWindow().getGuiScale();
                org.lwjgl.glfw.GLFW.glfwSetCursorPos(Minecraft.getInstance().getWindow().getWindow(), p[0] * gsc, p[1] * gsc);
            }
        });
        waitTicks(s, 10);
        shot(s, "map-markers-zoomed-out");
        run(s, () -> com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.setKeyOpen(true));
        waitTicks(s, 5);
        shot(s, "map-markers-key");
        run(s, () -> {
            int before = com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.lastIcons();
            com.dominiontrademarketing.kingdomcore.client.map.MapPrefs.toggle("town");
            note("Map key: town turned off (icons before " + before + ")");
        });
        waitTicks(s, 5);
        run(s, () -> {
            boolean anyTown = false;
            Screen sc = Minecraft.getInstance().screen;
            double[] cam = sc == null ? null : com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.camera(sc);
            for (var l : com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.all()) {
                if (cam != null && l.kind().equals("town") && com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.visibleAt(l, cam[2])) anyTown = true;
            }
            if (anyTown) problem("turning Town off in the Map key didn't hide the town icon");
            com.dominiontrademarketing.kingdomcore.client.map.MapPrefs.toggle("town");
            com.dominiontrademarketing.kingdomcore.client.map.WorldMapLabels.setKeyOpen(false);
            xaeroDestScale(saved[0] > 0 ? saved[0] : 3.0);
        });
        waitTicks(s, 30);
    }

    /** Xaero's world map zoom (GuiMap.destScale, static), set to {@code to} when it's above 0; returns the old one or -1. */
    private static double xaeroDestScale(double to) {
        Screen sc = Minecraft.getInstance().screen;
        if (sc == null || !TravelClient.isXaeroWorldMap(sc)) return -1;
        try {
            java.lang.reflect.Field f = sc.getClass().getDeclaredField("destScale");
            f.setAccessible(true);
            double old = f.getDouble(null);
            if (to > 0) f.setDouble(null, to);
            return old;
        } catch (ReflectiveOperationException | RuntimeException e) {
            note("couldn't set Xaero's world map zoom: " + e);
            return -1;
        }
    }

    /** On the open Fast Travel map: picks {@code id}, clicks Travel, and waits to arrive within {@code within} blocks of {@code at}. */
    private static void travelTo(List<Step> s, String id, int[] at, int within, String mapShot, String arriveShot) {
        layout(s, "fast travel map");
        run(s, () -> {
            if (Minecraft.getInstance().screen instanceof TravelScreen ts) {
                if (!ts.isUnlocked(id)) problem(id + " isn't unlocked on the Fast Travel map");
                if (!ts.select(id)) problem(id + " isn't on the Fast Travel map");
            } else {
                problem("the Fast Travel map isn't open (screen " + screenName() + ")");
            }
        });
        shot(s, mapShot);
        click(s, "Travel", l -> l.equals("Travel"));
        waitFor(s, "arriving at " + id, () -> {
            var p = Minecraft.getInstance().player;
            return Math.abs(p.getX() - at[0]) <= within && Math.abs(p.getZ() - at[2]) <= within;
        }, 20 * 15);
        waitTicks(s, 40);
        run(s, () -> note("after travelling to " + id + ": at " + Minecraft.getInstance().player.blockPosition().toShortString() + ", chat: " + chatSince()));
        shot(s, arriveShot);
    }

    /** Each class weapon in the hand, first person (and a few in third person), so the held models can be judged. */
    private static void heldWeapons(List<Step> s) {
        String[] weapons = {"levy_longsword", "alley_knife", "gatekeeper_hammer", "hedge_wand", "fletcher_shortbow",
                "trollhewn_cleaver", "mirefang_dagger", "shaleguard_maul", "gloomspun_staff", "greenwood_longbow",
                "kingsward_longsword", "duskwoven_dagger", "dawnwall_warhammer", "emberveil_staff", "starfall_warbow"};
        cmd(s, "clear @s");
        cmd(s, "time set noon");
        run(s, () -> Minecraft.getInstance().player.setXRot(10));
        for (String id : weapons) {
            cmd(s, "clear @s");
            cmd(s, "give @s kingdom_core:" + id);
            waitTicks(s, 10);
            run(s, () -> Minecraft.getInstance().player.getInventory().selected = 0);
            check(s, () -> {
                String held = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Minecraft.getInstance().player.getMainHandItem().getItem()).getPath();
                return held.equals(id) ? null : "holding " + held + ", not " + id;
            });
            shot(s, "held-" + id);
            if (id.endsWith("bow")) {   // drawn, with the arrow on the string
                cmd(s, "give @s minecraft:arrow 4");
                run(s, () -> Minecraft.getInstance().options.keyUse.setDown(true));
                waitTicks(s, 25);
                shot(s, "held-" + id + "-drawn");
                run(s, () -> Minecraft.getInstance().options.keyUse.setDown(false));
                waitTicks(s, 10);
            }
            if (id.equals("levy_longsword") || id.equals("dawnwall_warhammer") || id.equals("emberveil_staff") || id.equals("fletcher_shortbow")) {
                run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
                waitTicks(s, 10);
                shot(s, "held-" + id + "-third-person");
                run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
                waitTicks(s, 5);
            }
        }
        cmd(s, "clear @s");
    }

    /**
     * Gear tooltips show real numbers and a better/worse verdict (person 2026-12-19: the Hollow Stag's bow showed no
     * stats). As an Archer holding a Fletcher Shortbow: the Hollowhorn and a Greenwood Longbow each get "Damage per
     * second", "Arrow damage" and a verdict against the shortbow; a melee weapon and an armor piece get theirs too;
     * vanilla's "When in Main Hand" lines are gone. Each tooltip is shot on its own (gear-tooltip-*.png).
     */
    private static void gearTooltips(List<Step> s) {
        String[] classBefore = {null};
        run(s, () -> classBefore[0] = ClientState.classId());
        cmd(s, "kingdom admin class archer");
        waitFor(s, "the Archer class", () -> ClientState.family().equals("archer"), 100);
        cmd(s, "clear @s");
        cmd(s, "give @s kingdom_core:fletcher_shortbow");
        cmd(s, "give @s kingdom_core:levy_longsword");
        cmd(s, "give @s kingdom_core:hollowhorn");
        cmd(s, "give @s kingdom_core:greenwood_longbow");
        cmd(s, "give @s kingdom_core:trollhewn_cleaver");
        cmd(s, "give @s kingdom_core:levy_helmet");
        cmd(s, "item replace entity @s armor.head with kingdom_core:gatekeeper_helmet");
        run(s, () -> Minecraft.getInstance().player.getInventory().selected = 0);
        waitTicks(s, 40); // weapons roll when carried
        String[][] shots = {{"hollowhorn", "fletcher"}, {"greenwood_longbow", "fletcher"}, {"fletcher_shortbow", ""},
                {"trollhewn_cleaver", "levy"}, {"levy_helmet", "gatekeeper"}};
        for (String[] shot : shots) {
            String id = shot[0];
            run(s, () -> Minecraft.getInstance().setScreen(new TooltipShot(find("kingdom_core:" + id))));
            waitTicks(s, 5);
            check(s, () -> {
                List<String> tip = TooltipShot.lines(find("kingdom_core:" + id));
                String all = String.join(" | ", tip);
                if (all.contains("When in Main Hand") || all.contains("When on Head")) return id + ": vanilla attribute lines still show: " + all;
                if (id.equals("levy_helmet")) {
                    if (!all.contains("Defense rating") || !all.contains("Armor:")) return id + ": no armor stats: " + all;
                } else if (!all.contains("Damage per second")) return id + ": no damage per second: " + all;
                if (id.contains("bow") || id.equals("hollowhorn")) {
                    if (!all.contains("Arrow damage") || !all.contains("Full draw")) return id + ": no arrow stats: " + all;
                }
                if (id.equals("hollowhorn") && !all.contains("Homing ghost arrows")) return "hollowhorn: ghost arrows not listed: " + all;
                if (!shot[1].isEmpty() && !(all.contains("Upgrade:") || all.contains("Weaker:") || all.contains("About the same"))) {
                    return id + ": no better/worse verdict against the " + shot[1] + " item: " + all;
                }
                if (!shot[1].isEmpty() && !all.contains("\u25B2") && !all.contains("\u25BC")) return id + ": no green/red arrows: " + all;
                if (id.equals("fletcher_shortbow") && !all.contains("Your current bow")) return "the held bow doesn't say it's the current one: " + all;
                if (id.equals("fletcher_shortbow") && (all.contains("\u25B2") || all.contains("\u25BC"))) return "the held bow is compared with itself: " + all;
                note("tooltip " + id + ": " + all);
                return null;
            });
            shot(s, "gear-tooltip-" + id.replace('_', '-'));
        }
        close(s);
        cmd(s, "clear @s");
        later(s, x -> {
            String back = classBefore[0] == null || classBefore[0].isEmpty() ? "none" : classBefore[0];
            cmd(x, "kingdom admin class " + back);
            waitFor(x, "the class to be put back", () -> ClientState.classId().equals("none".equals(back) ? "" : back), 100);
        });
    }

    /** The first stack of an item in the player's inventory or armor, or EMPTY. */
    private static ItemStack find(String itemId) {
        var p = Minecraft.getInstance().player;
        for (ItemStack st : p.getInventory().items) {
            if (net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString().equals(itemId)) return st;
        }
        for (ItemStack st : p.getInventory().armor) {
            if (net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString().equals(itemId)) return st;
        }
        return ItemStack.EMPTY;
    }

    /** A bare screen showing one item's tooltip, built the same way as hovering it in the inventory. */
    static final class TooltipShot extends net.minecraft.client.gui.screens.Screen {
        private final ItemStack stack;

        TooltipShot(ItemStack stack) {
            super(net.minecraft.network.chat.Component.literal("Tooltip"));
            this.stack = stack;
        }

        static List<String> lines(ItemStack stack) {
            List<String> out = new ArrayList<>();
            for (net.minecraft.network.chat.Component c : getTooltipFromItem(Minecraft.getInstance(), stack)) out.add(c.getString());
            return out;
        }

        @Override
        public void render(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.render(g, mouseX, mouseY, partialTick);
            if (stack.isEmpty()) return;
            g.renderItem(stack, 8, 8);
            g.renderTooltip(font, getTooltipFromItem(Minecraft.getInstance(), stack), stack.getTooltipImage(), 18, 30);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }

    /**
     * The lookbook: every class in its tier 1, 6 and 10 set, seen from behind with the weapon put away (it must show
     * on the back) and from the front with it in the hand. These are the pictures gear looks are judged from.
     */
    private static int lookArmorMark;

    private static int costumeMark, hiddenMark;

    private static WardrobeScreen wardrobeOpen;

    private static com.dominiontrademarketing.kingdomcore.look.WardrobeClient.Look myLook() {
        return com.dominiontrademarketing.kingdomcore.look.WardrobeClient.of(Minecraft.getInstance().player);
    }

    /** True while the very same Wardrobe screen is still open (an action refreshed it instead of closing it). */
    private static boolean sameWardrobe() {
        return wardrobeOpen != null && Minecraft.getInstance().screen == wardrobeOpen;
    }

    /**
     * The Wardrobe screen: opens as a tab of the menu and fits at every GUI scale; picking a costume previews it on you
     * without putting it on; hiding a piece, wearing and taking off all leave the same screen open (person 2026-12-19:
     * "I hate how a menu closes everytime you do an action").
     */
    private static void wardrobePage(List<Step> s) {
        cmd(s, "kingdom admin wardrobe give @s crimson_duelist");
        cmd(s, "kingdom wardrobe");
        waitFor(s, "the Wardrobe tab", () -> Minecraft.getInstance().screen instanceof WardrobeScreen
                && KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.WARDROBE, 60);
        run(s, () -> wardrobeOpen = (WardrobeScreen) Minecraft.getInstance().screen);
        layout(s, "wardrobe");
        shot(s, "wardrobe");
        run(s, () -> wardrobeOpen.pick("horned_reaper"));
        waitTicks(s, 10);
        check(s, () -> "horned_reaper".equals(wardrobeOpen.picked()) ? null : "picking Horned Reaper picked " + wardrobeOpen.picked());
        check(s, () -> myLook() == null ? null : "a preview was put on in the world");
        layout(s, "wardrobe preview");
        shot(s, "wardrobe-preview");
        // hide the helmet: the screen stays, and shows it
        run(s, () -> wardrobeOpen.toggle("head"));
        waitFor(s, "the helmet hidden with the Wardrobe still open", () -> myLook() != null && myLook().hidden() == 1 && sameWardrobe(), 60);
        run(s, () -> wardrobeOpen.toggle("head"));
        waitFor(s, "the helmet shown again with the Wardrobe still open", () -> myLook() == null && sameWardrobe(), 60);
        // wear an owned costume with its button, then take it off: still the same screen
        run(s, () -> wardrobeOpen.pick("crimson_duelist"));
        waitTicks(s, 5);
        run(s, () -> wardrobeOpen.pressPrimary());
        waitFor(s, "Crimson Duelist worn with the Wardrobe still open", () -> myLook() != null && myLook().costume() != null
                && myLook().costume().id().equals("crimson_duelist") && sameWardrobe(), 60);
        waitTicks(s, 10);
        layout(s, "wardrobe wearing");
        shot(s, "wardrobe-wearing");
        run(s, () -> wardrobeOpen.pressPrimary());
        waitFor(s, "the costume taken off with the Wardrobe still open", () -> myLook() == null && sameWardrobe(), 60);
        waitTicks(s, 5);
        close(s);
    }

    /**
     * Every costume from the front (costume-<id>.png), on top of the armor still worn from the gear lookbook; the last
     * one again with no armor at all (a costume needs none under it); then the armor back on with all four pieces
     * hidden (armor-hidden.png: bare skin, arms showing).
     */
    private static void costumeLookbook(List<Step> s) {
        run(s, () -> {
            Minecraft.getInstance().player.getInventory().selected = 0;
            Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
        });
        String last = "";
        for (com.dominiontrademarketing.kingdomcore.look.Costumes.Costume c : com.dominiontrademarketing.kingdomcore.look.Costumes.named()) {
            String id = c.id();
            last = id;
            run(s, () -> costumeMark = com.dominiontrademarketing.kingdomcore.look.WardrobeClient.costumeDrawn());
            cmd(s, "kingdom admin wardrobe show @s " + id);
            waitFor(s, "costume " + id + " drawn on all four pieces", () -> {
                com.dominiontrademarketing.kingdomcore.look.WardrobeClient.Look look =
                        com.dominiontrademarketing.kingdomcore.look.WardrobeClient.of(Minecraft.getInstance().player);
                return look != null && look.costume() != null && look.costume().id().equals(id)
                        && com.dominiontrademarketing.kingdomcore.look.WardrobeClient.costumeDrawn() >= costumeMark + 16;
            }, 20 * 8);
            waitTicks(s, 5);
            shot(s, "costume-" + id);
        }
        String worn = last;
        cmd(s, "clear @s");
        waitFor(s, "the armor gone", () -> Minecraft.getInstance().player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty(), 20 * 5);
        run(s, () -> {
            costumeMark = com.dominiontrademarketing.kingdomcore.look.WardrobeClient.costumeDrawn();
            lookArmorMark = com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn();
        });
        waitFor(s, "costume " + worn + " drawn with no armor under it", () ->
                com.dominiontrademarketing.kingdomcore.look.WardrobeClient.costumeDrawn() >= costumeMark + 16, 20 * 5);
        shot(s, "costume-" + worn + "-no-armor");
        cmd(s, "kingdom admin wardrobe show @s none");
        waitFor(s, "the costume off", () ->
                com.dominiontrademarketing.kingdomcore.look.WardrobeClient.of(Minecraft.getInstance().player) == null, 20 * 5);
        // armor back on, then hidden: nothing of it may be drawn
        String set = "";
        for (com.dominiontrademarketing.kingdomcore.gear.GearDefinition d : com.dominiontrademarketing.kingdomcore.gear.Gear.definitions()) {
            if (d.classId().equals("warrior") && d.tier() == 1) set = d.id();
        }
        cmd(s, "item replace entity @s armor.head with kingdom_core:" + set + "_helmet");
        cmd(s, "item replace entity @s armor.chest with kingdom_core:" + set + "_chestplate");
        cmd(s, "item replace entity @s armor.legs with kingdom_core:" + set + "_leggings");
        cmd(s, "item replace entity @s armor.feet with kingdom_core:" + set + "_boots");
        waitFor(s, "the armor back on", () -> !Minecraft.getInstance().player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty(), 20 * 5);
        cmd(s, "kingdom wardrobe toggle all");
        waitFor(s, "all four pieces hidden", () -> {
            com.dominiontrademarketing.kingdomcore.look.WardrobeClient.Look look =
                    com.dominiontrademarketing.kingdomcore.look.WardrobeClient.of(Minecraft.getInstance().player);
            return look != null && look.hidden() == 15 && KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.WARDROBE;
        }, 20 * 5);
        close(s);
        waitTicks(s, 5);
        run(s, () -> {
            hiddenMark = com.dominiontrademarketing.kingdomcore.look.WardrobeClient.hiddenSkipped();
            lookArmorMark = com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn();
        });
        waitFor(s, "hidden armor pieces skipped", () ->
                com.dominiontrademarketing.kingdomcore.look.WardrobeClient.hiddenSkipped() >= hiddenMark + 16, 20 * 5);
        check(s, () -> com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn() == lookArmorMark ? null
                : "hidden armor was still drawn (" + (com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn() - lookArmorMark) + " pieces)");
        shot(s, "armor-hidden");
        cmd(s, "kingdom wardrobe toggle none");
        waitFor(s, "all four pieces showing again", () ->
                com.dominiontrademarketing.kingdomcore.look.WardrobeClient.of(Minecraft.getInstance().player) == null
                        && KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.WARDROBE, 20 * 5);
        close(s);
        run(s, () -> lookArmorMark = com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn());
        waitFor(s, "the armor drawn again once shown", () ->
                com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn() >= lookArmorMark + 16, 20 * 5);
    }

    private static void gearLookbook(List<Step> s) {
        wardrobePage(s);
        // One tier from each armor look step (look/GearLooks: tiers 2-3, 4-5, 6-7 and 8-9 share a look).
        int[] tiers = {1, 2, 4, 6, 8, 10};
        check(s, () -> com.dominiontrademarketing.kingdomcore.look.GearLookClient.weaponModels() >= 40
                && com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorIcons() == 200 ? null
                : "gear looks: only " + com.dominiontrademarketing.kingdomcore.look.GearLookClient.weaponModels() + " weapons and "
                        + com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorIcons() + " armor icons use the look mods' models (want 40 and 200)");
        cmd(s, "clear @s");
        cmd(s, "gamemode creative"); // creative may wear any tier; the level and boss gates aren't what this shows
        cmd(s, "time set noon");
        // A stone floor up in the open sky: nothing behind the player for the third-person camera to bump into.
        run(s, () -> lookHome = Minecraft.getInstance().player.position());
        cmd(s, "execute at @s run fill ~-4 199 ~-4 ~4 199 ~4 minecraft:smooth_stone");
        cmd(s, "execute at @s run tp @s ~ 200 ~");
        waitFor(s, "standing on the lookbook floor", () -> Math.abs(Minecraft.getInstance().player.getY() - 200) < 0.5
                && Minecraft.getInstance().player.onGround(), 20 * 10);
        cmd(s, "gamerule sendCommandFeedback false");
        run(s, () -> {
            Minecraft.getInstance().player.setXRot(8);
            Minecraft.getInstance().options.hideGui = true;
            Minecraft.getInstance().gui.getChat().clearMessages(false);
        });
        for (String cls : new String[] {"warrior", "archer", "mage", "assassin", "bastion"}) {
            for (int tier : tiers) {
                com.dominiontrademarketing.kingdomcore.gear.GearDefinition def = null;
                for (com.dominiontrademarketing.kingdomcore.gear.GearDefinition d : com.dominiontrademarketing.kingdomcore.gear.Gear.definitions()) {
                    if (d.classId().equals(cls) && d.tier() == tier) def = d;
                }
                String name = "look-" + cls + "-t" + tier;
                if (def == null) {
                    run(s, () -> problem("lookbook: no tier " + tier + " set for the " + cls));
                    continue;
                }
                String set = def.id(), weapon = def.weapon().id();
                cmd(s, "clear @s");
                cmd(s, "item replace entity @s armor.head with kingdom_core:" + set + "_helmet");
                cmd(s, "item replace entity @s armor.chest with kingdom_core:" + set + "_chestplate");
                cmd(s, "item replace entity @s armor.legs with kingdom_core:" + set + "_leggings");
                cmd(s, "item replace entity @s armor.feet with kingdom_core:" + set + "_boots");
                cmd(s, "item replace entity @s hotbar.1 with kingdom_core:" + weapon);
                run(s, () -> {
                    Minecraft.getInstance().player.getInventory().selected = 0;
                    lookMark = com.dominiontrademarketing.kingdomcore.look.SheathedWeaponClient.drawn();
                    lookArmorMark = com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn();
                    Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                });
                waitFor(s, weapon + " showing put away on the " + cls + "'s back", () -> {
                    net.minecraft.world.item.ItemStack shown = com.dominiontrademarketing.kingdomcore.look.SheathedWeaponClient.shown(Minecraft.getInstance().player);
                    return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(shown.getItem()).getPath().equals(weapon)
                            && com.dominiontrademarketing.kingdomcore.look.SheathedWeaponClient.drawn() > lookMark;
                }, 20 * 5);
                check(s, () -> {
                    net.minecraft.world.entity.player.Player p = Minecraft.getInstance().player;
                    String worn = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem()).getPath();
                    return worn.equals(set + "_chestplate") ? null : "lookbook " + name + ": wearing " + worn + " on the chest, not " + set + "_chestplate";
                });
                // Four pieces a frame: a handful of frames of the 3D armor look, not the flat armor.
                waitFor(s, set + " drawn with its 3D armor look", () ->
                        com.dominiontrademarketing.kingdomcore.look.GearLookClient.armorDrawn() >= lookArmorMark + 16, 20 * 5);
                net.minecraft.resources.ResourceLocation weaponLook = com.dominiontrademarketing.kingdomcore.look.GearLooks.weapon(def);
                if (weaponLook != null) {
                    boolean dagger = def.weapon().type() == com.dominiontrademarketing.kingdomcore.gear.GearDefinition.WeaponType.DAGGER;
                    check(s, () -> {
                        net.minecraft.world.entity.player.Player p = Minecraft.getInstance().player;
                        net.minecraft.world.item.ItemStack held = p.getInventory().getItem(1);
                        net.minecraft.world.item.ItemStack lookStack = new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(weaponLook));
                        net.minecraft.client.renderer.entity.ItemRenderer items = Minecraft.getInstance().getItemRenderer();
                        if (lookStack.isEmpty() || items.getModel(held, p.level(), null, 0) != items.getModel(lookStack, p.level(), null, 0)) {
                            return "lookbook " + name + ": " + weapon + " isn't drawn with the model of " + weaponLook;
                        }
                        // Daggers are small on purpose; every other class weapon must be a big model in the hand.
                        return dagger || com.dominiontrademarketing.kingdomcore.look.GearLookClient.bigModel(held, p) != null ? null
                                : "lookbook " + name + ": " + weapon + " has no big in-hand model";
                    });
                }
                waitTicks(s, 5);
                shot(s, name + "-back");
                run(s, () -> {
                    Minecraft.getInstance().player.getInventory().selected = 1;
                    Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                });
                waitFor(s, weapon + " leaving the back once it is in the hand", () ->
                        com.dominiontrademarketing.kingdomcore.look.SheathedWeaponClient.shown(Minecraft.getInstance().player).isEmpty(), 20 * 5);
                waitTicks(s, 5);
                shot(s, name + "-front");
            }
        }
        costumeLookbook(s);
        run(s, () -> {
            Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            Minecraft.getInstance().options.hideGui = false;
        });
        cmd(s, "gamerule sendCommandFeedback true");
        cmd(s, "clear @s");
        cmd(s, "execute at @s run fill ~-4 199 ~-4 ~4 199 ~4 minecraft:air");
        run(s, () -> Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f", lookHome.x, lookHome.y, lookHome.z)));
        waitFor(s, "back from the lookbook floor", () -> Minecraft.getInstance().player.position().distanceTo(lookHome) < 2, 20 * 10);
        cmd(s, "gamemode survival");
    }

    private static int lookMark;
    private static net.minecraft.world.phys.Vec3 lookHome = net.minecraft.world.phys.Vec3.ZERO;

    /**
     * Combat as a player meets it: Better Combat is loaded, tapping Left Alt dodges (the player moves), hitting a
     * practice dummy pops damage numbers, and a sneaking swing is a heavy one.
     */
    private static void combat(List<Step> s) {
        check(s, () -> net.neoforged.fml.ModList.get().isLoaded("bettercombat") && net.neoforged.fml.ModList.get().isLoaded("playeranimator")
                ? null : "Better Combat or Player Animator isn't loaded on the client");
        cmd(s, "clear @s");
        cmd(s, "time set noon");
        // an open stone pad high above, so no wall stops the dodge (a wall zeroes the speed) and nothing else is in reach
        final double[] home = new double[3];
        run(s, () -> {
            var p = Minecraft.getInstance().player;
            home[0] = p.getX();
            home[1] = p.getY();
            home[2] = p.getZ();
        });
        cmd(s, "fill ~-8 180 ~-8 ~8 180 ~8 minecraft:stone");
        cmd(s, "fill ~-8 181 ~-8 ~8 186 ~8 minecraft:air");
        cmd(s, "tp @s ~ 181 ~ facing ~ 181 ~10");
        waitTicks(s, 20);
        cmd(s, "give @s kingdom_core:levy_longsword");
        waitTicks(s, 10);
        run(s, () -> {
            Minecraft.getInstance().player.getInventory().selected = 0;
            Minecraft.getInstance().player.setXRot(5);
        });
        // dodge: a short tap of the dodge key throws the player backwards across the pad
        final double[] fastest = new double[1];
        final net.minecraft.world.phys.Vec3[] dodgeFrom = new net.minecraft.world.phys.Vec3[1];
        run(s, () -> {
            fastest[0] = 0;
            dodgeFrom[0] = Minecraft.getInstance().player.position();
            KeyMapping k = key("key.kingdom_core.dodge");
            if (k == null) problem("no dodge key");
            else k.setDown(true);
        });
        final int[] sentBefore = new int[1];
        run(s, () -> sentBefore[0] = KingdomClient.dodgesSent);
        waitTicks(s, 2);
        run(s, () -> {
            KeyMapping k = key("key.kingdom_core.dodge");
            note("dodge key held: down=" + (k != null && k.isDown()) + " key=" + (k == null ? "-" : k.getKey().getName()));
            if (k != null) k.setDown(false);
        });
        s.add((mc, t) -> {
            var v = mc.player.getDeltaMovement();
            fastest[0] = Math.max(fastest[0], Math.hypot(v.x, v.z));
            return t >= 15;
        });
        check(s, () -> {
            note("dodge top speed " + String.format(Locale.ROOT, "%.2f", fastest[0]) + " blocks/tick, taps sent "
                    + (KingdomClient.dodgesSent - sentBefore[0]) + ", on ground " + Minecraft.getInstance().player.onGround()
                    + ", riding " + Minecraft.getInstance().player.isPassenger());
            return fastest[0] >= 0.4 ? null : "tapping the dodge key didn't throw the player (top speed " + fastest[0] + ")";
        });
        // smooth glide: the player's own game runs the dash, easing out tick by tick, and it covers a real distance
        check(s, () -> {
            var p = Minecraft.getInstance().player;
            double moved = Math.hypot(p.getX() - dodgeFrom[0].x, p.getZ() - dodgeFrom[0].z);
            var sp = DashClient.speeds;
            note("dodge glide: " + String.format(Locale.ROOT, "%.2f", moved) + " blocks, speeds " + sp.stream()
                    .map(v -> String.format(Locale.ROOT, "%.2f", v)).toList());
            if (sp.size() < com.dominiontrademarketing.kingdomcore.combat.Dodge.TICKS) return "the dodge glide ran " + sp.size() + " ticks, not "
                    + com.dominiontrademarketing.kingdomcore.combat.Dodge.TICKS;
            for (int i = 1; i < sp.size(); i++) if (sp.get(i) > sp.get(i - 1) + 1.0E-6) return "the dodge glide sped up again at tick " + i + " " + sp;
            return moved >= 3 && moved <= 7 ? null : "the dodge moved " + moved + " blocks (want 3 to 7)";
        });
        // hits on a practice dummy: damage numbers, then a sneaking heavy swing
        cmd(s, "summon minecraft:husk ^ ^ ^2 {NoAI:1b,PersistenceRequired:1b,Tags:[\"pt_dummy\"],Health:1000f,attributes:[{id:\"minecraft:generic.max_health\",base:1000}]}");
        waitTicks(s, 30);
        for (int i = 0; i < 3; i++) {
            run(s, PlaytestClient::attackDummy);
            waitTicks(s, i == 0 ? 3 : 25);
            if (i == 0) shot(s, "combat-damage-number");
        }
        check(s, () -> CombatFxClient.shown() > 0 ? null : "no damage numbers after hitting the dummy (chat: " + chatSince() + ")");
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(true));
        waitTicks(s, 25);
        run(s, () -> {
            heavyMark = CombatFxClient.heavyShown();
            attackDummy();
        });
        waitTicks(s, 4);
        shot(s, "combat-heavy-hit");
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(false));
        check(s, () -> CombatFxClient.heavyShown() > heavyMark ? null : "a sneaking full swing wasn't a heavy attack");
        cmd(s, "kill @e[tag=pt_dummy]");
        rangedFeel(s, home);
        cameraFeel(s, home);
        cmd(s, "clear @s");
        later(s, x -> cmd(x, String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f", home[0], home[1], home[2])));
        // out of combat again before the next section (boss gates refuse players in combat)
        waitTicks(s, (int) com.dominiontrademarketing.kingdomcore.rules.CombatTimer.COMBAT_TICKS + 30);
    }

    private static int heavyMark = 0;

    /**
     * Archer and Mage feel (RangedFeel, person 2026-12-18 "easy to get rushed ... clunky to aim"): an Archer walks at 60%
     * speed while drawing, an arrow aimed 4 degrees off a dummy 12 blocks out still hits it (aim help), and a
     * Mage's 4th staff bolt bursts onto a second dummy next to the target. On the stone pad {@link #combat} built.
     */
    private static void rangedFeel(List<Step> s, double[] home) {
        final String[] classBefore = new String[1];
        run(s, () -> classBefore[0] = ClientState.classId());
        cmd(s, "kingdom admin class archer");
        waitFor(s, "class archer to be chosen", () -> "archer".equals(ClientState.classId()), 100);
        cmd(s, "clear @s");
        cmd(s, "give @s kingdom_core:fletcher_shortbow");
        waitTicks(s, 10);
        later(s, x -> cmd(x, String.format(Locale.ROOT, "tp @s %.1f 181 %.1f 0 0", home[0], home[2])));
        waitTicks(s, 10);
        // walk forward while drawing. Delta movement is read after ground friction (x0.546), so plain walking reads
        // about 0.118, vanilla drawing (20%) about 0.024 and an Archer's 60% about 0.071.
        final double[] walk = new double[2];
        run(s, () -> {
            Minecraft.getInstance().player.getInventory().selected = 0;
            walk[0] = 0;
            walk[1] = 0;
            Minecraft.getInstance().options.keyUse.setDown(true);
            Minecraft.getInstance().options.keyUp.setDown(true);
        });
        s.add((mc, t) -> {
            if (t >= 6 && mc.player.isUsingItem()) {
                var v = mc.player.getDeltaMovement();
                walk[0] += Math.hypot(v.x, v.z);
                walk[1]++;
            }
            return t >= 20;
        });
        run(s, () -> {
            Minecraft.getInstance().options.keyUp.setDown(false);
            Minecraft.getInstance().options.keyUse.setDown(false);
        });
        check(s, () -> {
            double avg = walk[1] == 0 ? 0 : walk[0] / walk[1];
            note("archer speed while drawing " + String.format(Locale.ROOT, "%.3f", avg) + " blocks/tick over " + (int) walk[1] + " ticks");
            return walk[1] == 0 ? "the bow wasn't drawn while walking" : avg >= 0.05 ? null : "archer still crawls while drawing (" + avg + ")";
        });
        // aim help: a dummy 12 blocks ahead, the shot aimed 4 degrees to the side
        later(s, x -> {
            cmd(x, String.format(Locale.ROOT, "tp @s %.1f 181 %.1f 0 0", home[0], home[2]));
            cmd(x, String.format(Locale.ROOT, "summon minecraft:husk %.1f 181 %.1f {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,Tags:[\"pt_dummy\"],"
                    + "Health:1000f,attributes:[{id:\"minecraft:generic.max_health\",base:1000}]}", home[0], home[2] + 12));
        });
        waitTicks(s, 30);
        run(s, () -> {
            Minecraft.getInstance().player.setYRot(4);
            Minecraft.getInstance().player.setXRot(3);
            Minecraft.getInstance().options.keyUse.setDown(true);
        });
        final int[] autoBefore = new int[1];
        run(s, () -> autoBefore[0] = RangedFeelClient.autoShots);
        waitTicks(s, 8);
        shot(s, "combat-archer-fast-draw");
        // hold to fire: 45 ticks of holding is 4 shots at 11 ticks each; one arrow alone shows the aim help
        waitTicks(s, 37);
        run(s, () -> Minecraft.getInstance().options.keyUse.setDown(false));
        waitTicks(s, 25);
        shot(s, "combat-archer-aim-help");
        check(s, () -> {
            int fired = RangedFeelClient.autoShots - autoBefore[0];
            note("archer shots from holding the button 45 ticks: " + fired);
            return fired >= 3 ? null : "holding the bow button only fired " + fired + " shots in 45 ticks";
        });
        check(s, () -> {
            Entity d = dummyAt(home[0], home[2] + 12);
            if (d == null) return "no dummy for the aim-help shot";
            float hp = ((net.minecraft.world.entity.LivingEntity) d).getHealth();
            note("aim-help dummy health " + hp);
            return hp < 1000f ? null : "an arrow 4 degrees off didn't curve onto the dummy";
        });
        // quick shot: a 2-tick tap looses a full arrow at once, and it lands
        final float[] tapBefore = new float[1];
        waitTicks(s, 15);
        run(s, () -> {
            Entity d = dummyAt(home[0], home[2] + 12);
            tapBefore[0] = d == null ? 0 : ((net.minecraft.world.entity.LivingEntity) d).getHealth();
            Minecraft.getInstance().options.keyUse.setDown(true);
        });
        waitTicks(s, 2);
        run(s, () -> Minecraft.getInstance().options.keyUse.setDown(false));
        waitTicks(s, 20);
        check(s, () -> {
            Entity d = dummyAt(home[0], home[2] + 12);
            float hp = d == null ? tapBefore[0] : ((net.minecraft.world.entity.LivingEntity) d).getHealth();
            note("quick-shot tap: dummy " + tapBefore[0] + " -> " + hp);
            return hp < tapBefore[0] ? null : "a quick tap of the bow button didn't shoot an arrow that hit";
        });
        cmd(s, "kill @e[tag=pt_dummy]");
        cmd(s, "kill @e[type=minecraft:arrow]");
        // Mage: four bolts at one dummy; the 4th bursts onto a second dummy beside it
        cmd(s, "kingdom admin class mage");
        waitFor(s, "class mage to be chosen", () -> "mage".equals(ClientState.classId()), 100);
        cmd(s, "clear @s");
        cmd(s, "give @s kingdom_core:hedge_wand");
        later(s, x -> {
            cmd(x, String.format(Locale.ROOT, "tp @s %.1f 181 %.1f 0 0", home[0], home[2]));
            String nbt = "{NoAI:1b,NoGravity:1b,PersistenceRequired:1b,Tags:[\"%s\"],Health:1000f,attributes:[{id:\"minecraft:generic.max_health\",base:1000}]}";
            cmd(x, String.format(Locale.ROOT, "summon minecraft:husk %.1f 181 %.1f " + nbt, home[0], home[2] + 6, "pt_dummy"));
            cmd(x, String.format(Locale.ROOT, "summon minecraft:husk %.1f 181 %.1f " + nbt, home[0] + 1.5, home[2] + 6, "pt_side"));
        });
        waitTicks(s, 30);
        run(s, () -> {
            Minecraft.getInstance().player.getInventory().selected = 0;
            // 5 degrees to the side: the bolt's aim help still finds the dummy
            Minecraft.getInstance().player.setYRot(5);
            Minecraft.getInstance().player.setXRot(6);
        });
        for (int i = 0; i < 4; i++) {
            run(s, () -> Minecraft.getInstance().gameMode.useItem(Minecraft.getInstance().player, net.minecraft.world.InteractionHand.MAIN_HAND));
            waitTicks(s, 20);
        }
        shot(s, "combat-mage-arcane-burst");
        check(s, () -> {
            Entity main = dummyAt(home[0], home[2] + 6), side = dummyAt(home[0] + 1.5, home[2] + 6);
            if (main == null || side == null) return "mage dummies missing";
            float hm = ((net.minecraft.world.entity.LivingEntity) main).getHealth(), hs = ((net.minecraft.world.entity.LivingEntity) side).getHealth();
            note("mage bolts: target " + hm + ", beside it " + hs);
            if (hm >= 1000f) return "staff bolts aimed 5 degrees off didn't hit the dummy (aim help)";
            return hs < 1000f ? null : "the 4th bolt didn't burst onto the dummy beside the target";
        });
        cmd(s, "kill @e[tag=pt_dummy]");
        cmd(s, "kill @e[tag=pt_side]");
        later(s, x -> {
            if (classBefore[0] != null && !classBefore[0].isEmpty()) cmd(x, "kingdom admin class " + classBefore[0]);
        });
    }

    /**
     * Third person you can play in, first person that feels alive (person 2026-12-19). Over-the-shoulder F5 view: the
     * camera sits behind and to the right, the crosshair is drawn on what the aim ray really hits (a dummy 2.5 blocks
     * out, inside the 3-block reach), U swaps shoulders, a wall right behind pulls the camera in without showing the inside of a block, and a
     * hit lands in third person. First person: strafing tilts the view. On the stone pad {@link #combat} built.
     */
    private static void cameraFeel(List<Step> s, double[] home) {
        cmd(s, "clear @s");
        cmd(s, "give @s kingdom_core:levy_longsword");
        later(s, x -> {
            cmd(x, String.format(Locale.ROOT, "tp @s %.1f 181 %.1f 0 0", home[0], home[2]));
            cmd(x, String.format(Locale.ROOT, "summon minecraft:husk %.1f 181 %.1f {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,Tags:[\"pt_dummy\"],"
                    + "Health:1000f,attributes:[{id:\"minecraft:generic.max_health\",base:1000}]}", home[0], home[2] + 2.5));
        });
        waitTicks(s, 30);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.player.getInventory().selected = 0;
            mc.player.setYRot(0);
            mc.player.setXRot(8);
            while (ShoulderCam.shoulder() != 1) ShoulderCam.cycle();
            ShoulderCam.enabled = false;
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
        });
        waitTicks(s, 20);
        shot(s, "camera-before-vanilla-f5");
        run(s, () -> ShoulderCam.enabled = true);
        waitTicks(s, 30);
        shot(s, "camera-third-person-shoulder");
        check(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            Entity d = dummyAt(home[0], home[2] + 2.5);
            note(String.format(Locale.ROOT, "shoulder cam: %.2f blocks from the eyes, %.2f to the right; crosshair at %.0f,%.0f of %dx%d (%d frames), on enemy %s, aim hits %s",
                    ShoulderCam.lastDistance, ShoulderCam.lastRight, ShoulderCam.crossX, ShoulderCam.crossY,
                    mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(), ShoulderCam.crosshairFrames,
                    ShoulderCam.crosshairOnEnemy, mc.hitResult == null ? "-" : mc.hitResult.getType()));
            List<String> bad = new ArrayList<>();
            if (ShoulderCam.lastDistance < 2.5 || ShoulderCam.lastDistance > 4.5) bad.add("camera isn't 2.5 to 4.5 blocks behind (" + ShoulderCam.lastDistance + ")");
            if (ShoulderCam.lastRight < 0.4) bad.add("camera isn't over the right shoulder (" + ShoulderCam.lastRight + " to the right)");
            if (ShoulderCam.crosshairFrames == 0) bad.add("no crosshair drawn in third person");
            if (d == null) bad.add("no dummy");
            else {
                float[] p = WorldToScreen.project(d.getBoundingBox().getCenter(), mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
                if (p == null) bad.add("dummy not on screen");
                else {
                    double off = Math.hypot(p[0] - ShoulderCam.crossX, p[1] - ShoulderCam.crossY);
                    note(String.format(Locale.ROOT, "dummy center on screen %.0f,%.0f: %.0f GUI px from the crosshair", p[0], p[1], off));
                    if (!(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult eh) || eh.getEntity() != d) bad.add("the aim ray doesn't hit the dummy straight ahead");
                    else if (off > 40) bad.add("third-person crosshair is " + Math.round(off) + " GUI px off the dummy the aim ray hits");
                    if (!ShoulderCam.crosshairOnEnemy) bad.add("crosshair didn't show it's on an enemy");
                }
            }
            return bad.isEmpty() ? null : String.join("; ", bad);
        });
        // a hit lands in third person
        run(s, () -> heavyMark = CombatFxClient.shown());
        run(s, PlaytestClient::attackDummy);
        waitTicks(s, 4);
        shot(s, "camera-third-person-hit");
        check(s, () -> CombatFxClient.shown() > heavyMark ? null : "hitting the dummy in third person showed no damage number");
        // U: left shoulder
        run(s, () -> {
            KeyMapping k = key("key.kingdom_core.shoulder");
            if (k == null) problem("no shoulder key");
            else KeyMapping.click(k.getKey());
        });
        waitTicks(s, 30);
        shot(s, "camera-left-shoulder");
        check(s, () -> ShoulderCam.shoulder() == -1 && ShoulderCam.lastRight < -0.4 ? null
                : "the shoulder key didn't move the camera to the left shoulder (shoulder " + ShoulderCam.shoulder() + ", " + ShoulderCam.lastRight + " to the right)");
        run(s, () -> {
            while (ShoulderCam.shoulder() != 1) ShoulderCam.cycle();
        });
        // a wall right behind: the camera comes in and never ends up inside the stone
        later(s, x -> {
            cmd(x, String.format(Locale.ROOT, "fill %d 181 %d %d 186 %d minecraft:stone", (int) Math.floor(home[0]) - 3, (int) Math.floor(home[2]) - 3,
                    (int) Math.floor(home[0]) + 3, (int) Math.floor(home[2]) - 3));
            cmd(x, String.format(Locale.ROOT, "tp @s %.1f 181 %.1f 0 0", home[0], home[2]));
        });
        waitTicks(s, 5);
        run(s, () -> {
            Minecraft.getInstance().player.setYRot(0);
            Minecraft.getInstance().player.setXRot(0);
        });
        waitTicks(s, 25);
        shot(s, "camera-wall-behind");
        check(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            var cam = mc.gameRenderer.getMainCamera().getPosition();
            var state = mc.level.getBlockState(net.minecraft.core.BlockPos.containing(cam));
            var eye = mc.player.getEyePosition(1f);
            var clip = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, cam, net.minecraft.world.level.ClipContext.Block.VISUAL,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
            note(String.format(Locale.ROOT, "wall behind: camera %.2f blocks from the eyes (pitch %.1f), in %s, line of sight %s", ShoulderCam.lastDistance,
                    mc.player.getXRot(), state.getBlock(), clip.getType()));
            if (state.isSolidRender(mc.level, net.minecraft.core.BlockPos.containing(cam))) return "camera ended up inside the wall";
            if (clip.getType() != net.minecraft.world.phys.HitResult.Type.MISS) return "camera is behind the wall (a block between it and the player)";
            return ShoulderCam.lastDistance > 2.95 ? "the wall behind didn't pull the camera in (" + ShoulderCam.lastDistance + " blocks)" : null;
        });
        later(s, x -> cmd(x, String.format(Locale.ROOT, "fill %d 181 %d %d 186 %d minecraft:air", (int) Math.floor(home[0]) - 3, (int) Math.floor(home[2]) - 3,
                (int) Math.floor(home[0]) + 3, (int) Math.floor(home[2]) - 3)));
        // first person: strafing right tilts the view
        final float[] most = new float[1];
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            mc.player.setYRot(90);
            most[0] = 0;
            mc.options.keyRight.setDown(true);
        });
        final double[] start = new double[2];
        run(s, () -> {
            start[0] = Minecraft.getInstance().player.getX();
            start[1] = Minecraft.getInstance().player.getZ();
        });
        waitTicks(s, 4); // the turn to face west settles first, so only the strafe tilts the view
        run(s, () -> most[0] = 0);
        s.add((mc, t) -> {
            mc.options.keyRight.setDown(true);
            most[0] = Math.max(most[0], Math.abs(CameraFeel.lastRoll));
            return t >= 14;
        });
        shot(s, "camera-first-person-strafe");
        run(s, () -> Minecraft.getInstance().options.keyRight.setDown(false));
        check(s, () -> {
            var pl = Minecraft.getInstance().player;
            double moved = Math.hypot(pl.getX() - start[0], pl.getZ() - start[1]);
            note(String.format(Locale.ROOT, "first person strafe tilt: %.2f degrees at most, view bobbing %s, strafed %.2f blocks", most[0],
                    Minecraft.getInstance().options.bobView().get(), moved));
            if (moved < 0.5) return "the strafe step didn't move the player (" + moved + " blocks)";
            if (!Minecraft.getInstance().options.bobView().get()) return null;
            return most[0] >= 0.8f ? null : "strafing didn't tilt the first-person view (" + most[0] + " degrees)";
        });
        cmd(s, "kill @e[tag=pt_dummy]");
    }

    /** The husk standing within half a block of x, z (entity tags don't reach the client). */
    @Nullable
    private static Entity dummyAt(double x, double z) {
        for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
            if (e.getType() == net.minecraft.world.entity.EntityType.HUSK && Math.hypot(e.getX() - x, e.getZ() - z) < 0.5) return e;
        }
        return null;
    }

    @Nullable
    private static KeyMapping key(String name) {
        for (KeyMapping k : Minecraft.getInstance().options.keyMappings) if (k.getName().equals(name)) return k;
        return null;
    }

    /** Swings at the nearest practice dummy the way a click does. */
    private static void attackDummy() {
        Minecraft mc = Minecraft.getInstance();
        Entity dummy = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.getTags().contains("pt_dummy") || e.getType() == net.minecraft.world.entity.EntityType.HUSK && e.distanceTo(mc.player) < 5) {
                dummy = e;
                break;
            }
        }
        if (dummy == null) {
            problem("no practice dummy to hit");
            return;
        }
        mc.gameMode.attack(mc.player, dummy);
        mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    /**
     * Party and clan mates (person 2026-12-18: "see your party and clan mates easier on the map and from first
     * person"). The play test has one real player, so made-up mates stand in (op command kingdom admin mates demo):
     * Ash (party) is an armor stand behind a wall, Freya (clan) an armor stand in the open 32 blocks off, Rowan
     * (party) is 400 blocks away with no entity. Also enemies on the minimap: a bandit at your height shows, one
     * 12 blocks up doesn't. And the level rank in the player list name.
     */
    private static void mates(List<Step> s) {
        int[] w = wild();
        int x = w[0], y = w[1], z = w[2];
        tp(s, x + 0.5, y, z + 0.5, x + 0.5, y + 1.5, z - 20);
        int x1 = x - 14, x2 = x + 20, z1 = z - 32, z2 = z + 2;
        cmd(s, "forceload add " + x1 + " " + z1 + " " + x2 + " " + z2);
        waitTicks(s, 60);
        fillYard(s, x1, x2, y - 1, z1, z2, 1);
        cmd(s, "fill " + (x - 2) + " " + y + " " + (z - 6) + " " + (x + 2) + " " + (y + 3) + " " + (z - 6) + " minecraft:stone_bricks");
        // armor stands with known ids stand in for the mates' bodies
        cmd(s, "summon minecraft:armor_stand " + x + " " + y + " " + (z - 10) + " {UUID:[I;1,2,3,4],NoGravity:1b,Tags:[\"pt_mate\"]}");
        cmd(s, "summon minecraft:armor_stand " + (x + 16) + " " + y + " " + (z - 28) + " {UUID:[I;1,2,3,5],NoGravity:1b,Tags:[\"pt_mate\"]}");
        cmd(s, "kingdom admin mates demo party Ash " + x + " " + y + " " + (z - 10) + " 00000001-0000-0002-0000-000300000004");
        cmd(s, "kingdom admin mates demo clan Freya " + (x + 16) + " " + y + " " + (z - 28) + " 00000001-0000-0002-0000-000300000005");
        cmd(s, "kingdom admin mates demo party Rowan " + (x + 300) + " " + y + " " + (z + 300));
        cmd(s, "summon kingdom_core:road_bandit " + (x + 6) + " " + y + " " + (z - 12) + " {NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Tags:[\"pt_mate\",\"pt_bandit\"]}");
        cmd(s, "summon kingdom_core:road_bandit " + (x - 6) + " " + (y + 12) + " " + (z - 12) + " {NoAI:1b,NoGravity:1b,Invulnerable:1b,PersistenceRequired:1b,Tags:[\"pt_mate\"]}");
        waitTicks(s, 60);
        // the stand 32 blocks off can reach the client a moment later than the rest (main run 2026-12-18: 1 outlined
        // at the 3 second mark, 2 in the runs before and after), so wait for both bodies instead of a fixed pause
        waitFor(s, "both nearby mates' bodies to reach the client",
                () -> MatesClient.counts()[1] >= 2, 200);
        check(s, () -> {
            int[] c = MatesClient.counts();
            int[] m = com.dominiontrademarketing.kingdomcore.client.map.MapMates.counts();
            note("mates: " + c[0] + ", outlined " + c[1] + ", head markers " + c[2] + " (" + c[3] + " at the screen edge); minimap mates "
                    + m[1] + ", minimap enemies " + m[2] + " (" + m[3] + " left off for height)");
            List<String> bad = new ArrayList<>();
            if (c[0] != 3) bad.add("expected 3 mates from the server, got " + c[0]);
            if (c[1] < 2) bad.add("Ash (behind the wall) and Freya (32 blocks) should both be outlined, " + c[1] + " are");
            if (c[2] < 2) bad.add("expected head markers for Freya and Rowan at least, got " + c[2]);
            if (c[3] < 1) bad.add("Rowan (off screen) should have an edge marker");
            if (MatesClient.icon(java.util.UUID.fromString("00000001-0000-0002-0000-000300000004")) == null) bad.add("no party icon for Ash");
            if (m[1] == 0) bad.add("no mates on the minimap");
            if (m[2] < 1) bad.add("the bandit at your height isn't on the minimap");
            if (m[3] < 1) bad.add("the bandit 12 blocks up wasn't left off the minimap");
            var info = Minecraft.getInstance().getConnection().getPlayerInfo(Minecraft.getInstance().player.getUUID());
            String tab = info == null || info.getTabListDisplayName() == null ? "" : info.getTabListDisplayName().getString();
            note("player list name: " + tab);
            if (!tab.matches("Lv \\d+ \\[[A-Za-z ]+\\] .*")) bad.add("player list name isn't 'Lv N [Rank] Name': '" + tab + "'");
            return bad.isEmpty() ? null : String.join("; ", bad);
        });
        shot(s, "mates-first-person");
        // look at the bandit: its name and health show over its head (Neat-style target plate)
        // turn the client's own view onto the bandit's chest, from the eyes (the tp command's "facing" aims from
        // the feet for players, which looked over its head)
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, new net.minecraft.world.phys.Vec3(x + 6.5, y + 1.0, z - 11.5));
        });
        waitFor(s, "the bandit's name plate", () -> !TargetPlate.lastName().isEmpty(), 60);
        check(s, () -> {
            String name = TargetPlate.lastName();
            var picked = TargetPlate.pick(Minecraft.getInstance());
            note("target plate: '" + name + "', under the crosshair: " + (picked == null ? "nothing" : picked.getName().getString())
                    + ", target: " + TargetPlate.targetName() + ", look " + Minecraft.getInstance().player.getYRot() + "/" + Minecraft.getInstance().player.getXRot());
            if (name.isEmpty()) return "no name plate over the bandit you're looking at";
            // the plate is HUD art: the whole name fits inside it, and it's on screen
            Minecraft mc = Minecraft.getInstance();
            int[] p = TargetPlate.lastPlate();
            note("plate at " + p[0] + "," + p[1] + " size " + p[2] + "x" + p[3] + " (" + p[7] + "%) on " + p[4] + "x" + p[5] + ", shaders: " + shadersInUse());
            if (p[6] < mc.font.width(name) + 10) return "the plate (" + p[6] + " px) is narrower than the name '" + name + "'";
            // it shrinks with distance, never below half, on whole screen pixels
            double g = mc.getWindow().getGuiScale();
            for (double d : new double[] {4, 8, 12, 20, 40}) {
                float sc = TargetPlate.scale(d, g);
                float px = sc * (float) g;
                if (px > 2.0001f || (px < 0.9999f && sc < 1f) || Math.abs(px - Math.round(px)) > 1e-4) return "plate size " + sc + " at " + d + " blocks (GUI scale " + g + ")";
            }
            if (g >= 2 && TargetPlate.scale(40, g) >= TargetPlate.scale(4, g)) return "the plate doesn't shrink with distance";
            if (p[0] < 0 || p[1] < 0 || p[0] + p[2] > p[4] || p[1] + p[3] > p[5]) return "the plate is off screen";
            // the red outline: every enemy near you, through walls, red (not the white of a teamless Glowing effect)
            List<String> bad = new ArrayList<>();
            var bandits = mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, mc.player.getBoundingBox().inflate(32),
                    e -> e instanceof net.minecraft.world.entity.monster.Enemy);
            note("enemies outlined: " + EnemyOutline.count() + " of " + bandits.size() + " near");
            if (bandits.isEmpty()) bad.add("no enemies near to outline");
            for (var b : bandits) {
                if (!mc.shouldEntityAppearGlowing(b)) bad.add(b.getName().getString() + " has no outline");
                if (b.getTeamColor() != EnemyOutline.RED) bad.add(b.getName().getString() + " outline colour is " + Integer.toHexString(b.getTeamColor()) + ", not red");
            }
            return bad.isEmpty() ? null : String.join("; ", bad);
        });
        shot(s, "enemy-name-plate");
        // the outline really is drawn in red on screen (also under a shader pack): red pixels around the bandit with
        // the outline on, minus the same with it off (its own red scarf counts in both)
        int[] redPixels = new int[2];
        run(s, () -> redPixels[0] = redAroundTarget());
        run(s, () -> EnemyOutline.setEnabled(false));
        waitTicks(s, 6);
        run(s, () -> redPixels[1] = redAroundTarget());
        run(s, () -> EnemyOutline.setEnabled(true));
        check(s, () -> {
            note("red pixels around the bandit: outline on " + redPixels[0] + ", off " + redPixels[1] + " (shaders: " + shadersInUse() + ")");
            return redPixels[0] - redPixels[1] < 40 ? "no red outline on screen around the bandit (on " + redPixels[0] + ", off " + redPixels[1] + ")" : null;
        });
        cmd(s, "tp @s ~ ~ ~ facing " + (x + 300) + " " + y + " " + (z + 300));
        waitTicks(s, 20);
        check(s, () -> {
            int[] c = MatesClient.counts();
            note("facing Rowan: head markers " + c[2] + ", at the edge " + c[3] + ", with a name " + c[4]);
            if (c[2] - c[3] < 1) return "Rowan's marker should be on screen when facing him";
            return c[4] < 1 ? "aiming at Rowan's marker should show his name and distance" : null;
        });
        shot(s, "mates-far-marker");
        openXaeroMap(s);
        waitTicks(s, 40);
        check(s, () -> {
            int on = com.dominiontrademarketing.kingdomcore.client.map.MapMates.counts()[0];
            note("mates on the world map: " + on);
            return on < 2 ? "Ash and Freya should be on the world map, " + on + " are" : null;
        });
        shot(s, "mates-world-map");
        close(s);
        cmd(s, "kingdom admin mates clear");
        cmd(s, "kill @e[tag=pt_mate]");
        cmd(s, "fill " + (x - 2) + " " + y + " " + (z - 6) + " " + (x + 2) + " " + (y + 3) + " " + (z - 6) + " minecraft:air");
        cmd(s, "forceload remove " + x1 + " " + z1 + " " + x2 + " " + z2);
        waitTicks(s, 20);
        check(s, () -> MatesClient.counts()[0] == 0 ? null : "made-up mates still listed after clearing");
    }

    private static void enemies(List<Step> s) {
        int[] w = wild();
        tp(s, w[0] + 0.5, w[1] + 1, w[2] + 0.5, w[0], w[1] + 1, w[2] - 12);
        List<String> ids = new ArrayList<>();
        for (EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (!key.getNamespace().equals(KingdomCore.MODID) || type.getCategory() == MobCategory.MISC) continue;
            if (RareBosses.BOSSES.stream().anyMatch(b -> b.type().get() == type)) continue;
            if (key.getPath().endsWith("_mirror")) continue; // the Countess's mirror copies only live next to her
            ids.add(key.toString());
        }
        note("summoning " + ids.size() + " enemy types: " + ids);
        // a flat, open stone yard in front, so nobody spawns inside a hill. The yard is force-loaded first and the
        // fill is retried, because /fill refuses unloaded chunks ("That position is not loaded") and big slimes then
        // suffocate in the hillside.
        int depth = 10 + 5 * ((ids.size() - 1) / 7) + 4;
        int x1 = w[0] - 12, x2 = w[0] + 12, z1 = w[2] - depth, z2 = w[2] - 3;
        cmd(s, "forceload add " + x1 + " " + z1 + " " + x2 + " " + z2);
        waitTicks(s, 60);
        // the wild spot's y is the first air block above the ground, so the floor goes one below it
        fillYard(s, x1, x2, w[1] - 1, z1, z2, 1);
        // A chunk can take blocks well before it holds entities the game can see: 2026-12-18 on main, 8 of 37
        // enemies summoned into the two far-west chunks were "Summoned" and then on nobody's list (not the
        // client's, not /kill's), because those chunks were still loading their neighbours. Wait until every
        // corner of the yard is fully loaded (entity ticking) before summoning.
        yardLoaded(s, x1, x2, w[1], z1, z2, 1);
        for (int i = 0; i < ids.size(); i++) {
            int col = i % 7, row = i / 7;
            cmd(s, "summon " + ids.get(i) + " " + (w[0] + col * 3 - 9) + " " + w[1] + " " + (w[2] - 8 - row * 5)
                    // Invulnerable: a 1-health Ilvrae shade breaks on any hit (by design), and once broke before the check.
                    + " {NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Tags:[\"pt_enemy\"],Rotation:[0f,0f]}");
        }
        waitTicks(s, 60);
        shot(s, "enemies-day");
        cmd(s, "time set midnight");
        waitTicks(s, 60);
        shot(s, "enemies-night");
        check(s, () -> {
            Map<String, Integer> seen = new java.util.TreeMap<>();
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                if (ids.contains(id)) seen.merge(id, 1, Integer::sum);
            }
            List<String> missing = new ArrayList<>(ids);
            missing.removeAll(seen.keySet());
            note("enemies on screen: " + seen.size() + "/" + ids.size());
            // enemies carry their own weapons, not vanilla stand-ins
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
                if (!(e instanceof net.minecraft.world.entity.LivingEntity l)) continue;
                String held = BuiltInRegistries.ITEM.getKey(l.getMainHandItem().getItem()).getPath();
                if (id.equals("duskblade") && !held.equals("duskblade_dagger")) problem("the Duskblade holds " + held + ", not its daggers");
                if (id.equals("greenwood_warden") && !held.equals("warden_glaive")) problem("the Greenwood Warden holds " + held + ", not its glaive");
            }
            return missing.isEmpty() ? null : "these enemies never showed up: " + missing + " (chat: " + chatSince() + ")";
        });
        cmd(s, "kill @e[tag=pt_enemy]");
        // slimes split when they die, and the small ones aren't tagged; clear everything but players around the yard
        cmd(s, "kill @e[type=!minecraft:player,distance=..64]");
        cmd(s, "time set noon");
        lookbook(s, w, ids);
        bossLookbook(s, w);
        cmd(s, "forceload remove " + x1 + " " + z1 + " " + x2 + " " + z2);
    }

    /** One close-up per enemy type (look-<id>.png), so art changes can be judged from real game pictures.
     * HUD and chat hidden, camera 4 blocks away at the mob's middle, death puffs of the last one gone. */
    private static void lookbook(List<Step> s, int[] w, List<String> ids) {
        double mx = w[0] + 0.5, mz = w[2] - 8.5;
        tp(s, mx, w[1], mz + 4.5, mx, w[1] + 0.9, mz);
        cmd(s, "gamerule sendCommandFeedback false");
        run(s, () -> {
            Minecraft.getInstance().options.hideGui = true;
            Minecraft.getInstance().gui.getChat().clearMessages(false);
        });
        for (String id : ids) {
            // Size:1 makes slimes medium; other mobs ignore it. Rotation 20 shows a little of the side.
            cmd(s, "summon " + id + " " + mx + " " + w[1] + " " + mz
                    + " {NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Size:1,Tags:[\"pt_look\"],Rotation:[20f,0f]}");
            waitTicks(s, 20);
            shot(s, "look-" + id.substring(id.indexOf(':') + 1));
            cmd(s, "kill @e[tag=pt_look]");
            cmd(s, "kill @e[type=!minecraft:player,distance=..16]");
            // a dead slime splits a moment later; clear the little ones too so they don't show in the next picture
            waitTicks(s, 30);
            cmd(s, "kill @e[type=!minecraft:player,distance=..16]");
            waitTicks(s, 20);
        }
        run(s, () -> Minecraft.getInstance().options.hideGui = false);
        cmd(s, "gamerule sendCommandFeedback true");
    }

    /** The rare bosses too (look-boss-<id>.png by day, look-boss-<id>-night.png at midnight for the glowing parts),
     * with the camera pulled back for their size. Each is summoned frozen, pictured, then sent away quietly with the
     * admin clear (no death, no rewards, no "moved on" message). */
    private static void bossLookbook(List<Step> s, int[] w) {
        double mx = w[0] + 0.5, mz = w[2] - 14.5;
        cmd(s, "gamerule sendCommandFeedback false");
        run(s, () -> Minecraft.getInstance().options.hideGui = true);
        for (RareBosses.Boss b : RareBosses.BOSSES) {
            EntityType<?> type = b.type().get();
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
            float h = Math.max(type.getHeight(), 2.0f);  // Mother Gloam's real size is set when she spawns
            double d = 3.0 + h * 1.6;
            tp(s, mx, w[1], mz + d, mx, w[1] + h * 0.55, mz);
            for (boolean night : new boolean[] {false, true}) {
                cmd(s, "time set " + (night ? "midnight" : "noon"));
                cmd(s, "summon " + BuiltInRegistries.ENTITY_TYPE.getKey(type) + " " + mx + " " + w[1] + " " + mz
                        + " {NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Tags:[\"pt_look\"],Rotation:[20f,0f]}");
                waitTicks(s, 30);
                shot(s, "look-boss-" + id + (night ? "-night" : ""));
                cmd(s, "kingdom admin rareboss clear");
                cmd(s, "kill @e[type=!minecraft:player,distance=..24]");
                waitTicks(s, 30);
                cmd(s, "kill @e[type=!minecraft:player,distance=..24]");
                waitTicks(s, 10);
            }
        }
        cmd(s, "time set noon");
        run(s, () -> Minecraft.getInstance().options.hideGui = false);
        cmd(s, "gamerule sendCommandFeedback true");
    }

    /** Stone floor at y, air above it; retried while the server says the area isn't loaded yet. */
    private static void fillYard(List<Step> s, int x1, int x2, int y, int z1, int z2, int attempt) {
        run(s, () -> {
            int mark = CHAT.size();
            var conn = Minecraft.getInstance().player.connection;
            conn.sendCommand("fill " + x1 + " " + y + " " + z1 + " " + x2 + " " + y + " " + z2 + " minecraft:stone");
            conn.sendCommand("fill " + x1 + " " + (y + 1) + " " + z1 + " " + x2 + " " + (y + 11) + " " + z2 + " minecraft:air");
            chatMark = mark;
        });
        waitFor(s, "the yard fill replies", () -> CHAT.size() - chatMark >= 2, 400);
        later(s, x -> {
            String reply = chatSince();
            if (!reply.contains("not loaded")) return;
            if (attempt >= 6) {
                problem("could not clear the enemy yard (chat: " + reply + ")");
                return;
            }
            note("yard not loaded yet (attempt " + attempt + "), retrying");
            waitTicks(x, 100);
            fillYard(x, x1, x2, y, z1, z2, attempt + 1);
        });
    }

    /** Waits (up to about a minute) until all four corners of the yard are fully loaded for entities. */
    private static void yardLoaded(List<Step> s, int x1, int x2, int y, int z1, int z2, int attempt) {
        run(s, () -> {
            chatMark = CHAT.size();
            Minecraft.getInstance().player.connection.sendCommand("execute if loaded " + x1 + " " + y + " " + z1
                    + " if loaded " + x2 + " " + y + " " + z1 + " if loaded " + x1 + " " + y + " " + z2
                    + " if loaded " + x2 + " " + y + " " + z2);
        });
        // The reply can take a while when the server is busy loading the yard (batch run 2026-12-19: 25 s), so a
        // slow reply is not a failure: wait up to a minute, then check again.
        s.add((mc, t) -> CHAT.size() - chatMark >= 1 || t >= 1200);
        later(s, x -> {
            String reply = chatSince();
            if (reply.contains("Test passed")) return;
            if (reply.isEmpty() && attempt < 12) {
                note("no reply to the yard loaded check yet (attempt " + attempt + "), asking again");
                yardLoaded(x, x1, x2, y, z1, z2, attempt + 1);
                return;
            }
            if (attempt >= 12) {
                problem("the enemy yard never finished loading (chat: " + reply + ")");
                return;
            }
            note("yard not ready for entities yet (attempt " + attempt + "), waiting");
            waitTicks(x, 100);
            yardLoaded(x, x1, x2, y, z1, z2, attempt + 1);
        });
    }

    private static void rareBosses(List<Step> s) {
        // out in the wilds (bosses can't spawn in town); the same spot the World enemies section uses,
        // so this section also works on its own in a targeted run
        int[] w = wild();
        tp(s, w[0] + 0.5, w[1] + 1, w[2] + 0.5, w[0], w[1] + 1, w[2] - 12);
        // A boss spawned before the client has the land around it is sent late (run 50428643756: the first two
        // took over a minute to show up), so wait for the land, then a few seconds for the server to settle.
        waitFor(s, "the wilds around the rare boss spot to load", PlaytestClient::landLoaded, 20 * 60);
        waitTicks(s, 60);

        for (RareBosses.Boss boss : RareBosses.BOSSES) {
            if (boss.nightOnly()) cmd(s, "time set midnight");
            cmd(s, "kingdom admin rareboss spawn " + boss.id());
            // In a targeted run this is the first visit to the wilds: the server is still making the land around
            // the player, so the boss can take longer than a fixed few seconds to reach the client. Wait for it.
            waitFor(s, boss.name() + " to appear", () -> {
                for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                    if (e.getType() == boss.type().get()) return true;
                }
                return false;
            }, 20 * 30);
            waitTicks(s, 20);
            shot(s, "rareboss-" + boss.id());
            cmd(s, "kingdom admin rareboss clear");
            cmd(s, "time set noon");
            waitTicks(s, 20);
        }
        hydraFight(s, w);
    }

    private static double hydraStartDist;
    private static double hydraFastest;
    private static int hydraSwings;
    private static net.minecraft.world.phys.Vec3 hydraLast;

    @Nullable
    private static Entity hydra() {
        for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
            if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("twilightforest:hydra")) return e;
        }
        return null;
    }

    /**
     * The Hydra (play test 2026-12-18: "doesn't move, couldn't hit him"): it crawls after a player who keeps away,
     * charges down a telegraphed lane, and a real sword swing on one of its parts takes health off it.
     */
    private static void hydraFight(List<Step> s, int[] w) {
        cmd(s, "effect give @s minecraft:fire_resistance infinite 0 true");
        cmd(s, "item replace entity @s weapon.mainhand with minecraft:diamond_sword");
        // Start where the Hydra can see us: earlier steps leave us anywhere.
        cmd(s, String.format(Locale.ROOT, "tp @s %d %d %d facing %d %d %d", w[0], w[1], w[2], w[0], w[1], w[2] - 24));
        cmd(s, String.format(Locale.ROOT, "summon twilightforest:hydra %d %d %d", w[0], w[1] + 1, w[2] - 24));
        waitFor(s, "the Hydra", () -> hydra() != null, 200);
        waitTicks(s, 20);
        run(s, () -> {
            Entity h = hydra();
            hydraStartDist = h == null ? 0 : h.distanceTo(Minecraft.getInstance().player);
            hydraFastest = 0;
            hydraLast = h == null ? null : h.position();
        });
        shot(s, "hydra-start");
        // Watch it for 15 s: it should crawl closer, then charge (a burst of speed) once its charge is ready.
        s.add((mc, t) -> {
            Entity h = hydra();
            if (h != null && hydraLast != null) {
                hydraFastest = Math.max(hydraFastest, h.position().subtract(hydraLast).horizontalDistance());
                hydraLast = h.position();
            }
            return t >= 300;
        });
        check(s, () -> {
            Entity h = hydra();
            if (h == null) return "the Hydra vanished";
            double now = h.distanceTo(Minecraft.getInstance().player);
            note(String.format(Locale.ROOT, "Hydra distance %.1f -> %.1f, fastest step %.2f blocks/tick", hydraStartDist, now, hydraFastest));
            if (hydraStartDist - now < 2) return String.format(Locale.ROOT, "the Hydra didn't come after us (%.1f -> %.1f blocks)", hydraStartDist, now);
            return hydraFastest < 0.5 ? String.format(Locale.ROOT, "the Hydra never charged (fastest step %.2f)", hydraFastest) : null;
        });
        shot(s, "hydra-after-charge");
        // A real swing on the part nearest to us (a neck or the body), from 3 blocks out, outside its body. It keeps
        // moving, so step next to it again until a part is in reach, then swing. A second full swing a second later
        // if the first didn't show (it can land on the Hydra's hurt flash: batch run 50422872467 read 0.0).
        run(s, () -> hydraSwings = 0);
        s.add((mc, t) -> {
            Entity h = hydra();
            if (h == null || h.getParts() == null || t > 340) return true;
            Entity near = null;
            // The body, legs and tail (HydraSmallPart) first: they sit still on the body. A neck sways, so by the time the
            // swing reaches the server it can be out of the server's reach and the hit is dropped without a word
            // (main run 50436893118: two swings at a HydraNeck 1.7 blocks away did nothing).
            for (int pass = 0; pass < 2 && near == null; pass++) {
                for (Entity part : h.getParts()) {
                    String kind = part.getClass().getSimpleName();
                    // Heads that haven't grown yet park far away (at the world origin): only parts on the body count.
                    // Not a head: an open mouth is Twilight Forest's own rule; this checks our body hits.
                    if (part.getBbWidth() > 0.1f && part.distanceTo(h) < 12 && !kind.contains("Head") && (pass == 1 || kind.contains("SmallPart"))
                            && (near == null || part.getBoundingBox().distanceToSqr(mc.player.getEyePosition()) < near.getBoundingBox().distanceToSqr(mc.player.getEyePosition()))) near = part;
                }
            }
            if (near == null) return true;
            double reach = Math.sqrt(near.getBoundingBox().distanceToSqr(mc.player.getEyePosition()));
            // A fully charged swing, like a player's (a half-charged one chips almost nothing).
            if (t >= 30 && reach < 2.8 && mc.player.getAttackStrengthScale(0f) >= 1f) {
                float health = ((net.minecraft.world.entity.LivingEntity) h).getHealth();
                if (hydraSwings == 0) hydraStartDist = health;
                else if (health < hydraStartDist) return true; // the first swing landed once the health synced
                if (hydraSwings >= 2) return true;
                hydraSwings++;
                var le = (net.minecraft.world.entity.LivingEntity) h;
                note(String.format(Locale.ROOT, "swing %d at a Hydra %s id %d (Hydra id %d, %.1f wide) %.1f blocks away after %d ticks, health %.1f, hurtTime %d, invulnerable %d, part at %.1f %.1f, body turn %.0f, turn %.0f",
                        hydraSwings, near.getClass().getSimpleName(), near.getId(), h.getId(), near.getBbWidth(), reach, t, health, le.hurtTime, le.invulnerableTime,
                        near.getX(), near.getZ(), le.yBodyRot, le.getYRot()));
                mc.gameMode.attack(mc.player, near);
                mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                return false;
            }
            if (t % 10 == 0) {
                net.minecraft.world.phys.Vec3 c = near.getBoundingBox().getCenter();
                net.minecraft.world.phys.Vec3 out = c.subtract(h.position()).multiply(1, 0, 1);
                out = out.lengthSqr() < 0.01 ? new net.minecraft.world.phys.Vec3(1, 0, 0) : out.normalize();
                net.minecraft.world.phys.Vec3 at = c.add(out.scale(near.getBbWidth() / 2 + 1.2));
                mc.player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing %.1f %.1f %.1f",
                        at.x, Math.max(near.getY(), h.getY()), at.z, c.x, c.y, c.z));
            }
            return false;
        });
        waitTicks(s, 10);
        check(s, () -> {
            Entity h = hydra();
            if (!(h instanceof net.minecraft.world.entity.LivingEntity le)) return "the Hydra vanished before the swing";
            float lost = (float) hydraStartDist - le.getHealth();
            note("Hydra lost " + lost + " health to " + hydraSwings + " sword swing(s) on its body");
            return lost > 0 ? null : "a sword swing on the Hydra's body did nothing (chat: " + chatSince() + ")";
        });
        shot(s, "hydra-swing");
        // Out of the world, not /kill: a killed Hydra leaves its treasure chest where the clan's Keep goes next.
        cmd(s, "tp @e[type=twilightforest:hydra] ~ -200 ~");
        cmd(s, "kill @e[type=twilightforest:hydra]");
        cmd(s, "item replace entity @s weapon.mainhand with minecraft:air");
        waitTicks(s, 20);
    }

    /** Chat lines since {@link #chatMark}, all of them. */
    private static String chatAll() {
        return chatMark >= CHAT.size() ? "" : String.join(" / ", CHAT.subList(chatMark, CHAT.size()));
    }

    /** "WILD_SITE id cache x y z view x y z tier t" from the find command's reply, or null. */
    @Nullable
    private static int[] wildReply(String site) {
        String chat = chatAll();
        int at = chat.indexOf("WILD_SITE " + site + " ");
        if (at < 0) return null;
        String[] w = chat.substring(at).split("[ /]+");
        try {
            return new int[] {Integer.parseInt(w[3]), Integer.parseInt(w[4]), Integer.parseInt(w[5]), Integer.parseInt(w[11])};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The last "guards alive N" in the chat, or -1. */
    private static int wildGuards(String chat) {
        int at = chat.lastIndexOf("guards alive ");
        if (at < 0) return -1;
        String[] w = chat.substring(at + 13).split("[^0-9]", 2);
        return w[0].isEmpty() ? -1 : Integer.parseInt(w[0]);
    }

    /**
     * Finds a marked cave entrance, looks at it, then walks straight in with W only (turning at the landing of a
     * switchback, as a player would) and checks you end up down in the cave, then walks back out the same way.
     */
    private static void caves(List<Step> s) {
        cmd(s, "ride @s dismount");
        cmd(s, "time set noon");
        // the clan section's raid can still be on, and the nearest entrance may be on the clan's land: raiders
        // following us down the stairs pushed us off the steps
        // (the kill alone wasn't enough: the siege went on and its next wave stood in the cave mouth and pushed us off
        // the path, runs 2026-12-18 at 807 111 -23: "0 blocks down", "spot at 111.43")
        cmd(s, "kingdom admin raidstop");
        cmd(s, "kill @e[tag=kingdom_core_raider]");
        waitTicks(s, 10);
        cmd(s, "kingdom admin caves find");
        waitFor(s, "a cave entrance", () -> chatAll().contains("CAVE_ENTRANCE ") || chatAll().contains("No cave entrance"), 20 * 120);
        // run on its own this section starts at the town gate, and no entrance is ever built within 320 blocks of
        // town: go out to the hills east of town (where the full run already is after the clan section) and look again
        later(s, x -> {
            if (caveReply() != null) return;
            note("no cave entrance near the start (" + chatAll() + "): looking again in the hills east of town");
            cmd(x, "spreadplayers 968 9 0 4 false @s");
            // new land: wait until the client has the ground around us (a run that looked for the entrance 15 seconds
            // after the move walked through a world it couldn't see yet)
            waitTicks(x, 100);
            waitFor(x, "the hills to load", PlaytestClient::landLoaded, 20 * 90);
            waitTicks(x, 200);
            cmd(x, "kingdom admin caves find");
            waitFor(x, "a cave entrance in the hills", () -> chatAll().contains("CAVE_ENTRANCE ") || chatAll().contains("No cave entrance"), 20 * 120);
        });
        later(s, x -> {
            int[] e = caveReply();
            if (e == null) {
                problem("no cave entrance found or built (chat: " + chatAll() + ")");
                return;
            }
            int brokenAt = chatAll().indexOf("CAVE_ENTRANCE_BROKEN");
            if (brokenAt >= 0) problem("a built cave entrance can't be walked: " + chatAll().substring(brokenAt, Math.min(chatAll().length(), brokenAt + 300)));
            int depth = e[5] + e[8];
            note("entrance at " + e[0] + " " + e[1] + " " + e[2] + ", " + depth + " blocks down" + (e[8] > 0 ? " (switchback)" : ""));
            double ox = e[0] + 0.5, oz = e[2] + 0.5;
            // a few steps back and a bit up: how it looks walking up to it
            tp(x, ox - e[3] * 4, e[1] + 2, oz - e[4] * 4, ox + e[3] * 5, e[1] - 2, oz + e[4] * 5);
            shot(x, "cave-entrance");
            // on the fourth stair, looking down the flight: the lined walls, supports and lanterns
            tp(x, ox + e[3] * 6, e[1] - 4, oz + e[4] * 6, ox + e[3] * 14, e[1] - 11, oz + e[4] * 14);
            shot(x, "cave-tunnel");
            tp(x, ox, e[1], oz, ox + e[3] * 10, e[1] - 3, oz + e[4] * 10);
            waitFor(x, "the land around the entrance to load", PlaytestClient::landLoaded, 20 * 60);
            // nothing to push us off the steps: a 2026-12-18 run drifted sideways onto the ground beside the cut with
            // 8 creatures (clan helpers, animals) around
            cmd(x, "kill @e[type=!minecraft:player,type=!minecraft:item_frame,distance=..32]");
            // and back onto the middle of the path: in the seconds before the kill they can already have pushed us two
            // blocks aside, and the walk then went along the ground beside the cut (batch 2026-12-18 16:41 UTC at
            // 807 111 -23, 11 creatures: "walk 0 -1 ended at 805, 111, -34", 0 blocks down)
            tp(x, ox, e[1], oz, ox + e[3] * 10, e[1] - 3, oz + e[4] * 10);
            // the server has caught up with us before the walk: it answers commands in order, so an answer to this one
            // means the kill and the move above are done. (Batch 2026-12-18 21:28 UTC, caves first in its group, on
            // land made seconds before: 7 seconds of W from this spot ended on the top step, 968 179 9.)
            cmd(x, "kingdom admin caves find");
            waitFor(x, "the server to answer before the walk in", () -> chatAll().contains("CAVE_ENTRANCE ") || chatAll().contains("No cave entrance"), 20 * 90);
            // the spot in front of the mouth is level with the path (2026-12-18, entrance 968 179 9: it was a block
            // lower, and W alone can't climb a full block). Checked here, after the mobs are gone and we are back on
            // the spot: before that, siege raiders shoved us off it and down the slope (807 111 -23: "at 109.50")
            waitTicks(x, 10);
            run(x, () -> {
                var p = Minecraft.getInstance().player;
                boolean onSpot = Math.abs(p.getX() - ox) < 0.7 && Math.abs(p.getZ() - oz) < 0.7;
                // a worn path block is a little lower than a full block
                double at = p.getY();
                // within the 0.6 a player steps up without a jump is a level way in (a few snow layers read 0.4 high)
                if (onSpot && (at < e[1] - 0.6 || at > e[1] + 0.6)) {
                    problem("the spot in front of the cave mouth is at " + String.format(Locale.ROOT, "%.2f", at) + " (" + p.blockPosition().toShortString()
                            + "), the path is at " + e[1] + " (not a level way in)");
                }
                if (!onSpot) note("pushed off the spot in front of the mouth to " + p.blockPosition().toShortString() + " before the walk");
            });
            // in: down the first flight, along the landing, down the second flight
            walk(x, e[3], e[4], (e[5] + 6) * 5 + 20);
            if (e[8] > 0) {
                walk(x, e[6], e[7], 40);
                walk(x, -e[3], -e[4], (e[8] + 6) * 5 + 20);
            }
            run(x, () -> {
                var p = Minecraft.getInstance().player;
                int down = e[1] - p.getBlockY();
                note("walked in " + down + " blocks down, now at " + p.blockPosition().toShortString());
                if (down < depth - 2) problem("walking in only got " + down + " blocks down of " + depth + " (stuck at " + p.blockPosition().toShortString()
                        + String.format(Locale.ROOT, ", exactly %.2f %.2f %.2f", p.getX(), p.getY(), p.getZ()) + ";" + blocksAround(p.blockPosition()) + ")");
                if (Minecraft.getInstance().level.canSeeSky(p.blockPosition().above())) problem("still under the open sky after walking in");
            });
            // the underground chip: layer name and the way out along our own trail
            waitFor(x, "the underground chip (layer and way out)", () -> !DepthHud.layer().isEmpty() && !DepthHud.lastLine.isEmpty(), 200);
            run(x, () -> {
                note("underground chip: " + DepthHud.layer() + " / " + DepthHud.lastLine);
                if (!DepthHud.lastLine.startsWith("Way out") && !DepthHud.lastLine.startsWith("The way out")) {
                    problem("walked in from the surface but the chip has no way out: " + DepthHud.lastLine);
                }
            });
            shot(x, "cave-inside");
            // light in the cave: glow spots around us and the lantern trail on from the foot of the stairs
            cmd(x, "kingdom admin caves light " + e[0] + " " + e[1] + " " + e[2]);
            waitFor(x, "the cave light report", () -> chatAll().contains("CAVE_LIGHT "), 200);
            run(x, () -> {
                String chat = chatAll();
                int at = chat.indexOf("CAVE_LIGHT ");
                String line = at < 0 ? "" : chat.substring(at, Math.min(chat.length(), at + 70)).split("\n")[0];
                note("cave light: " + line);
                if (line.contains("route=0")) problem("the lantern trail found no way from the entrance into the cave (" + line + ")");
            });
            waitTicks(x, 40);
            // look down the trail at the nearest lantern we can see (a 2026-12-19 run's cave-lit shot faced a bare wall)
            faceNearest(x, "a trail lantern", st -> st.is(net.minecraft.world.level.block.Blocks.LANTERN), 20);
            waitTicks(x, 10);
            shot(x, "cave-lit");
            // and at a glowing node, if one is in sight: they should read as part of the cave, not as placed blocks
            faceNearest(x, "a glowing node", st -> st.is(net.minecraft.world.level.block.Blocks.SHROOMLIGHT) || st.is(net.minecraft.world.level.block.Blocks.SEA_LANTERN)
                    || st.is(net.minecraft.world.level.block.Blocks.PEARLESCENT_FROGLIGHT) || st.is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)
                    || st.is(net.minecraft.world.level.block.Blocks.GLOW_LICHEN), 28);
            waitTicks(x, 30);
            shot(x, "cave-glow");
            // an underground find (Miner Camp: lanterns, rails, its cache) built in this cave, and a look at it
            cmd(x, "kingdom admin wild place miner_camp");
            waitFor(x, "a Miner Camp in the cave", () -> chatAll().contains("CAVE_FIND ") || chatAll().contains("No flat cave floor"), 100);
            run(x, () -> {
                String chat = chatAll();
                int at = chat.indexOf("CAVE_FIND ");
                if (at < 0) {
                    note("no flat floor for a Miner Camp near the bottom of this entrance (chat: " + chat + ")");
                    return;
                }
                String[] w = chat.substring(at).split("[ :]+");
                try {
                    double fx = Integer.parseInt(w[2]) + 0.5, fy = Integer.parseInt(w[3]), fz = Integer.parseInt(w[4]) + 0.5;
                    note("Miner Camp built at " + w[2] + " " + w[3] + " " + w[4]);
                    var p = Minecraft.getInstance().player;
                    double dx = p.getX() - fx, dz = p.getZ() - fz, len = Math.max(1, Math.sqrt(dx * dx + dz * dz));
                    // stand on the camp's own clear floor, at its edge on our side, and look at it
                    p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing %.1f %.1f %.1f",
                            fx + dx / len * 2.5, fy, fz + dz / len * 2.5, fx, fy + 0.5, fz));
                } catch (RuntimeException ex) {
                    problem("couldn't read the Miner Camp reply: " + chat.substring(at, Math.min(chat.length(), at + 80)));
                }
            });
            waitTicks(x, 30);
            shot(x, "cave-find");
            cmd(x, "kill @e[tag=kingdom_wild_guard]");
            // nothing in the way of the walk back: no screen left open, no mob on the steps (a run on 2026-12-18 got
            // stuck at the bottom step), and stand in the middle of the bottom step facing up
            run(x, () -> Minecraft.getInstance().setScreen(null));
            cmd(x, "kill @e[type=!minecraft:player,type=!minecraft:item_frame,distance=..32]");
            int sx = e[0] + 2 * e[3], sz = e[2] + 2 * e[4], gy = e[1] - 1;
            int bi = e[8] > 0 ? e[5] + 1 - e[8] : e[5], bw = e[8] > 0 ? 4 : 0;
            double bx = sx + e[3] * bi + e[6] * bw + 0.5, bz = sz + e[4] * bi + e[7] * bw + 0.5;
            int up = e[8] > 0 ? 1 : -1; // the second flight goes up the way the first went down
            tp(x, bx, gy - depth + 1.6, bz, bx + e[3] * up * 5, gy - depth + 4, bz + e[4] * up * 5);
            // and back out the same way, still W only (stairs, no jumping)
            if (e[8] > 0) {
                walk(x, e[3], e[4], (e[8] + 6) * 5 + 20);
                walk(x, -e[6], -e[7], 40);
            }
            walk(x, -e[3], -e[4], (e[5] + 6) * 5 + 20);
            run(x, () -> {
                var p = Minecraft.getInstance().player;
                // out = under the open sky and up the top step or past the mouth (the ground past it can be lower:
                // a 2026-12-18 run walked out and on downhill to 3 below the top step)
                double past = (p.getX() - (e[0] + 0.5)) * -e[3] + (p.getZ() - (e[2] + 0.5)) * -e[4];
                boolean sky = Minecraft.getInstance().level.canSeeSky(p.blockPosition().above());
                if (past > 1) note("walked back out to " + p.blockPosition().toShortString() + ", " + Math.round(past) + " blocks past the mouth");
                // past the mouth counts as out even under a tree: a 2026-12-19 batch walked out 11 blocks, on down
                // the hill in front, into a maple's shade ("stopped 5 blocks down at 812 101 -120", entrance 823 106 -119)
                if (!sky && past <= 2 || p.getBlockY() < e[1] - 1 && past <= 1) {
                    // say what's in the way, so a failure can be fixed without the screenshots
                    var lv = Minecraft.getInstance().level;
                    StringBuilder around = new StringBuilder();
                    for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        net.minecraft.core.BlockPos f = p.blockPosition().relative(d);
                        around.append(' ').append(d.getName()).append('=')
                                .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(f).getBlock()).getPath()).append('/')
                                .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(f.above()).getBlock()).getPath());
                    }
                    problem("walking back out stopped " + (e[1] - p.getBlockY()) + " blocks down at " + p.blockPosition().toShortString()
                            + " (feet " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(p.blockPosition().below()).getBlock()).getPath()
                            + "; around" + around + "; screen " + Minecraft.getInstance().screen + ")");
                }
            });
            shot(x, "cave-back-out");
            waitFor(x, "the underground chip to go away back outside", () -> DepthHud.layer().isEmpty(), 200);
            // what an unwanted old entrance looks like once it is closed up: the same view before and after
            // hung in the air behind and above the mouth, looking down the stairway (a run that stood on the ground
            // there faced a grass bank on 2026-12-19)
            double vx = e[0] + 0.5 - e[3] * 9, vz = e[2] + 0.5 - e[4] * 9;
            double mx = e[0] + 0.5 + e[3] * 5, mz = e[2] + 0.5 + e[4] * 5;
            cmd(x, "gamemode spectator");
            tp(x, vx, e[1] + 10, vz, mx, e[1] - 3, mz);
            waitTicks(x, 30);
            shot(x, "cave-open");
            cmd(x, "kingdom admin caves close " + e[0] + " " + e[1] + " " + e[2]);
            waitFor(x, "the entrance to be closed up", () -> chatAll().contains("CAVE_CLOSED "), 100);
            run(x, () -> {
                String chat = chatAll();
                int at = chat.indexOf("CAVE_CLOSED ");
                String line = chat.substring(at, Math.min(chat.length(), at + 60)).split("\n")[0];
                note("closed up: " + line);
                if (line.contains("none")) problem("couldn't close up the entrance it walked (" + line + ")");
            });
            waitTicks(x, 40);
            shot(x, "cave-closed");
            cmd(x, "gamemode survival");
        });
    }

    /**
     * Faces (dx, dz) and holds W for {@code ticks}. The facing and the key are set again every 5 ticks: anything that
     * releases all keys (a banner, a screen) or turns the player mid-walk would otherwise stop the walk (two cave runs
     * on 2026-12-18 stood still with W "held"). Notes where each walk ends.
     */
    private static void walk(List<Step> s, int dx, int dz, int ticks) {
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        for (int t = 0; t < ticks; t += 5) {
            run(s, () -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.screen != null) mc.setScreen(null);
                mc.player.setYRot(yaw);
                mc.player.setYHeadRot(yaw);
                mc.player.setXRot(10f);
                mc.options.keyUp.setDown(true);
            });
            waitTicks(s, Math.min(5, ticks - t));
        }
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.keyUp.setDown(false);
            StringBuilder fx = new StringBuilder();
            for (var ef : mc.player.getActiveEffects()) fx.append(' ').append(ef.getEffect().getRegisteredName());
            note("walk " + dx + " " + dz + " ended at " + mc.player.blockPosition().toShortString() + " (yaw " + Math.round(mc.player.getYRot())
                    + ", speed " + String.format(Locale.ROOT, "%.3f", mc.player.getSpeed()) + ", effects" + fx + ", passenger " + mc.player.isPassenger()
                    + ", input " + mc.player.input.forwardImpulse + ")");
        });
        waitTicks(s, 5);
    }

    /** The client has every chunk within two chunks of the player. */
    private static boolean landLoaded() {
        Minecraft mc = Minecraft.getInstance();
        int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) if (!mc.level.hasChunk(cx + dx, cz + dz)) return false;
        return true;
    }

    /** " feet=block north=low/high ..." around a spot: says what is in the way when a walk stops. */
    private static String blocksAround(net.minecraft.core.BlockPos at) {
        var lv = Minecraft.getInstance().level;
        StringBuilder out = new StringBuilder(" feet=")
                .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(at.below()).getBlock()).getPath());
        for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            net.minecraft.core.BlockPos f = at.relative(d);
            out.append(' ').append(d.getName()).append('=')
                    .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(f).getBlock()).getPath()).append('/')
                    .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(f.above()).getBlock()).getPath());
        }
        return out.toString();
    }

    /** "CAVE_ENTRANCE x y z dx dz steps tx tz steps2" from the find command's reply, or null. */
    @Nullable
    private static int[] caveReply() {
        String chat = chatAll();
        int at = chat.indexOf("CAVE_ENTRANCE ");
        if (at < 0) return null;
        String[] w = chat.substring(at).split("[ /]+");
        try {
            int[] out = new int[9];
            for (int i = 0; i < 9; i++) out[i] = Integer.parseInt(w[i + 1]);
            return out;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * Ambient life (client/Ambience): out past the town in a patch of forest with a few trees, fireflies come out at
     * night and leaves fall and pollen drifts by day. Screenshots of both.
     */
    private static void ambience(List<Step> s) {
        later(s, x -> {
            int[] c = pos("center");
            cmd(x, "gamemode spectator");
            cmd(x, "spreadplayers " + (c[0] + 420) + " " + (c[2] + 60) + " 0 8 false @s");
            waitTicks(x, 60);
            cmd(x, "gamemode survival");
            cmd(x, "execute at @s run fillbiome ~-28 ~-16 ~-28 ~28 ~24 ~28 minecraft:forest");
            for (int[] o : new int[][] {{4, 3}, {-5, 2}, {2, -6}, {-3, -4}, {7, -1}, {-7, 6}}) {
                cmd(x, "execute at @s run setblock ~" + o[0] + " ~-1 ~" + o[1] + " minecraft:grass_block");
                cmd(x, "execute at @s run place feature minecraft:fancy_oak ~" + o[0] + " ~ ~" + o[1]);
            }
            cmd(x, "kill @e[type=!minecraft:player,tag=kingdom_wild_guard]");
            cmd(x, "weather clear");
            cmd(x, "time set 18000");
            int[] before = new int[1];
            run(x, () -> before[0] = Ambience.fireflies);
            waitTicks(x, 200);
            shot(x, "ambience-night-fireflies");
            check(x, () -> Ambience.fireflies > before[0] ? null : "no fireflies at night in a forest: " + Ambience.debug());
            int[] day = new int[2];
            run(x, () -> {
                day[0] = Ambience.leaves;
                day[1] = Ambience.motes;
            });
            cmd(x, "time set 6000");
            waitTicks(x, 200);
            shot(x, "ambience-day-leaves");
            check(x, () -> Ambience.leaves > day[0] ? null : "no falling leaves under trees by day: " + Ambience.debug());
            check(x, () -> Ambience.motes > day[1] ? null : "no pollen in a forest by day: " + Ambience.debug());
            run(x, () -> note("ambience: " + Ambience.fireflies + " fireflies, " + Ambience.leaves + " leaves, " + Ambience.motes
                    + " motes, " + Ambience.mists + " mist, " + Ambience.birds + " birds"));
            cmd(x, "time set noon");
        });
    }

    /** Builds the watchtower nearest town, looks at it from down the hill, climbs to the top and rings the real bell. */
    private static void towers(List<Step> s) {
        cmd(s, "time set noon");
        cmd(s, "weather clear");
        cmd(s, "gamemode survival");
        cmd(s, "kingdom admin wild towers build");
        waitFor(s, "a watchtower", () -> chatAll().contains("TOWER ") || chatAll().contains("No hilltops"), 20 * 180);
        waitTicks(s, 160);
        shot(s, "tower-from-the-hill");
        later(s, x -> {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("TOWER (.+?) bell (-?\\d+) (-?\\d+) (-?\\d+)").matcher(chatAll());
            if (!m.find()) {
                check(x, () -> "no watchtower was built (chat: " + chatSince() + ")");
                return;
            }
            String name = m.group(1);
            net.minecraft.core.BlockPos bell = new net.minecraft.core.BlockPos(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
            cmd(x, "time set 13000");
            waitTicks(x, 80);
            shot(x, "tower-dusk-signal-fire");
            cmd(x, "time set noon");
            cmd(x, "kingdom admin wild towers top");
            waitTicks(x, 80);
            shot(x, "tower-view-from-the-top");
            waitFor(x, "the HUD's Explore line pointing at " + name, () -> {
                var e = ClientState.explore();
                return e != null && ClientState.str(e, "text").contains(name);
            }, 20 * 10);
            shot(x, "tower-hud-explore-line");
            // strike the bell on the side that faces the player, the way a player rings it
            run(x, () -> {
                Minecraft mc = Minecraft.getInstance();
                var state = mc.level.getBlockState(bell);
                var me = mc.player.position();
                double dx = me.x - (bell.getX() + 0.5), dz = me.z - (bell.getZ() + 0.5);
                net.minecraft.core.Direction side = net.minecraft.core.Direction.getNearest(dx, 0, dz);
                note("bell at " + bell.toShortString() + " is " + state + ", player " + String.format("%.1f", Math.sqrt(dx * dx + dz * dz))
                        + " blocks away at y " + String.format("%.1f", me.y) + ", striking its " + side + " side");
                mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3.atCenterOf(bell));
                var hit = net.minecraft.world.phys.Vec3.atCenterOf(bell).add(side.getStepX() * 0.3, -0.1, side.getStepZ() * 0.3);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(hit, side, bell, false));
            });
            waitFor(x, "the survey to start", () -> chatAll().contains("Surveyed " + name), 20 * 15);
            // the sites around are worked out a few milliseconds a tick: wait for the closing line, not the first one
            waitFor(x, "the survey to finish", () -> chatAll().contains("Fast travel here is unlocked"), 20 * 120);
            shot(x, "tower-survey-done");
            check(x, () -> chatAll().contains("Fast travel here is unlocked") ? null : "ringing the bell didn't finish a survey (chat: " + chatSince() + ")");
            run(x, () -> note("watchtower: " + name + " at " + bell.toShortString()));
        });
    }

    /** Builds the start of the wild road nearest the town's south gate, stands on it and walks along it. */
    private static void roads(List<Step> s) {
        cmd(s, "time set noon");
        cmd(s, "weather clear");
        cmd(s, "gamemode survival");
        later(s, x -> {
            int[] c = pos("spawn");
            // the town's south road ends about 320 blocks south of the main gate
            tp(x, c[0] + 0.5, c[1] + 40, c[2] + 300.5, c[0], c[1], c[2] + 400);
            run(x, () -> chatMark = CHAT.size());
            cmd(x, "kingdom admin wild roads build");
            waitFor(x, "a wild road", () -> chatSince().contains("ROAD ") || chatSince().contains("No wild roads") || chatSince().contains("No town roads"), 20 * 240);
            check(x, () -> chatSince().contains("ROAD ") ? null : "no wild road was built (chat: " + chatSince() + ")");
            // the road must really be there: most cells of the first stretches paved, no step over one block
            check(x, () -> {
                var m = java.util.regex.Pattern.compile("paved (\\d+) of (\\d+) cells, blocked \\d+.*?, biggest step ([0-9.]+), jumps (\\d+)").matcher(chatSince());
                if (!m.find()) return chatSince().contains("ROAD ") ? "the road report has no paved count (chat: " + chatSince() + ")" : null;
                int paved = Integer.parseInt(m.group(1)), cells = Integer.parseInt(m.group(2)), jumps = Integer.parseInt(m.group(4));
                double step = Double.parseDouble(m.group(3));
                if (paved * 10 < cells * 7) return "only " + paved + " of " + cells + " road cells are paved (chat: " + chatSince() + ")";
                if (step > 1) return "the road has a step of " + step + " blocks (chat: " + chatSince() + ")";
                if (chatSince().contains("NO route")) return "the road is a straight line, no route was found (chat: " + chatSince() + ")";
                var cut = java.util.regex.Pattern.compile("deepest cut (\\d+)").matcher(chatSince());
                if (cut.find() && Integer.parseInt(cut.group(1)) > 8) return "the road cuts " + cut.group(1) + " blocks deep into the land: a pit beside it (chat: " + chatSince() + ")";
                // one-wide spikes beside a diagonal road (person 2026-12-19 by the Fallen Keep: "awful generation")
                var spikes = java.util.regex.Pattern.compile("pillars (\\d+)").matcher(chatSince());
                if (spikes.find() && Integer.parseInt(spikes.group(1)) > 2) return "the road left " + spikes.group(1) + " one-wide pillars of ground beside it (chat: " + chatSince() + ")";
                // a full-block step every other cell is a staircase to jump up, not a road
                return jumps * 4 > paved ? "the road is a staircase: " + jumps + " jumps in " + paved + " paved cells (chat: " + chatSince() + ")" : null;
            });
            waitTicks(x, 100);
            shot(x, "road-start");
            double[] at = new double[3];
            run(x, () -> {
                var pl = Minecraft.getInstance().player;
                var p = pl.blockPosition();
                at[0] = pl.getX();
                at[1] = pl.getY();
                at[2] = pl.getZ();
                var under = Minecraft.getInstance().level.getBlockState(p.below());
                var feet = Minecraft.getInstance().level.getBlockState(p);
                note("standing on " + under.getBlock().getName().getString() + " / " + feet.getBlock().getName().getString() + " at " + p.toShortString());
            });
            cmd(x, "time set 13000");
            waitTicks(x, 60);
            shot(x, "road-dusk-lanterns");
            cmd(x, "time set noon");
            // from above and behind, along the road
            cmd(x, "gamemode spectator");
            cmd(x, "tp @s ^ ^10 ^-8");
            cmd(x, "tp @s ~ ~ ~ ~ 30");
            waitTicks(x, 80);
            shot(x, "road-overview");
            later(x, y -> {
                cmd(y, String.format(java.util.Locale.ROOT, "tp @s %.2f %.2f %.2f", at[0], at[1], at[2]));
                cmd(y, "gamemode survival");
            });
            cmd(x, "time set noon");
            // a road bridge over water: raised plank deck, rails, lanterns, piles, stair ramps (RoadKit.bridge)
            run(x, () -> chatMark = CHAT.size());
            cmd(x, "kingdom admin wild roads bridge");
            waitFor(x, "a road bridge", () -> chatSince().contains("BRIDGE demo"), 20 * 30);
            check(x, () -> {
                var m = java.util.regex.Pattern.compile("BRIDGE demo .*?deck y (-?\\d+), water y (-?\\d+)").matcher(chatSince());
                if (!m.find()) return "no road bridge was built (chat: " + chatSince() + ")";
                int deck = Integer.parseInt(m.group(1)), water = Integer.parseInt(m.group(2));
                return deck - water < 1 ? "the bridge deck lies on the water (deck y " + deck + ", water y " + water + ")" : null;
            });
            cmd(x, "gamemode spectator");
            waitTicks(x, 80);
            shot(x, "road-bridge");
            cmd(x, "time set 13000");
            waitTicks(x, 60);
            shot(x, "road-bridge-night");
            cmd(x, "time set noon");
            // the far end: the road carries on up the tower's steps to its door, walkable all the way
            run(x, () -> chatMark = CHAT.size());
            cmd(x, "gamemode survival");
            cmd(x, "kingdom admin wild roads reach");
            waitFor(x, "the walk to a tower door", () -> chatSince().contains("REACH "), 20 * 240);
            check(x, () -> chatSince().contains("REACH ") && chatSince().contains("walkable") ? null
                    : "a player can't walk from the road up to the tower door (chat: " + chatSince() + ")");
            cmd(x, "gamemode spectator");
            waitTicks(x, 80);
            shot(x, "road-tower-steps");
            later(x, y -> {
                cmd(y, String.format(java.util.Locale.ROOT, "tp @s %.2f %.2f %.2f", at[0], at[1], at[2]));
                cmd(y, "gamemode survival");
            });
        });
    }

    private static void wildSites(List<Step> s) {
        // ten far-off sites mean a lot of fresh terrain: a short view distance keeps the CI server from falling minutes behind
        int[] view = {0};
        run(s, () -> {
            var o = Minecraft.getInstance().options;
            view[0] = o.renderDistance().get();
            o.renderDistance().set(4);
            o.broadcastOptions();
        });
        cmd(s, "time set noon");
        cmd(s, "kill @e[type=!minecraft:player,tag=kingdom_wild_guard]");
        int[] found = {0};
        List<String> missing = new ArrayList<>();
        String[] sites = {"bandit_camp", "ruined_watchtower", "wayside_shrine", "travelers_camp", "fallen_keep", "barrow",
                "hunters_lodge", "bog_hovel", "desert_ruin", "frozen_outpost"};
        for (String site : sites) {
            cmd(s, "kingdom admin wild find " + site);
            waitFor(s, "the search for a " + site, () -> chatAll().contains("WILD_SITE " + site) || chatAll().contains("No " + site), 20 * 200);
            later(s, x -> {
                int[] c = wildReply(site);
                if (c == null) {
                    missing.add(site);
                    note(site + ": none generated near spawn (" + chatAll() + ")");
                    return;
                }
                found[0]++;
                waitFor(x, "the " + site + " to load", () -> Minecraft.getInstance().level.hasChunk(c[0] >> 4, c[2] >> 4), 600);
                waitFor(x, "the " + site + "'s Wild Cache to show up", () -> Minecraft.getInstance().level.getBlockState(
                        new net.minecraft.core.BlockPos(c[0], c[1], c[2])).getBlock() == com.dominiontrademarketing.kingdomcore.wild.WildBlocks.WILD_CACHE.get(), 20 * 60);
                waitTicks(x, 60);
                check(x, () -> RewardToasts.seen("Discovered: ") ? null : site + ": walking up didn't find it (chat: " + chatSince() + ")");
                shot(x, "wild-" + site);
                cmd(x, "kill @e[type=!minecraft:player,tag=kingdom_wild_guard]");
            });
        }
        check(s, () -> found[0] >= 5 ? null : "only " + found[0] + " of 10 wild sites generated within 1600 blocks of spawn (missing " + missing + ")");

        // the loop at a bandit camp: guards keep the cache shut, beat them, your own share, a journal page
        cmd(s, "kingdom admin wild find bandit_camp");
        waitFor(s, "the bandit camp", () -> chatAll().contains("WILD_SITE bandit_camp") || chatAll().contains("No bandit_camp"), 20 * 120);
        later(s, x -> {
            int[] c = wildReply("bandit_camp");
            if (c == null) {
                note("no bandit camp to play the loop at");
                return;
            }
            // the camp's chunks finish loading on the server first, then start it fresh
            waitFor(x, "the camp to load", () -> Minecraft.getInstance().level.hasChunk(c[0] >> 4, c[2] >> 4), 600);
            waitTicks(x, 40);
            cmd(x, "kingdom admin wild reset");
            waitTicks(x, 60);
            var pos = new net.minecraft.core.BlockPos(c[0], c[1], c[2]);
            if (c[3] >= 1) {
                // the server's own count: guards alive near the cache. Guards wait until the chunks around the
                // camp are fully loaded, which takes a few seconds after a teleport on a busy server, so ask again
                int[] asked = {0};
                waitFor(x, "3 guards at the camp", () -> {
                    if (wildGuards(chatAll()) >= 3) return true;
                    if (asked[0]++ % 40 == 0) {
                        chatMark = CHAT.size();
                        Minecraft.getInstance().player.connection.sendCommand("kingdom admin wild info");
                    }
                    return false;
                }, 20 * 90);
                shot(x, "wild-guards");
            } else {
                note("the camp is in the town's safe zone: no guards there");
            }
            // stand at the cache's front and open it
            later(x, y -> {
                var mc = Minecraft.getInstance();
                var state = mc.level.getBlockState(pos);
                net.minecraft.core.Direction f = state.hasProperty(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING)
                        ? state.getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING) : net.minecraft.core.Direction.SOUTH;
                var front = pos.relative(f, 2);
                tp(y, front.getX() + 0.5, front.getY(), front.getZ() + 0.5, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                if (c[3] >= 1) {
                    useOn(y, pos);
                    waitTicks(y, 20);
                    check(y, () -> !(Minecraft.getInstance().screen instanceof AbstractContainerScreen<?>) ? null : "the cache opened with guards alive");
                    cmd(y, "kill @e[type=!minecraft:player,tag=kingdom_wild_guard]");
                    waitTicks(y, 40);
                }
                run(y, () -> chatMark = CHAT.size());
                useOn(y, pos);
                waitFor(y, "the cache's share screen", () -> Minecraft.getInstance().screen instanceof AbstractContainerScreen<?>, 100);
                check(y, () -> {
                    var sc = Minecraft.getInstance().screen;
                    if (!(sc instanceof AbstractContainerScreen<?> cs)) return "no share screen";
                    if (!sc.getTitle().getString().contains("your share")) return "share screen title is '" + sc.getTitle().getString() + "'";
                    int items = 0;
                    for (var slot : cs.getMenu().slots) if (slot.container != Minecraft.getInstance().player.getInventory() && slot.hasItem()) items++;
                    return items > 0 ? null : "the share is empty";
                });
                shot(y, "wild-cache-share");
                close(y);
                check(y, () -> chatAll().contains("New journal page") ? null : "no journal page from the cache (chat: " + chatSince() + ")");
            });
        });
        cmd(s, "kingdom journal");
        waitFor(s, "the journal", () -> KingdomMenu.tabOf(Minecraft.getInstance().screen) == KingdomMenu.Tab.JOURNAL, 100);
        layout(s, "journal");
        shot(s, "journal");
        close(s);
        cmd(s, "kill @e[type=!minecraft:player,tag=kingdom_wild_guard]");
        run(s, () -> {
            var o = Minecraft.getInstance().options;
            o.renderDistance().set(view[0]);
            o.broadcastOptions();
        });
    }

    /** Right-clicks a block the way a player does. */
    private static void useOn(List<Step> s, net.minecraft.core.BlockPos pos) {
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                    net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false));
        });
    }

    private static void clan(List<Step> s) {
        int[] w = wild();
        cmd(s, "kingdom admin grantclear naga");
        cmd(s, "kingdom clan create Playtesters");
        cmd(s, "kingdom admin clan bank playtesters 500000");
        // a new kingdom is a Camp: build its first Keep (level I) the way players do, then grow for the Steward and raid
        tp(s, w[0] + 0.5, w[1], w[2] + 0.5, w[0], w[1], w[2] - 10);
        cmd(s, "kingdom clan heart");
        waitFor(s, "the Heart to be planted", () -> chatSince().contains("is planted"), 100);
        // the Heart goes where the player stood when the command ran; in snow they may have slid a little first
        waitFor(s, "the Heart block", () -> {
            var mc = Minecraft.getInstance();
            var at = mc.player.blockPosition();
            for (var p : net.minecraft.core.BlockPos.betweenClosed(at.offset(-10, -4, -10), at.offset(10, 4, 10))) {
                if (com.dominiontrademarketing.kingdomcore.kingdom.HeartPedestal.isHeart(mc.level.getBlockState(p))) {
                    w[0] = p.getX();
                    w[1] = p.getY();
                    w[2] = p.getZ();
                    return true;
                }
            }
            return false;
        }, 100);
        shot(s, "clan-heart");
        // the Kingdom Book's next-step strip while the kingdom starts: pick a theme (Kingdom tab), then the Keep (Build tab)
        bookTab(s, "kingdom", "kingdom-book-step-theme", new int[] {4});
        // build the Keep from a blueprint, looking at the ground next to the Heart
        cmd(s, "kingdom clan theme stone");
        // the crest the King picks reaches the client for the party frames, name tags, profile and maps
        cmd(s, "kingdom clan crest lion");
        waitFor(s, "the clan's lion crest on the client", () -> {
            Minecraft mc = Minecraft.getInstance();
            return Crest.ofClan("Playtesters").equals("lion") && Crest.of(mc.player.getGameProfile().getName()).equals("lion")
                    && Crest.glyph("lion") != null && mc.getResourceManager().getResource(Crest.texture("lion")).isPresent();
        }, 100);
        bookTab(s, "build", "kingdom-book-step-keep", new int[] {4});
        // empty bag first: the starter weapons from trying every class fill the hotbar, and the blueprint must land in it
        cmd(s, "clear @s");
        cmd(s, "kingdom clan blueprint keep stone");
        waitTicks(s, 20);
        run(s, () -> {
            var inv = Minecraft.getInstance().player.getInventory();
            for (int i = 0; i < 9; i++) {
                // the blueprint item itself: "keep" alone also matches the Bastion's Gatekeeper Hammer
                var stack = inv.getItem(i);
                boolean blueprint = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals("blueprint")
                        || stack.is(net.minecraft.world.item.Items.PAPER);
                if (blueprint && stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains("keep")) {
                    inv.selected = i;
                    return;
                }
            }
            problem("no Keep blueprint in the hotbar");
        });
        later(s, x -> {
            Minecraft mc = Minecraft.getInstance();
            // stand on the Heart and look straight down at it: the aim can't slip into a neighbouring cell
            // clear powder snow and plants above it first: in a snowy spot the player sank and slid off the Heart
            cmd(x, "fill " + (w[0] - 2) + " " + (w[1] + 1) + " " + (w[2] - 2) + " " + (w[0] + 2) + " " + (w[1] + 4) + " " + (w[2] + 2) + " minecraft:air");
            tp(x, w[0] + 0.5, w[1] + 1, w[2] + 0.5, w[0] + 0.5, w[1] - 5, w[2] + 0.5);
            x.add((m, t) -> {
                double dx = m.player.getX() - (w[0] + 0.5), dz = m.player.getZ() - (w[2] + 0.5);
                if (dx * dx + dz * dz > 0.1 && t % 10 == 0) {
                    m.player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f", w[0] + 0.5, w[1] + 1, w[2] + 0.5));
                }
                m.player.setXRot(90f);
                if (t >= 200) {
                    problem("could not stay on the Kingdom Heart (at " + m.player.blockPosition().toShortString() + ")");
                    return true;
                }
                return t >= 20 && dx * dx + dz * dz <= 0.1;
            });
        });
        shot(s, "keep-blueprint-preview");
        // right-click sets the ghost down; then it slides a cell with the arrow keys (and back), and right-click builds
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        });
        waitFor(s, "the blueprint ghost to be set down", com.dominiontrademarketing.kingdomcore.client.KingdomPreview::isPinned, 60);
        run(s, () -> net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.dominiontrademarketing.kingdomcore.network.KingdomActionPayload(
                com.dominiontrademarketing.kingdomcore.network.KingdomActionPayload.BLUEPRINT, com.dominiontrademarketing.kingdomcore.kingdom.Blueprints.LEFT)));
        waitTicks(s, 15);
        shot(s, "keep-blueprint-moved");
        run(s, () -> net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.dominiontrademarketing.kingdomcore.network.KingdomActionPayload(
                com.dominiontrademarketing.kingdomcore.network.KingdomActionPayload.BLUEPRINT, com.dominiontrademarketing.kingdomcore.kingdom.Blueprints.RIGHT)));
        waitTicks(s, 15);
        check(s, () -> com.dominiontrademarketing.kingdomcore.client.KingdomPreview.isPinned() ? null : "the blueprint ghost came loose after moving it");
        run(s, () -> {
            chatMark = CHAT.size();
            Minecraft mc = Minecraft.getInstance();
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        });
        waitFor(s, "the Keep to start building", () -> chatSince().contains("Building the Keep"), 100);
        waitTicks(s, 400);
        // the player stood inside the Keep's footprint while it went up: the builders send them out of the front gate,
        // never into a wall, an attic or the watchtower (play test 2026-12-18)
        check(s, () -> {
            var p = Minecraft.getInstance().player;
            if (p.isInWall()) return "the Keep walled the player in";
            if (Math.floorDiv(p.getBlockX(), 16) == Math.floorDiv(w[0], 16) && Math.floorDiv(p.getBlockZ(), 16) == Math.floorDiv(w[2], 16))
                return "the player was left inside the Keep while it was built (at " + p.blockPosition().toShortString() + ")";
            return null;
        });
        shot(s, "keep-builders-moved-you");
        later(s, x -> {
            Minecraft mc = Minecraft.getInstance();
            int gy = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, w[0], w[2] + 30);
            tp(x, w[0] + 0.5, gy + 8, w[2] + 30.5, w[0] + 0.5, w[1] + 4, w[2] + 0.5);
        });
        shot(s, "keep-built");
        // the clan's crest hangs over the Keep's door as soon as the King picks one (beside the Heart's crystal: two item displays)
        cmd(s, "kingdom clan crest lion");
        waitFor(s, "the crest banner over the Keep's door", () -> {
            Minecraft mc = Minecraft.getInstance();
            int n = 0;
            for (var e : mc.level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.Display.ItemDisplay && e.distanceToSqr(w[0] + 0.5, w[1], w[2] + 0.5) < 400) n++;
            }
            return n >= 2;
        }, 200);
        later(s, x -> tp(x, w[0] + 0.5, w[1] + 2, w[2] + 11.5, w[0] + 0.5, w[1] + 3.5, w[2] + 0.5));
        shot(s, "keep-crest");
        // inside the hall: room to walk round the Heart, standing up
        later(s, x -> {
            Minecraft mc = Minecraft.getInstance();
            net.minecraft.core.BlockPos heart = null;
            var at = new net.minecraft.core.BlockPos(w[0], w[1], w[2]);
            for (var p : net.minecraft.core.BlockPos.betweenClosed(at.offset(-28, -12, -28), at.offset(28, 12, 28))) {
                if (com.dominiontrademarketing.kingdomcore.kingdom.HeartPedestal.isHeart(mc.level.getBlockState(p))) {
                    heart = p.immutable();
                    break;
                }
            }
            if (heart == null) {
                problem("no Kingdom Heart in the Keep");
                return;
            }
            net.minecraft.core.BlockPos h = heart;
            tp(x, h.getX() + 2.5, h.getY(), h.getZ() + 2.5, h.getX() + 0.5, h.getY() + 0.5, h.getZ() + 0.5);
            check(x, () -> {
                var lvl = Minecraft.getInstance().level;
                var feet = Minecraft.getInstance().player.blockPosition();
                if (Minecraft.getInstance().player.isInWall()) return "inside the Keep's hall: standing in a wall at " + feet.toShortString();
                for (int up = 0; up < 3; up++) {
                    if (!lvl.getBlockState(feet.above(up)).getCollisionShape(lvl, feet.above(up)).isEmpty())
                        return "the Keep's hall is cramped: no headroom " + up + " above " + feet.toShortString();
                }
                return null;
            });
        });
        shot(s, "keep-inside");
        cmd(s, "kingdom admin clan settier playtesters 2");
        check(s, () -> chatSince().isEmpty() ? null : (chatSince().toLowerCase(Locale.ROOT).contains("can't") ? "Keep: " + chatSince() : null));
        cmd(s, "kingdom clan npc hire steward");
        waitTicks(s, 100);
        s.add((mc, t) -> {
            NpcEntity steward = nearestNpc(mc, "Steward", 64);
            if (steward == null && t < 300) return false;
            if (steward == null) {
                problem("no Steward appeared at the Keep (chat: " + chatSince() + ")");
                return true;
            }
            List<Step> more = new ArrayList<>();
            var sp = steward.blockPosition();
            tp(more, sp.getX() + 2.5, sp.getY(), sp.getZ() + 0.5, sp.getX() + 0.5, sp.getY() + 1.5, sp.getZ() + 0.5);
            more.add((m, u) -> {
                // the Keep's builders can move the Steward (and us) while it goes up: follow it for a while
                NpcEntity st = nearestNpc(m, "Steward", 4);
                if (st != null) {
                    m.gameMode.interact(m.player, st, InteractionHand.MAIN_HAND);
                    return true;
                }
                if (u >= 400) {
                    NpcEntity far = nearestNpc(m, "Steward", 128);
                    problem("lost the Steward" + (far == null ? "" : " (it is at " + far.blockPosition().toShortString() + ")"));
                    return true;
                }
                if (u % 60 == 0) {
                    NpcEntity far = nearestNpc(m, "Steward", 128);
                    if (far != null) m.player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing %.1f %.1f %.1f",
                            far.getX() + 2, far.getY(), far.getZ(), far.getX(), far.getY() + 1.5, far.getZ()));
                }
                return false;
            });
            waitFor(more, "a screen from the Steward", () -> Minecraft.getInstance().screen != null, 100);
            layout(more, "Steward");
            shot(more, "steward");
            close(more);
            insert(more);
            return true;
        });
        keyScreen(s, "key.kingdom_core.open_kingdom_book", "KingdomScreen", "kingdom-book");
        // every tab of the book at the person's GUI scale (4 on 1920x1080) and the smaller ones: nothing may cross the
        // spine, run off a page or sit under the footer (play test 2026-12-18: "Ui is bad")
        for (String tab : new String[] {"kingdom", "build", "buildings", "treasury"}) bookTab(s, tab, "kingdom-book-" + tab, new int[] {4, 3, 2});
        cmd(s, "kingdom admin raid playtesters");
        // kingdom raids are called sieges in game now (the admin command keeps the old name)
        waitFor(s, "the siege to start", () -> chatSince().toLowerCase(Locale.ROOT).contains("siege"), 100);
        // the admin raid keeps the players' warning (120 seconds by default) before the first wave
        waitFor(s, "raiders to arrive", () -> {
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.monster.Enemy) return true;
            }
            return false;
        }, 20 * 200);
        waitTicks(s, 100);
        shot(s, "raid");
        check(s, () -> {
            int raiders = 0;
            for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.monster.Enemy) raiders++;
            }
            note("hostiles in view during the raid: " + raiders);
            return raiders == 0 ? "no raiders showed up (chat: " + chatSince() + ")" : null;
        });
    }

    // ------------------------------------------------------------ building blocks

    private static double[] mountStart = {0, 0};

    /** Claim the free horse at the Stablemaster, whistle (you're put on it), ride forward, open the journal, whistle it home. */
    private static void mounts(List<Step> s) {
        JsonObject npcs = world.getAsJsonObject("npcs");
        if (!npcs.has(NpcManager.Role.STABLEMASTER.id())) {
            problem("no Stablemaster in town");
            return;
        }
        int[] p = arr(npcs.getAsJsonArray(NpcManager.Role.STABLEMASTER.id()));
        talkTo(s, "Stablemaster", p);
        run(s, () -> {
            chatMark = CHAT.size();
            AbstractWidget b = widget(Minecraft.getInstance().screen, l -> l.startsWith("Claim"));
            if (b != null) clickWidget(b);
            else note("Stablemaster: no Claim button (buttons: " + widgetsText(Minecraft.getInstance().screen) + ")");
        });
        waitTicks(s, 30);
        layout(s, "Stablemaster after claiming");
        shot(s, "stablemaster-claimed");
        // Stable upgrade bought at the Stablemaster (the bot has plenty of coins)
        cmd(s, "kingdom mount upgrade saddlebags");
        waitTicks(s, 10);
        layout(s, "Stablemaster after an upgrade");
        close(s);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "riding the whistled mount", () -> Minecraft.getInstance().player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity, 100);
        cmd(s, "kingdom mount bags");
        waitFor(s, "the saddlebags screen", () -> Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen, 60);
        shot(s, "mount-saddlebags");
        close(s);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.player.setYRot(mc.player.getYRot() + 180f);
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            mountStart = new double[] {mc.player.getX(), mc.player.getZ()};
        });
        shot(s, "mount-whistled");
        run(s, () -> Minecraft.getInstance().options.keyUp.setDown(true));
        waitTicks(s, 50);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.keyUp.setDown(false);
            double dx = mc.player.getX() - mountStart[0], dz = mc.player.getZ() - mountStart[1];
            double moved = Math.sqrt(dx * dx + dz * dz);
            note(String.format(Locale.ROOT, "rode %.1f blocks in 2.5 seconds", moved));
            if (moved < 1) problem("the mount didn't move when riding forward");
            if (!(mc.player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity)) problem("thrown off the mount while riding");
        });
        shot(s, "mount-riding");
        ridingHudCheck(s);
        // tap jump (no charge meter): one short press jumps at once
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mountStart = new double[] {mc.player.getY(), mc.player.getY()};
            mc.options.keyJump.setDown(true);
        });
        waitTicks(s, 2);
        run(s, () -> Minecraft.getInstance().options.keyJump.setDown(false));
        waitFor(s, "the mount to jump on a tap of jump", () -> {
            double y = Minecraft.getInstance().player.getY();
            mountStart[1] = Math.max(mountStart[1], y);
            return y - mountStart[0] > 1.0;
        }, 30);
        waitTicks(s, 25);
        run(s, () -> note(String.format(Locale.ROOT, "tap jump rose %.1f blocks", mountStart[1] - mountStart[0])));
        run(s, () -> Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
        // the "stays put" setting keeps each mount standing for the pictures below (default: home 3s after stepping off)
        cmd(s, "kingdom mount stay on");
        waitTicks(s, 5);
        close(s);
        cmd(s, "kingdom mount journal");
        waitFor(s, "the Mount Journal", () -> Minecraft.getInstance().screen instanceof DialogScreen, 60);
        layout(s, "Mount Journal");
        shot(s, "mount-journal");
        close(s);
        // every mount with its own model: switch to it while riding, look at it from behind and from the side
        // Out of the Stable (its walls filled the pictures): a stone platform in the sky right above it, so the mount
        // left in the Stable stays within reach (choosing another one swaps it) and no wild enemy gets near.
        int[] yard = {p[0], p[1] + 30, p[2]};
        int yx1 = yard[0] - 10, yx2 = yard[0] + 10, yz1 = yard[2] - 14, yz2 = yard[2] + 6;
        fillYard(s, yx1, yx2, yard[1] - 1, yz1, yz2, 1);
        cmd(s, "time set noon");
        tp(s, yard[0] + 0.5, yard[1], yard[2] + 2.5, yard[0] + 0.5, yard[1] + 1, yard[2] - 12);
        // the mount waits down in the Stable: whistle it up (choosing another one below then swaps it while riding)
        cmd(s, "kingdom mount whistle");
        waitFor(s, "riding on the sky platform", () -> Minecraft.getInstance().player.isPassenger(), 100);
        // (Roost flyers too: an operator's give keeps them without a clan Roost.) The Cinder Drake stays last for the flight test.
        for (String m : List.of("trail_horse", "swift_courser", "war_charger", "moss_wolf", "thorn_boar", "ridge_ram", "dune_strider", "ghost_stag", "pale_dire_wolf",
                "roost_stone", "roost_sylvan", "roost_dwarven", "roost_dread", "roost_arcane", "cinder_drake")) {
            cmd(s, "kingdom mount give @s " + m);
            cmd(s, "kingdom mount choose " + m);
            close(s);
            waitFor(s, "riding the " + m, () -> Minecraft.getInstance().player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity me
                    && me.getType().toShortString().equals("mount_" + m), 100);
            // the riding HUD in first person: a horse holds jump (charge bar), the drake shows its wings
            if (m.equals("trail_horse") || m.equals("cinder_drake")) {
                if (m.equals("trail_horse")) run(s, () -> Minecraft.getInstance().options.keyJump.setDown(true));
                waitTicks(s, 10);
                ridingHudCheck(s);
                shot(s, "hud-riding-" + m);
                if (m.equals("trail_horse")) run(s, () -> Minecraft.getInstance().options.keyJump.setDown(false));
                waitTicks(s, 20);
            }
            // the rider on it, seen from the front (seat height and size check)
            run(s, () -> {
                Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                Minecraft.getInstance().options.hideGui = true;
            });
            waitTicks(s, 8);
            shot(s, "mount-" + m + "-ridden");
            run(s, () -> {
                Minecraft.getInstance().options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                Minecraft.getInstance().options.hideGui = false;
            });
            // step off and look at it with the HUD hidden, so the model itself is on the picture
            run(s, () -> Minecraft.getInstance().options.keyShift.setDown(true));
            waitTicks(s, 6);
            run(s, () -> Minecraft.getInstance().options.keyShift.setDown(false));
            waitFor(s, "off the " + m, () -> !Minecraft.getInstance().player.isPassenger(), 40);
            // put the mount a few blocks ahead along the street (where the bot rode, so it's clear) and face it
            cmd(s, "execute as @s at @s run tp @e[type=kingdom_core:mount_" + m + ",limit=1,sort=nearest] ^ ^ ^" + (m.equals("roost_dread") || m.equals("roost_arcane") || m.equals("cinder_drake") ? 6 : m.startsWith("roost_") || m.equals("pale_dire_wolf") ? 5 : 4) + " -40 0");
            // (turned three quarters toward the camera; give its body a moment to follow)
            waitTicks(s, 25);
            cmd(s, "tp @s ~ ~ ~ facing entity @e[type=kingdom_core:mount_" + m + ",limit=1,sort=nearest] feet");
            waitTicks(s, 10);
            run(s, () -> Minecraft.getInstance().options.hideGui = true);
            waitTicks(s, 4);
            shot(s, "mount-" + m);
            run(s, () -> Minecraft.getInstance().options.hideGui = false);
        }
        // flying: on the Cinder Drake (the last one above, standing nearby), hold jump to climb, let go to glide down.
        // Up to open sky first: the Stable may be under a roof, where a flyer can't climb.
        cmd(s, "execute at @s positioned over motion_blocking run tp @e[type=kingdom_core:mount_cinder_drake,limit=1,sort=nearest] ~ ~ ~");
        cmd(s, "execute at @s positioned over motion_blocking run tp @s ~ ~ ~");
        waitTicks(s, 10);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "on the Cinder Drake", () -> Minecraft.getInstance().player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity me && me.flies(), 60);
        // standing still on a flyer: it must stay "on the ground" every tick. It used to flip in and out of the air
        // every other tick, which snapped its wings between the flying and the standing pose.
        waitTicks(s, 20);
        run(s, () -> standStill = new int[] {0, 0});
        waitFor(s, "standing still on the Cinder Drake for 3 seconds", () -> {
            net.minecraft.world.entity.Entity v = Minecraft.getInstance().player.getVehicle();
            standStill[0]++;
            if (v == null || !v.onGround() || (v instanceof com.dominiontrademarketing.kingdomcore.mount.GeoMountEntity g && g.airborne())) standStill[1]++;
            return standStill[0] >= 60;
        }, 200);
        run(s, () -> {
            if (standStill[1] > 2) problem("standing still, the Cinder Drake counted as in the air on " + standStill[1] + " of 60 ticks (its wings jump between flying and standing)");
            else note("stood still on the Cinder Drake for 3 seconds: on the ground the whole time, wings folded");
        });
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mountStart = new double[] {mc.player.getY(), 0};
            mc.options.keyJump.setDown(true);
            mc.options.keyUp.setDown(true);
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
        });
        waitTicks(s, 40);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.keyJump.setDown(false);
            double climbed = mc.player.getY() - mountStart[0];
            note(String.format(Locale.ROOT, "climbed %.1f blocks in 2 seconds of holding jump", climbed));
            if (climbed < 3) problem("the Cinder Drake didn't climb when holding jump (" + climbed + " blocks)");
            mountStart[1] = mc.player.getY();
        });
        shot(s, "mount-flying");
        waitTicks(s, 120); // gliding for 6 seconds: the server must not kick for "flying"
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.keyUp.setDown(false);
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if (mc.getConnection() == null) problem("disconnected while gliding");
            else if (!(mc.player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity)) problem("fell off while gliding");
            else note(String.format(Locale.ROOT, "glided down %.1f blocks", mountStart[1] - mc.player.getY()));
        });
        // whistle with the mount standing nearby: it comes over and you're on it; whistle again: it goes home
        cmd(s, "kingdom mount whistle");
        waitFor(s, "the mount to go home after the flight", () -> !Minecraft.getInstance().player.isPassenger(), 60);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "back on the mount", () -> Minecraft.getInstance().player.isPassenger(), 60);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "the mount to go home", () -> !Minecraft.getInstance().player.isPassenger(), 60);
        // default setting: step off and the mount goes home by itself 3 seconds later. First to the main gate road
        // (open sky, 9 wide): where the glide ends, and even its take-off spot, depend on the town's layout
        run(s, () -> {
            int[] sp = pos("spawn");
            var at = Minecraft.getInstance().player.position();
            glideEnd = new double[] {at.x, at.y, at.z};
            KingdomCore.LOGGER.info("{}glide ended at {}, going to the main gate road", PREFIX, at);
            Minecraft.getInstance().player.connection.sendCommand(
                    String.format(Locale.ROOT, "tp @s %.1f %d %.1f", sp[0] + 0.5, sp[1], sp[2] + 0.5));
        });
        waitTicks(s, 10);
        cmd(s, "kingdom mount stay off");
        waitTicks(s, 5);
        close(s);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "riding before stepping off", () -> Minecraft.getInstance().player.isPassenger(), 60);
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(true));
        waitTicks(s, 6);
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(false));
        waitFor(s, "off the mount", () -> !Minecraft.getInstance().player.isPassenger(), 40);
        waitFor(s, "the mount to go home 3s after stepping off", () -> {
            Minecraft mc = Minecraft.getInstance();
            for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity && e.distanceTo(mc.player) < 24) return false;
            }
            return true;
        }, 140);
        // back where the glide ended: standing on the main gate puts "You" over the gate's name on the town map,
        // which the menu's readability check (a later section) rightly calls overlapping text
        run(s, () -> Minecraft.getInstance().player.connection.sendCommand(
                String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f", glideEnd[0], glideEnd[1], glideEnd[2])));
        waitTicks(s, 10);
        waterCrossing(s);
    }

    /**
     * Water: a glass tank of deep water high above town (nothing of the town is touched). Drop in, whistle while
     * swimming: the mount must rise and stand ON the water, then trot across it at land speed. Step off: the rider
     * swims with the strong-swimmer bonus. The tank is removed again.
     */
    private static double[] waterHome = {0, 0, 0};

    private static void waterCrossing(List<Step> s) {
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            waterHome = new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()};
        });
        cmd(s, "execute at @s run fill ~-4 244 ~-4 ~4 254 ~40 glass");
        cmd(s, "execute at @s run fill ~-3 245 ~-3 ~3 254 ~39 water");
        cmd(s, "tp @s ~ 255.2 ~ 0 10");
        waitFor(s, "swimming in the test tank", () -> Minecraft.getInstance().player.isInWater(), 60);
        waitTicks(s, 10);
        cmd(s, "kingdom mount whistle");
        waitFor(s, "on the mount in deep water", () -> Minecraft.getInstance().player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity, 60);
        waitFor(s, "the mount standing on the water", () -> {
            net.minecraft.world.entity.Entity m = Minecraft.getInstance().player.getVehicle();
            return m != null && m.onGround() && m.getY() > 254.3;
        }, 80);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            net.minecraft.world.entity.Entity m = mc.player.getVehicle();
            if (m == null) problem("thrown off the mount in deep water");
            else note(String.format(Locale.ROOT, "mount stands on the water at y %.2f (water top 254.89)", m.getY()));
            if (mc.player.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)) problem("the rider's head is under water while mounted");
            mc.player.setYRot(0f);
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            mountStart = new double[] {mc.player.getX(), mc.player.getZ()};
            mc.options.keyUp.setDown(true);
        });
        waitTicks(s, 50);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.keyUp.setDown(false);
            double dx = mc.player.getX() - mountStart[0], dz = mc.player.getZ() - mountStart[1];
            double moved = Math.sqrt(dx * dx + dz * dz);
            note(String.format(Locale.ROOT, "rode %.1f blocks across water in 2.5 seconds (a swimming horse manages ~3)", moved));
            if (moved < 8) problem(String.format(Locale.ROOT, "the mount only crossed %.1f blocks of water in 2.5 seconds", moved));
            if (!(mc.player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity)) problem("thrown off the mount while crossing water");
        });
        shot(s, "mount-on-water");
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(true));
        waitTicks(s, 6);
        run(s, () -> Minecraft.getInstance().options.keyShift.setDown(false));
        waitFor(s, "off the mount, in the water", () -> !Minecraft.getInstance().player.isPassenger(), 40);
        waitTicks(s, 10);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            double swim = mc.player.getAttributeValue(net.neoforged.neoforge.common.NeoForgeMod.SWIM_SPEED);
            note(String.format(Locale.ROOT, "swim speed on the client: x%.2f", swim));
            if (swim < 1.5) problem("no strong-swimmer bonus on the client (swim speed x" + swim + ")");
        });
        cmd(s, "execute at @s run fill ~-12 244 ~-44 ~12 254 ~44 air replace water");
        cmd(s, "execute at @s run fill ~-12 244 ~-44 ~12 254 ~44 air replace glass");
        run(s, () -> Minecraft.getInstance().player.connection.sendCommand(
                String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f", waterHome[0], waterHome[1], waterHome[2])));
        waitTicks(s, 20);
        farWhistle(s);
    }

    private static double[] glideEnd = {0, 0, 0};

    /**
     * How much a player can see ("the lighting can be a little off, its hard to actually see things", 2026-12-18). Looks at
     * the town at noon and midnight, the wilds at midnight and a cave room without and with a torch, and measures how bright
     * the ground half of each picture is. Each place is measured at Minecraft's 50% brightness too (what the game had
     * before {@link Brightness}), so the report shows the difference. Runs with the pack's shaders when the play test
     * has them (Build, "playtest_shaders").
     */
    private static void lighting(List<Step> s) {
        later(s, x -> {
            int[] sp = pos("spawn");
            int[] c = pos("center");
            Minecraft mc0 = Minecraft.getInstance();
            check(x, () -> mc0.options.gamma().get() >= Brightness.BRIGHT ? null
                    : "the game didn't start on Bright (brightness " + mc0.options.gamma().get() + ")");
            run(x, () -> note("shaders: " + (shadersOn() ? "on (the pack's Complementary settings)" : "off (plain Minecraft light)")));
            cmd(x, "ride @s dismount");
            cmd(x, "weather clear");
            cmd(x, "time set noon");
            tp(x, c[0] + 0.5, c[1] + 2, c[2] + 0.5, c[0], c[1] + 2, c[2] - 20);
            waitTicks(x, 200); // the town has to be drawn first: a picture taken at once showed only sky
            lightShot(x, "town-noon", LIGHT_MIN_DAY);
            cmd(x, "time set midnight");
            waitTicks(x, 60);
            lightShot(x, "town-midnight", LIGHT_MIN_NIGHT);
            // outside the main gate, looking away from town: no lamps, only the moon
            int dz = Integer.signum(sp[2] - c[2]) == 0 ? 1 : Integer.signum(sp[2] - c[2]);
            cmd(x, "spreadplayers " + sp[0] + " " + (sp[2] + dz * 90) + " 0 4 false @s");
            waitTicks(x, 100);
            waitFor(x, "the land outside the gate", PlaytestClient::landLoaded, 20 * 60);
            cmd(x, "execute at @s run tp @s ~ ~ ~ facing ~ ~-1 ~" + (dz * 20));
            waitTicks(x, 200);
            // only a picture and a number for the report: the spot is random, so a tree or a slope in view moved the
            // average between 32 and 52 on the same code (it failed an unrelated pull request once, 2026-12-18)
            lightShot(x, "wilds-midnight", LIGHT_NOT_CHECKED);
            int rx = c[0], ry = Math.min(c[1] + 120, 300), rz = c[2];
            // go there first, flying: things can only be built where the world is loaded
            cmd(x, "gamemode spectator");
            tp(x, rx + 0.5, ry + 1, rz + 4.5, rx + 0.5, ry + 1.5, rz - 6);
            // the checked night picture: the same grass field and wall every run, high above the town's lamps, moon only
            cmd(x, "fill " + (rx - 12) + " " + ry + " " + (rz - 12) + " " + (rx + 12) + " " + ry + " " + (rz + 12) + " minecraft:grass_block");
            cmd(x, "fill " + (rx - 12) + " " + (ry + 1) + " " + (rz - 10) + " " + (rx + 12) + " " + (ry + 4) + " " + (rz - 10) + " minecraft:cobblestone");
            cmd(x, "gamemode survival");
            tp(x, rx + 0.5, ry + 1, rz + 6.5, rx + 0.5, ry + 1.5, rz - 10);
            waitTicks(x, 100);
            lightShot(x, "open-ground-midnight", LIGHT_MIN_NIGHT);
            cmd(x, "time set noon");
            // a closed stone room in the same place: no sky light and no lamp, like a cave before you place a torch
            cmd(x, "gamemode spectator");
            tp(x, rx + 0.5, ry + 1, rz + 4.5, rx + 0.5, ry + 1.5, rz - 6);
            cmd(x, "fill " + (rx - 12) + " " + ry + " " + (rz - 12) + " " + (rx + 12) + " " + (ry + 4) + " " + (rz + 12) + " minecraft:air");
            cmd(x, "fill " + (rx - 6) + " " + ry + " " + (rz - 6) + " " + (rx + 6) + " " + (ry + 6) + " " + (rz + 6) + " minecraft:stone hollow");
            cmd(x, "fill " + (rx - 5) + " " + ry + " " + (rz - 5) + " " + (rx + 5) + " " + ry + " " + (rz + 5) + " minecraft:stone_bricks");
            cmd(x, "fill " + (rx - 5) + " " + (ry + 1) + " " + (rz - 6) + " " + (rx + 5) + " " + (ry + 5) + " " + (rz - 6) + " minecraft:oak_planks");
            cmd(x, "fill " + (rx - 2) + " " + (ry + 1) + " " + (rz - 4) + " " + (rx - 2) + " " + (ry + 2) + " " + (rz - 4) + " minecraft:mossy_cobblestone");
            cmd(x, "setblock " + (rx + 2) + " " + (ry + 1) + " " + (rz - 4) + " minecraft:chest");
            cmd(x, "gamemode survival");
            tp(x, rx + 0.5, ry + 1, rz + 4.5, rx + 0.5, ry + 1.5, rz - 6);
            check(x, () -> Minecraft.getInstance().level.getBrightness(net.minecraft.world.level.LightLayer.SKY, Minecraft.getInstance().player.blockPosition()) == 0
                    && Minecraft.getInstance().level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, Minecraft.getInstance().player.blockPosition()) == 0
                    ? null : "the test room isn't dark (the room wasn't built or we aren't in it)");
            waitTicks(x, 100);
            lightShot(x, "cave-room-unlit", LIGHT_MIN_CAVE);
            // a torch in the hand must light the room too (LambDynamicLights without shaders, the shader's own held light with)
            cmd(x, "item replace entity @s weapon.offhand with minecraft:torch");
            waitTicks(x, 40);
            lightShot(x, "cave-room-held-torch", LIGHT_MIN_CAVE);
            check(x, () -> LIGHT_SEEN.getOrDefault("cave-room-held-torch", 0.0) >= LIGHT_SEEN.getOrDefault("cave-room-unlit", 0.0) + 5 ? null
                    : "a held torch doesn't light the room (brightness " + LIGHT_SEEN.get("cave-room-held-torch") + " with it, "
                            + LIGHT_SEEN.get("cave-room-unlit") + " without)");
            cmd(x, "item replace entity @s weapon.offhand with minecraft:air");
            cmd(x, "setblock " + (rx + 4) + " " + (ry + 1) + " " + rz + " minecraft:torch");
            waitTicks(x, 40);
            lightShot(x, "cave-room-one-torch", LIGHT_MIN_CAVE);
            oreWall(x, rx, ry, rz);
            tp(x, sp[0] + 0.5, sp[1], sp[2] + 0.5, c[0], c[1] + 4, c[2]);
            cmd(x, "fill " + (rx - 6) + " " + ry + " " + (rz - 6) + " " + (rx + 6) + " " + (ry + 6) + " " + (rz + 6) + " minecraft:air");
        });
    }

    /** Our ores, in the order of the picture {@code ore-wall} (left to right). */
    private static final String[] OUR_ORES = {"silver", "deepsteel", "ruby", "sapphire", "topaz", "jade", "onyx", "moonstone"};
    private static final String[] VANILLA_ORES = {"coal", "iron", "copper", "gold", "redstone", "lapis", "emerald", "diamond"};

    /**
     * Every ore a player can meet, side by side on the test room's back wall by torch light (picture {@code ore-wall}):
     * our ores below (in stone, and in deepslate above it), Minecraft's own above them. For checking by eye that no two
     * look alike with the server's texture pack; the shapes themselves are checked in OreLooksTest.
     */
    private static void oreWall(List<Step> s, int rx, int ry, int rz) {
        int z = rz - 6;
        for (int i = 0; i < 8; i++) {
            int bx = rx - 4 + i;
            String ours = OUR_ORES[i];
            String stone = ours.equals("deepsteel") ? "deepsteel_ore" : ours + "_ore";
            String deep = ours.equals("deepsteel") ? "deepsteel_ore" : "deepslate_" + ours + "_ore";
            cmd(s, "setblock " + bx + " " + (ry + 1) + " " + z + " kingdom_core:" + stone);
            cmd(s, "setblock " + bx + " " + (ry + 2) + " " + z + " kingdom_core:" + deep);
            cmd(s, "setblock " + bx + " " + (ry + 3) + " " + z + " minecraft:" + VANILLA_ORES[i] + "_ore");
            cmd(s, "setblock " + bx + " " + (ry + 4) + " " + z + " minecraft:deepslate_" + VANILLA_ORES[i] + "_ore");
        }
        cmd(s, "fill " + (rx - 5) + " " + (ry + 1) + " " + z + " " + (rx - 5) + " " + (ry + 2) + " " + z + " minecraft:stone");
        cmd(s, "fill " + (rx + 4) + " " + (ry + 1) + " " + z + " " + (rx + 5) + " " + (ry + 2) + " " + z + " minecraft:stone");
        cmd(s, "setblock " + (rx - 2) + " " + (ry + 1) + " " + (rz - 3) + " minecraft:torch");
        cmd(s, "setblock " + (rx + 2) + " " + (ry + 1) + " " + (rz - 3) + " minecraft:torch");
        tp(s, rx + 0.5, ry + 1, rz + 0.5, rx, ry + 3, z);
        waitTicks(s, 60);
        check(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            for (int i = 0; i < 8; i++) {
                String id = BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(new net.minecraft.core.BlockPos(rx - 4 + i, ry + 1, z)).getBlock()).getPath();
                if (!id.contains(OUR_ORES[i])) return "the ore wall has " + id + " where " + OUR_ORES[i] + " ore should be";
            }
            return null;
        });
        run(s, () -> Minecraft.getInstance().options.hideGui = true);
        waitTicks(s, 5);
        shot(s, "ore-wall");
        run(s, () -> Minecraft.getInstance().options.hideGui = false);
    }

    /**
     * Lowest brightness (0 to 255, average of the ground half of the picture) a place may have: by day, at night, and in a
     * room with no light at all. Under these a player can't tell the floor from a wall or see an enemy coming. With
     * shaders, without shaders. Measured 2026-12-18 with these settings: day 127 and 88, night (the test field) 46 and 33, unlit
     * room 32 with shaders; before them the wilds at night were 21 with shaders and an unlit room 11 without.
     */
    private static final double[] LIGHT_MIN_DAY = {90, 65}, LIGHT_MIN_NIGHT = {32, 24}, LIGHT_MIN_CAVE = {22, 20};
    /** For a place whose picture changes from run to run: reported, never failed. */
    private static final double[] LIGHT_NOT_CHECKED = {0, 0};
    /** Brightness measured per place in this run. */
    private static final Map<String, Double> LIGHT_SEEN = new java.util.HashMap<>();

    /** True when Iris is drawing the world with a shader pack. */
    private static boolean shadersOn() {
        try {
            Object api = Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getInstance").invoke(null);
            return (Boolean) api.getClass().getMethod("isShaderPackInUse").invoke(api);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Takes the picture {@code light-<name>} without the HUD and hand, at 50% brightness ({@code -at-50}) and at the
     * brightness the game ships with, and checks the second against {@code min} (shaders, no shaders).
     */
    private static void lightShot(List<Step> s, String name, double[] min) {
        run(s, () -> Minecraft.getInstance().options.hideGui = true);
        double[] old = new double[1];
        run(s, () -> Minecraft.getInstance().options.gamma().set(0.5));
        waitTicks(s, 30);
        run(s, () -> old[0] = measureLight("light-" + name + "-at-50")[0]);
        run(s, () -> Minecraft.getInstance().options.gamma().set(Brightness.BRIGHT));
        waitTicks(s, 30);
        run(s, () -> {
            double[] now = measureLight("light-" + name);
            double floor = min[shadersOn() ? 0 : 1];
            LIGHT_SEEN.put(name, now[0]);
            note(String.format(Locale.ROOT, "%s: brightness %.0f of 255, %.0f%% of the ground nearly black (at Minecraft's 50%% brightness: %.0f)",
                    name, now[0], now[1] * 100, old[0]));
            if (now[0] < floor) problem(String.format(Locale.ROOT, "%s is too dark to see: brightness %.0f, at least %.0f needed", name, now[0], floor));
            Minecraft.getInstance().options.hideGui = false;
        });
    }

    /** Saves the picture and returns {average brightness 0..255, share of nearly black pixels} of its lower half. */
    private static double[] measureLight(String name) {
        Minecraft mc = Minecraft.getInstance();
        String file = String.format(Locale.ROOT, "%02d-%s.png", ++shotCount, name);
        double sum = 0;
        int n = 0, black = 0;
        try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            for (int y = img.getHeight() / 2; y < img.getHeight(); y += 4) {
                for (int x = 0; x < img.getWidth(); x += 4) {
                    int p = img.getPixelRGBA(x, y);
                    double l = 0.2126 * (p & 0xFF) + 0.7152 * (p >> 8 & 0xFF) + 0.0722 * (p >> 16 & 0xFF);
                    sum += l;
                    n++;
                    if (l < 16) black++;
                }
            }
            Path dir = mc.gameDirectory.toPath().resolve("screenshots");
            Files.createDirectories(dir);
            img.writeToFile(dir.resolve(file));
            SHOTS.add(section + "|" + file);
        } catch (java.io.IOException e) {
            problem("couldn't save " + file + ": " + e);
        }
        return new double[] {n == 0 ? 0 : sum / n, n == 0 ? 0 : (double) black / n};
    }

    private static void section(List<Step> s, String name) {
        if (s == STEPS && index == 0 && !finished) SECTION_STARTS.add(Map.entry(name, s.size()));
        s.add((mc, t) -> {
            section = name;
            PROBLEMS.computeIfAbsent(name, k -> new ArrayList<>());
            chatMark = CHAT.size();
            KingdomCore.LOGGER.info("{}== {}", PREFIX, name);
            return true;
        });
    }

    private static void later(List<Step> s, Consumer<List<Step>> build) {
        s.add((mc, t) -> {
            List<Step> more = new ArrayList<>();
            build.accept(more);
            insert(more);
            return true;
        });
    }

    private static void insert(List<Step> more) {
        STEPS.addAll(index + 1, more);
    }

    /**
     * Turns the camera to the nearest block within {@code r} that matches, preferring one in plain sight (a ray from the
     * eyes reaches it). Notes what it faced; never a problem (pictures only).
     */
    private static void faceNearest(List<Step> s, String what, java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> match, int r) {
        run(s, () -> {
            var mc = Minecraft.getInstance();
            var p = mc.player;
            var lv = mc.level;
            net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
            net.minecraft.core.BlockPos best = null, bestSeen = null;
            double bd = Double.MAX_VALUE, bs = Double.MAX_VALUE;
            for (net.minecraft.core.BlockPos q : net.minecraft.core.BlockPos.betweenClosed(p.blockPosition().offset(-r, -r / 2, -r), p.blockPosition().offset(r, r / 2, r))) {
                if (!match.test(lv.getBlockState(q))) continue;
                double d = q.distToCenterSqr(eye);
                if (d < bd) {
                    bd = d;
                    best = q.immutable();
                }
                if (d < bs) {
                    var hit = lv.clip(new net.minecraft.world.level.ClipContext(eye, net.minecraft.world.phys.Vec3.atCenterOf(q),
                            net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
                    if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(q)) {
                        bs = d;
                        bestSeen = q.immutable();
                    }
                }
            }
            net.minecraft.core.BlockPos face = bestSeen != null ? bestSeen : best;
            if (face == null) {
                note("no " + what + " within " + r + " blocks to look at");
                return;
            }
            if (bestSeen == null) {
                // behind rock: stand in the open air a few blocks from it, where it is in sight (a 2026-12-19 cave-glow
                // shot faced a wall)
                net.minecraft.world.phys.Vec3 c = net.minecraft.world.phys.Vec3.atCenterOf(face);
                for (net.minecraft.core.BlockPos q : net.minecraft.core.BlockPos.betweenClosed(face.offset(-5, -3, -5), face.offset(5, 3, 5))) {
                    double dist = q.distToCenterSqr(c);
                    if (dist < 9 || !lv.getBlockState(q).isAir() || !lv.getBlockState(q.above()).isAir() || !lv.getBlockState(q.below()).isSolid()) continue;
                    net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(q.getX() + 0.5, q.getY() + 1.6, q.getZ() + 0.5);
                    var hit = lv.clip(new net.minecraft.world.level.ClipContext(from, c, net.minecraft.world.level.ClipContext.Block.OUTLINE,
                            net.minecraft.world.level.ClipContext.Fluid.NONE, p));
                    if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS && !hit.getBlockPos().equals(face)) continue;
                    p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f facing %.1f %.1f %.1f",
                            q.getX() + 0.5, q.getY(), q.getZ() + 0.5, c.x, c.y, c.z));
                    note("facing " + what + " at " + face.toShortString() + " from " + q.toShortString());
                    return;
                }
            }
            p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3.atCenterOf(face));
            note("facing " + what + " at " + face.toShortString() + (bestSeen != null ? " (in sight)" : " (behind rock)"));
        });
    }

    private static void run(List<Step> s, Runnable r) {
        s.add((mc, t) -> {
            r.run();
            return true;
        });
    }

    /** Kingdom Core key bindings that share a default key and modifier with another Kingdom Core binding, or null. */
    @javax.annotation.Nullable
    private static String keyClashes() {
        List<String> clashes = new java.util.ArrayList<>();
        net.minecraft.client.KeyMapping[] all = Minecraft.getInstance().options.keyMappings;
        for (net.minecraft.client.KeyMapping ours : all) {
            if (!ours.getName().startsWith("key.kingdom_core.") || ours.getDefaultKey().getValue() == -1) continue;
            for (net.minecraft.client.KeyMapping other : all) {
                if (other == ours || !other.getName().startsWith("key.kingdom_core.")) continue;
                if (!other.getDefaultKey().equals(ours.getDefaultKey()) || other.getDefaultKeyModifier() != ours.getDefaultKeyModifier()) continue;
                if (other.getName().compareTo(ours.getName()) < 0) continue; // each pair once
                clashes.add(ours.getName() + " = " + other.getName() + " (" + ours.getDefaultKey().getDisplayName().getString() + ")");
            }
        }
        // another mod's key on one of ours fires with it (Curios' G opened accessories on the companion key)
        for (net.minecraft.client.KeyMapping other : OtherModKeys.clashing(all)) {
            clashes.add(other.getName() + " (another mod) is on " + other.getTranslatedKeyMessage().getString());
        }
        return clashes.isEmpty() ? null : "key bindings clash: " + clashes;
    }

    /** The riding plate is drawn and sits clear above the armor and coin chips (person 2026-12-19: it overlapped them). */
    private static void ridingHudCheck(List<Step> s) {
        check(s, () -> {
            int[] m = VitalsHud.lastMountBox, c = VitalsHud.lastChipsBox;
            if (m == null) return "the riding HUD (mount health plate) wasn't drawn while riding";
            if (c == null) return null;
            note("riding plate " + java.util.Arrays.toString(m) + ", chips " + java.util.Arrays.toString(c));
            return m[3] + 2 > c[1] ? "the riding plate (bottom " + m[3] + ") touches the chips (top " + c[1] + ")" : null;
        });
    }

    private static void check(List<Step> s, java.util.function.Supplier<String> problemOrNull) {
        run(s, () -> {
            String p = problemOrNull.get();
            if (p != null) problem(p);
        });
    }

    private static void waitTicks(List<Step> s, int ticks) {
        s.add((mc, t) -> t >= ticks);
    }

    private static void waitFor(List<Step> s, String what, BooleanSupplier cond, int timeout) {
        s.add((mc, t) -> {
            if (cond.getAsBoolean()) return true;
            if (t >= timeout) {
                problem("timed out waiting for " + what + " (screen " + screenName() + ", chat: " + chatSince() + ")");
                return true;
            }
            return false;
        });
    }

    private static final java.util.Set<String> PLAYTEST_JEWELRY = java.util.Set.of("ruby_ring", "valor_amulet", "misers_charm");

    /** The play test's ring, amulet and charm in the player's Curios slots, as the client sees them. */
    private static List<String> wornAccessories() {
        List<String> out = new java.util.ArrayList<>();
        var p = Minecraft.getInstance().player;
        if (p == null) return out;
        top.theillusivec4.curios.api.CuriosApi.getCuriosInventory(p).ifPresent(h -> h
                .findCurios(st -> PLAYTEST_JEWELRY.contains(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()))
                .forEach(r -> out.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(r.stack().getItem()).getPath())));
        return out;
    }

    private static void cmd(List<Step> s, String command) {
        run(s, () -> {
            chatMark = CHAT.size();
            KingdomCore.LOGGER.info("{}/{}", PREFIX, command);
            Minecraft.getInstance().player.connection.sendCommand(command);
        });
        waitTicks(s, 6);
    }

    private static void tp(List<Step> s, double x, double y, double z, double fx, double fy, double fz) {
        cmd(s, String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing %.1f %.1f %.1f", x, y, z, fx, fy, fz));
        waitFor(s, "chunks at " + (int) x + " " + (int) z, () -> {
            Minecraft mc = Minecraft.getInstance();
            double dx = mc.player.getX() - x, dz = mc.player.getZ() - z;
            return dx * dx + dz * dz < 4 && mc.level.hasChunk(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4);
        }, 600);
        waitTicks(s, 60);
    }

    private static void talkTo(List<Step> s, String title, int[] p) {
        tp(s, p[0] + 2.5, p[1], p[2] + 0.5, p[0] + 0.5, p[1] + 1.5, p[2] + 0.5);
        s.add((mc, t) -> {
            NpcEntity npc = nearestNpc(mc, title, 10);
            if (npc == null && t < 200) return false;
            chatMark = CHAT.size();
            if (npc == null) {
                problem("couldn't find the " + title + " near " + p[0] + " " + p[1] + " " + p[2]);
                return true;
            }
            if (mc.player.distanceTo(npc) > 2.8) {
                mc.player.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing entity %s eyes",
                        npc.getX() + 1.5, npc.getY(), npc.getZ(), npc.getStringUUID()));
                return false;
            }
            mc.gameMode.interact(mc.player, npc, InteractionHand.MAIN_HAND);
            return true;
        });
        waitFor(s, "the " + title + "'s screen", () -> Minecraft.getInstance().screen != null, 100);
    }

    @Nullable
    private static NpcEntity nearestNpc(Minecraft mc, String title, double range) {
        NpcEntity best = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof NpcEntity n && n.getCustomName() != null && n.getCustomName().getString().equals(title)
                    && e.distanceTo(mc.player) <= range && (best == null || e.distanceTo(mc.player) < best.distanceTo(mc.player))) {
                best = n;
            }
        }
        return best;
    }

    private static void keyScreen(List<Step> s, String key, String expect, String shotName) {
        close(s);
        run(s, () -> chatMark = CHAT.size());
        press(s, key);
        waitFor(s, "a screen from " + key, () -> Minecraft.getInstance().screen != null, 60);
        check(s, () -> expect.isEmpty() || screenName().equals(expect) ? null : key + " opened " + screenName() + ", expected " + expect);
        layout(s, shotName);
        shot(s, shotName);
        close(s);
    }

    /** Opens a Kingdom Book tab, checks its layout at every test size, and screenshots it at each GUI scale given. */
    private static void bookTab(List<Step> s, String tab, String shotName, int[] scales) {
        close(s);
        cmd(s, "kingdom clan book " + tab);
        // 10 s: right after the Heart goes down the server is busy loading and building around it, and a clan run
        // that starts on cold chunks (targeted [clan] runs) took more than 3 s to answer the first open
        waitFor(s, "the Kingdom Book (" + tab + ")", () -> screenName().equals("KingdomScreen"), 200);
        layout(s, "Kingdom Book " + tab);
        for (int scale : scales) {
            run(s, () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.guiScale().set(scale);
                mc.resizeDisplay();
            });
            shot(s, shotName + "-gui" + scale);
        }
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            mc.options.guiScale().set(0);
            mc.resizeDisplay();
        });
        close(s);
    }

    /** The companion entity near the player (the bot is alone, so it is the bot's own), or null. */
    @Nullable
    private static com.dominiontrademarketing.kingdomcore.companion.CompanionEntity myCompanion() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity c && c.isAlive() && c.distanceTo(mc.player) < 24) return c;
        }
        return null;
    }

    private static void press(List<Step> s, String name) {
        run(s, () -> {
            for (KeyMapping k : Minecraft.getInstance().options.keyMappings) {
                if (k.getName().equals(name)) {
                    KeyMapping.click(k.getKey());
                    return;
                }
            }
            problem("no key mapping " + name);
        });
    }

    private static void click(List<Step> s, String what, Predicate<String> label) {
        run(s, () -> {
            chatMark = CHAT.size();
            AbstractWidget b = widget(Minecraft.getInstance().screen, label);
            if (b == null) problem("no '" + what + "' button on " + screenName() + " (buttons: " + widgetsText(Minecraft.getInstance().screen) + ")");
            else clickWidget(b);
        });
    }

    @Nullable
    private static AbstractWidget widget(@Nullable Screen screen, Predicate<String> label) {
        if (screen == null) return null;
        for (GuiEventListener c : screen.children()) {
            if (c instanceof AbstractWidget w && w.visible && w.active && label.test(w.getMessage().getString())) return w;
        }
        return null;
    }

    /** A usable button with this label, also one scrolled out of view in a long list. */
    private static AbstractWidget widgetAny(@Nullable Screen screen, Predicate<String> label) {
        if (screen == null) return null;
        for (GuiEventListener c : screen.children()) {
            if (c instanceof AbstractWidget w && w.active && label.test(w.getMessage().getString())) return w;
        }
        return null;
    }

    private static void clickWidget(AbstractWidget w) {
        Screen screen = Minecraft.getInstance().screen;
        double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
        if (screen != null) screen.mouseClicked(x, y, 0);
        else w.mouseClicked(x, y, 0);
    }

    /** Clicks the first inventory slot holding {@code item} on the open pouch screen. */
    private static void clickInvSlot(net.minecraft.world.item.Item item) {
        if (!(Minecraft.getInstance().screen instanceof PouchScreen p)) {
            problem("the pouch screen isn't open");
            return;
        }
        var inv = Minecraft.getInstance().player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (inv.items.get(i).getItem() != item) continue;
            int[] c = p.slotCentre(i);
            p.mouseClicked(c[0], c[1], 0);
            return;
        }
        problem("no " + item + " in the inventory to click");
    }

    private static String widgetsText(@Nullable Screen screen) {
        if (screen == null) return "none";
        List<String> out = new ArrayList<>();
        for (GuiEventListener c : screen.children()) {
            if (c instanceof AbstractWidget w) out.add(w.getMessage().getString());
        }
        return String.join(" | ", out);
    }

    /** The same layout check the boot check runs, on the live screen, at every common size; then back to the real size. */
    private static void layout(List<Step> s, String label) {
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            Screen screen = mc.screen;
            if (screen == null) {
                problem(label + ": no screen open to check");
                return;
            }
            List<String> problems = new ArrayList<>();
            try {
                for (int[] size : LayoutTest.SIZES) {
                    screen.init(mc, size[0], size[1]);
                    LayoutTest.check(screen, label, size[0], size[1], problems);
                }
            } catch (RuntimeException e) {
                KingdomCore.LOGGER.error("{}layout of {} threw", PREFIX, label, e);
                problems.add(label + " layout threw " + e);
            }
            // readability (docs/ui-design-system.md) at GUI scale 2, 3 and 4, with a picture of each in screenshots/
            for (int scale : Readability.SCALES) {
                Readability.Result r = Readability.check(mc, screen, "ui-" + label, scale, mc.gameDirectory.toPath().resolve("screenshots"));
                if (Readability.strict(screen)) problems.addAll(r.problems());
                else r.problems().forEach(p -> note("readability (not yet strict): " + p));
                r.notes().forEach(p -> note("readability: " + p));
            }
            screen.init(mc, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
            LayoutTest.check(screen, label, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(), problems);
            problems.forEach(PlaytestClient::problem);
        });
    }

    private static void close(List<Step> s) {
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof AbstractContainerScreen<?>) mc.player.closeContainer();
            else if (mc.screen != null) mc.setScreen(null);
        });
        waitTicks(s, 8);
    }

    private static void shot(List<Step> s, String name) {
        waitTicks(s, 12);
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            String file = String.format(Locale.ROOT, "%02d-%s.png", ++shotCount, name);
            Screenshot.grab(mc.gameDirectory, file, mc.getMainRenderTarget(), msg -> {});
            SHOTS.add(section + "|" + file);
            // HUD tracker text too long even for two lines (play test 2026-12-18: a cut "Done! Hand it in: quest log (")
            if (!HudLayer.CLIPPED.isEmpty()) problem(name + ": HUD tracker text doesn't fit: " + HudLayer.CLIPPED);
            HudLayer.CLIPPED.clear();
        });
    }

    // ------------------------------------------------------------ bookkeeping

    private static void onTick(ClientTickEvent.Post event) {
        if (finished) return;
        Minecraft mc = Minecraft.getInstance();
        totalTicks++;
        // the server offers its texture pack: say yes, like players are told to
        if (mc.screen instanceof ConfirmScreen cs && cs.getTitle().getString().toLowerCase(Locale.ROOT).contains("pack")) {
            AbstractWidget yes = widget(cs, l -> l.equalsIgnoreCase("Yes") || l.equalsIgnoreCase("Proceed"));
            if (yes != null) {
                note("accepted the server texture pack prompt");
                clickWidget(yes);
            }
            return;
        }
        if (totalTicks > MAX_TICKS) {
            problem("the play test ran out of time at step " + index);
            finish(mc);
            return;
        }
        if (index >= STEPS.size()) {
            finish(mc);
            return;
        }
        boolean done;
        try {
            done = STEPS.get(index).tick(mc, stepTicks++);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("{}step {} in '{}' threw", PREFIX, index, section, e);
            problem("step threw " + e);
            done = true;
        }
        if (done) {
            index++;
            stepTicks = 0;
        }
    }

    private static void onChat(ClientChatReceivedEvent event) {
        String text = event.getMessage().getString().replace('\n', ' ').trim();
        if (text.isEmpty()) return;
        CHAT.add(text);
        CHAT_BY_SECTION.computeIfAbsent(section, k -> new ArrayList<>()).add(text);
        KingdomCore.LOGGER.info("{}chat: {}", PREFIX, text);
    }

    private static String chatSince() {
        return chatMark >= CHAT.size() ? "" : String.join(" / ", CHAT.subList(Math.max(chatMark, CHAT.size() - 6), CHAT.size()));
    }

    private static void problem(String p) {
        PROBLEMS.computeIfAbsent(section, k -> new ArrayList<>()).add(p);
        KingdomCore.LOGGER.error("{}FAIL in '{}': {}", PREFIX, section, p);
    }

    /** Strong red pixels on screen in a box around the enemy the name plate is on (below the plate), or -1. */
    private static int redAroundTarget() {
        Minecraft mc = Minecraft.getInstance();
        var e = TargetPlate.pick(mc);
        if (e == null) return -1;
        var rt = mc.getMainRenderTarget();
        int w = rt.width, h = rt.height;
        float[] head = WorldToScreen.project(e.position().add(0, e.getBbHeight(), 0), w, h);
        float[] feet = WorldToScreen.project(e.position(), w, h);
        if (head == null || feet == null) return -1;
        float tall = Math.max(8, feet[1] - head[1]);
        int x0 = Math.max(0, Math.round(head[0] - tall * 0.6f)), x1 = Math.min(w - 1, Math.round(head[0] + tall * 0.6f));
        int y0 = Math.max(0, Math.round(head[1] - tall * 0.05f)), y1 = Math.min(h - 1, Math.round(feet[1] + tall * 0.1f));
        int n = 0;
        try (com.mojang.blaze3d.platform.NativeImage img = Screenshot.takeScreenshot(rt)) {
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    int c = img.getPixelRGBA(x, y); // ABGR
                    int r = c & 0xFF, g = (c >> 8) & 0xFF, b = (c >> 16) & 0xFF;
                    if (r > 90 && r > 3 * g && r > 3 * b) n++; // the outline pass dims it to about (123, 20, 17)
                }
            }
        }
        return n;
    }

    /** Whether a shader pack (Iris) is on, for play test notes; "no Iris" when Iris isn't installed. */
    private static String shadersInUse() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object inst = api.getMethod("getInstance").invoke(null);
            return String.valueOf(api.getMethod("isShaderPackInUse").invoke(inst));
        } catch (ReflectiveOperationException | LinkageError e) {
            return "no Iris";
        }
    }

    private static void note(String n) {
        NOTES.computeIfAbsent(section, k -> new ArrayList<>()).add(n);
        KingdomCore.LOGGER.info("{}note: {}", PREFIX, n);
    }

    private static String screenName() {
        Screen s = Minecraft.getInstance().screen;
        return s == null ? "none" : s.getClass().getSimpleName();
    }

    private static boolean loadWorld() {
        try {
            if (!Files.exists(worldFile)) return false;
            world = JsonParser.parseString(Files.readString(worldFile, StandardCharsets.UTF_8)).getAsJsonObject();
            note("server ready: " + world);
            if (!world.has("allGates") || !world.get("allGates").getAsBoolean()) problem("not every boss gate was built: " + world.get("gates"));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int[] pos(String key) {
        return arr(world.getAsJsonArray(key));
    }

    /**
     * Whistling right after a long teleport (fast travel, /home, a boss gate): the mount must come AND stay. It used to answer
     * and then vanish a few seconds later, because the server lost track of it while the new area was still loading.
     */
    private static void farWhistle(List<Step> s) {
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            farHome = new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()};
        });
        int[] w = wild();
        int cx = w[0] + 60; // beside the enemy lookbook yard, not over it (a roof would darken its pictures)
        int y = w[1] + 40, x1 = cx - 6, x2 = cx + 6, z1 = w[2] - 30, z2 = w[2] + 4;
        cmd(s, "forceload add " + x1 + " " + z1 + " " + x2 + " " + z2);
        waitTicks(s, 60);
        fillYard(s, x1, x2, y - 1, z1, z2, 1);
        tp(s, cx + 0.5, y, w[2] + 0.5, cx + 0.5, y + 1, w[2] - 20);
        cmd(s, "forceload remove " + x1 + " " + z1 + " " + x2 + " " + z2);
        cmd(s, "kingdom mount whistle");
        // (the new area is still loading on both sides, so the client can take a few seconds to see itself in the saddle)
        waitFor(s, "riding after a long teleport", () -> Minecraft.getInstance().player.isPassenger(), 400);
        run(s, () -> {
            mountStart = new double[] {Minecraft.getInstance().player.getZ(), 0};
            Minecraft.getInstance().options.keyUp.setDown(true);
        });
        waitTicks(s, 20);
        run(s, () -> Minecraft.getInstance().options.keyUp.setDown(false));
        waitTicks(s, 120); // the old bug took the mount away 2 to 4 seconds after the whistle
        run(s, () -> {
            Minecraft mc = Minecraft.getInstance();
            double rode = Math.abs(mc.player.getZ() - mountStart[0]);
            if (!(mc.player.getVehicle() instanceof com.dominiontrademarketing.kingdomcore.mount.MountEntity)) problem("the mount whistled after a long teleport vanished from under its rider");
            else if (rode < 3) problem("the mount whistled after a long teleport barely moved (" + rode + " blocks)");
            else note(String.format(Locale.ROOT, "whistled after a long teleport, rode %.1f blocks and kept the mount", rode));
        });
        cmd(s, "kingdom mount whistle"); // send it home
        waitFor(s, "the mount to go home after the long teleport", () -> !Minecraft.getInstance().player.isPassenger(), 60);
        // and back to town, where the rest of the mount checks run
        run(s, () -> Minecraft.getInstance().player.connection.sendCommand(
                String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f", farHome[0], farHome[1], farHome[2])));
        waitTicks(s, 40);
    }

    private static double[] farHome = {0, 0, 0};
    private static int[] standStill = {0, 0};

    private static int[] wild() {
        if (world.has("wild")) return pos("wild");
        int[] c = pos("center");
        problem("the server found no wild spot for a clan; using 1200 blocks east of town");
        return new int[] {c[0] + 1200, c[1], c[2]};
    }

    private static int[] arr(JsonArray a) {
        return new int[] {a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()};
    }

    private static String modsLoaded() {
        List<String> ids = new ArrayList<>();
        for (String id : List.of("sodium", "xaerominimap", "xaeroworldmap", "twilightforest", "geckolib", "regions_unexplored", "lithostitched")) {
            ids.add(id + (net.neoforged.fml.ModList.get().isLoaded(id) ? "" : " (MISSING)"));
        }
        return "client mods: " + String.join(", ", ids);
    }

    private static void finish(Minecraft mc) {
        if (finished) return;
        finished = true;
        boolean pass = true;
        StringBuilder md = new StringBuilder("# Kingdom Core agent play test\n\n");
        JsonObject json = new JsonObject();
        JsonArray secs = new JsonArray();
        for (Map.Entry<String, List<String>> e : PROBLEMS.entrySet()) {
            boolean ok = e.getValue().isEmpty();
            pass &= ok;
            md.append("## ").append(ok ? "PASS" : "FAIL").append(" — ").append(e.getKey()).append("\n\n");
            for (String p : e.getValue()) md.append("- **Problem:** ").append(p).append('\n');
            for (String n : NOTES.getOrDefault(e.getKey(), List.of())) md.append("- ").append(n).append('\n');
            for (String sh : SHOTS) {
                if (sh.startsWith(e.getKey() + "|")) md.append("- screenshot `").append(sh.substring(e.getKey().length() + 1)).append("`\n");
            }
            List<String> chat = CHAT_BY_SECTION.getOrDefault(e.getKey(), List.of());
            if (!chat.isEmpty()) {
                md.append("\n<details><summary>chat (").append(chat.size()).append(")</summary>\n\n");
                for (String c : chat) md.append("    ").append(c).append('\n');
                md.append("\n</details>\n");
            }
            md.append('\n');
            JsonObject so = new JsonObject();
            so.addProperty("name", e.getKey());
            so.addProperty("pass", ok);
            JsonArray probs = new JsonArray();
            e.getValue().forEach(probs::add);
            so.add("problems", probs);
            JsonArray notes = new JsonArray();
            NOTES.getOrDefault(e.getKey(), List.of()).forEach(notes::add);
            so.add("notes", notes);
            secs.add(so);
            KingdomCore.LOGGER.info("{}{} {}", PREFIX, ok ? "PASS" : "FAIL", e.getKey());
        }
        if (!SKIPPED.isEmpty()) {
            md.append("## Skipped (this change doesn't touch them; main and the nightly run test every section)\n\n");
            for (String sk : SKIPPED) md.append("- ").append(sk).append('\n');
            md.append('\n');
        }
        JsonArray skipped = new JsonArray();
        SKIPPED.forEach(skipped::add);
        json.add("skipped", skipped);
        json.addProperty("pass", pass);
        json.add("sections", secs);
        JsonArray shots = new JsonArray();
        SHOTS.forEach(shots::add);
        json.add("screenshots", shots);
        try {
            File dir = mc.gameDirectory;
            Files.writeString(dir.toPath().resolve("playtest-report.md"), md.toString(), StandardCharsets.UTF_8);
            Files.writeString(dir.toPath().resolve("playtest-report.json"), new GsonBuilder().setPrettyPrinting().create().toJson(json), StandardCharsets.UTF_8);
        } catch (Exception e) {
            KingdomCore.LOGGER.error("{}couldn't write the report", PREFIX, e);
            pass = false;
        }
        KingdomCore.LOGGER.info("{}{}", PREFIX, pass ? "PASS" : "FAIL");
        if (mc.level != null) mc.level.disconnect();
        mc.stop();
    }
}
