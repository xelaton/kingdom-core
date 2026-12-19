package com.dominiontrademarketing.kingdomcore.travel;

import java.util.Map;

import javax.annotation.Nullable;

import com.dominiontrademarketing.kingdomcore.data.Clan;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.kingdom.Kingdoms;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

/**
 * The named places a player sees on Xaero's minimap and world map: the town and each of its buildings, each boss gate
 * once the boss before it is beaten (the Naga's from the start), their own clan kingdom, other clans' kingdoms and the
 * wild sites they found. "travel" names the fast travel point a place opens (right-click on the world map). Sent in the HUD sync as "landmarks"; the client puts them
 * on the maps (client/map). Play test 2026-12-17: "the map is serving 0 purpose unless nearby landmarks have names
 * on it and i can see whats around".
 */
public final class Landmarks {
    /** Kinds, which the client uses for colour, symbol and how far out the name is shown. */
    public static final String TOWN = "town", BUILDING = "building", GATE = "gate", KINGDOM = "kingdom", CLAN = "clan", TOWER = "tower", SITE = "site";

    private Landmarks() {}

    /**
     * The landmarks for a player. {@code town} is the cached town JSON from the HUD sync (origin, size and buildings
     * with "x", "y", "z" relative to the origin), or null before the town is placed.
     */
    public static JsonArray forPlayer(ServerPlayer player, @Nullable JsonObject town) {
        KingdomData data = KingdomData.get(player.server);
        PlayerRecord r = data.player(player.getUUID());
        JsonArray out = new JsonArray();
        if (town != null) {
            int ox = town.get("x").getAsInt(), oz = town.get("z").getAsInt();
            int oy = town.has("y") ? town.get("y").getAsInt() : 64;
            JsonObject t = entry("town", "Town", TOWN, ox + town.get("w").getAsInt() / 2, oy, oz + town.get("d").getAsInt() / 2, true);
            t.addProperty("travel", FastTravel.TOWN); // right-click on the map opens fast travel with this picked
            out.add(t);
            int i = 0;
            for (JsonElement e : town.getAsJsonArray("places")) {
                JsonObject p = e.getAsJsonObject();
                int y = p.has("y") ? p.get("y").getAsInt() : 0;
                out.add(entry("building_" + i++, p.get("name").getAsString(), BUILDING,
                        ox + p.get("x").getAsInt(), oy + y, oz + p.get("z").getAsInt(), true));
            }
        }
        for (Map.Entry<String, GlobalPos> e : FastTravel.orderedGates(player.server).entrySet()) {
            if (!FastTravel.gateRevealed(r, e.getKey())) continue; // hidden until the boss before it is beaten
            String id = FastTravel.GATE_PREFIX + e.getKey();
            boolean known = r.travelSpots.contains(id) || r.bossClears.contains(e.getKey());
            BlockPos g = e.getValue().pos();
            JsonObject gate = entry(id, Kingdoms.bossName(e.getKey()) + " Gate", GATE, g.getX(), g.getY(), g.getZ(), known);
            if (known) gate.addProperty("travel", id);
            out.add(gate);
        }
        // watchtowers the player has surveyed, and the wild sites a survey marked (wild/Watchtowers)
        for (var t : com.dominiontrademarketing.kingdomcore.wild.Watchtowers.towers(player.server)) {
            BlockPos door = com.dominiontrademarketing.kingdomcore.wild.Watchtowers.door(player.server, t);
            if (door == null || !r.travelSpots.contains(t.travelId())) continue;
            JsonObject tower = entry(t.travelId(), t.name(), TOWER, t.x(), door.getY(), t.z(), true);
            tower.addProperty("travel", t.travelId());
            out.add(tower);
        }
        java.util.Set<String> mappedSpots = new java.util.HashSet<>();
        for (String s : r.sitesMapped) {
            String[] p = s.split("\\|");
            if (p.length == 4) mappedSpots.add(p[1] + "_" + p[3]);
        }
        for (String key : r.sitesRevealed) {
            String[] f = key.split("\\|");
            if (f.length != 4) continue;
            try {
                int x = Integer.parseInt(f[1]), y = Integer.parseInt(f[2]), z = Integer.parseInt(f[3]);
                // found in person (its cache, or walked into): shown as known below
                if (mappedSpots.contains(x + "_" + z) || com.dominiontrademarketing.kingdomcore.wild.WildSites.visited(r, f[0], x, z)) continue;
                out.add(entry("site_" + x + "_" + z, com.dominiontrademarketing.kingdomcore.wild.WildSites.siteName(f[0]), SITE, x, y, z, false));
            } catch (NumberFormatException ignored) {
                // a bad entry: leave it off the map
            }
        }
        Clan own = data.clanOf(player.getUUID());
        for (Clan clan : data.clans().values()) {
            if (clan.heart == null || !"minecraft:overworld".equals(clan.heartDim)) continue;
            boolean mine = clan == own;
            JsonObject k = entry((mine ? "kingdom_" : "clan_") + clan.name, clan.name,
                    mine ? KINGDOM : CLAN, clan.heart.getX(), clan.heart.getY(), clan.heart.getZ(), true);
            if (mine) k.addProperty("travel", FastTravel.KINGDOM);
            out.add(k);
        }
        // wild sites this player found (wild/WildSites.discover), one small icon each
        for (String s : r.sitesMapped) {
            String[] p = s.split("\\|");
            if (p.length != 4) continue;
            try {
                int x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]), z = Integer.parseInt(p[3]);
                out.add(entry("site_" + x + "_" + z, com.dominiontrademarketing.kingdomcore.wild.WildSites.siteName(p[0]), SITE, x, y, z, true));
            } catch (NumberFormatException ignored) {
                // a bad entry: leave it off the map
            }
        }
        return out;
    }

    private static JsonObject entry(String id, String name, String kind, int x, int y, int z, boolean known) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("name", name);
        o.addProperty("kind", kind);
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("known", known);
        return o;
    }
}
