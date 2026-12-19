package com.dominiontrademarketing.kingdomcore.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Clan kingdom prices and rules from data/kingdom_core/kingdom_settings/kingdom.json. All Draft numbers.
 *
 * @param themeCost          clan coins to unlock each theme after the free one
 * @param themeUnlockTier    tier needed before extra themes can be bought (1 = Outpost)
 * @param tierBosses         boss a clan member must have beaten for each tier (index 0 = Camp, the Heart)
 * @param tierCoins          clan coins to rise to each tier (index 0 unused)
 * @param tierMaterials      materials to rise to each tier (index 0 unused)
 * @param npcSlots           hired NPC slots at each tier (the Steward is free and extra)
 * @param levelTiers         tier needed for each building level (index 0 = level I)
 * @param fullRefundMinutes  demolishing within this many minutes of placing refunds everything
 * @param lateRefund         share refunded after that
 * @param rethemeShare       share of a module's price to swap it to another theme
 * @param maxFoundation      deepest gap a module's foundation fills before the spot counts as too steep
 */
public record KingdomSettings(int themeCost, int themeUnlockTier, List<String> tierBosses, long[] tierCoins,
                              List<Map<String, Integer>> tierMaterials, int[] npcSlots, int[] levelTiers,
                              int fullRefundMinutes, double lateRefund, double rethemeShare, int maxFoundation) {
    public static final KingdomSettings DEFAULTS = new KingdomSettings(1000, 1,
            List.of("naga", "lich", "hydra", "ur_ghast", "snow_queen", "hollow_king"),
            new long[] {0, 200, 450, 900, 1500, 2500},
            List.of(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of()),
            new int[] {1, 2, 3, 4, 5, 6}, new int[] {0, 2, 4}, 10, 0.5, 0.25, 8);

    public static KingdomSettings fromJson(String id, JsonObject json) {
        List<String> bosses = new ArrayList<>(DEFAULTS.tierBosses);
        if (json.has("tier_bosses")) {
            bosses.clear();
            for (JsonElement e : json.getAsJsonArray("tier_bosses")) bosses.add(e.getAsString());
        }
        List<Map<String, Integer>> mats = new ArrayList<>(DEFAULTS.tierMaterials);
        if (json.has("tier_materials")) {
            mats.clear();
            for (JsonElement e : json.getAsJsonArray("tier_materials")) {
                Map<String, Integer> m = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet()) m.put(x.getKey(), Math.max(0, x.getValue().getAsInt()));
                mats.add(Collections.unmodifiableMap(m));
            }
        }
        return new KingdomSettings(
                json.has("theme_cost") ? Math.max(0, json.get("theme_cost").getAsInt()) : DEFAULTS.themeCost,
                json.has("theme_unlock_tier") ? Math.max(0, json.get("theme_unlock_tier").getAsInt()) : DEFAULTS.themeUnlockTier,
                Collections.unmodifiableList(bosses),
                json.has("tier_coins") ? longs(json.getAsJsonArray("tier_coins")) : DEFAULTS.tierCoins,
                Collections.unmodifiableList(mats),
                json.has("npc_slots") ? ints(json.getAsJsonArray("npc_slots")) : DEFAULTS.npcSlots,
                json.has("level_tiers") ? ints(json.getAsJsonArray("level_tiers")) : DEFAULTS.levelTiers,
                json.has("full_refund_minutes") ? Math.max(0, json.get("full_refund_minutes").getAsInt()) : DEFAULTS.fullRefundMinutes,
                json.has("late_refund") ? clamp01(json.get("late_refund").getAsDouble()) : DEFAULTS.lateRefund,
                json.has("retheme_share") ? clamp01(json.get("retheme_share").getAsDouble()) : DEFAULTS.rethemeShare,
                json.has("max_foundation") ? Math.max(0, json.get("max_foundation").getAsInt()) : DEFAULTS.maxFoundation);
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static long[] longs(JsonArray a) {
        long[] out = new long[a.size()];
        for (int i = 0; i < out.length; i++) out[i] = Math.max(0, a.get(i).getAsLong());
        return out;
    }

    private static int[] ints(JsonArray a) {
        int[] out = new int[a.size()];
        for (int i = 0; i < out.length; i++) out[i] = Math.max(0, a.get(i).getAsInt());
        return out;
    }

    /** Boss needed for a tier, or empty. */
    public String bossFor(int tier) {
        return tier >= 0 && tier < tierBosses.size() ? tierBosses.get(tier) : "";
    }

    public long coinsFor(int tier) {
        return tier >= 0 && tier < tierCoins.length ? tierCoins[tier] : Long.MAX_VALUE;
    }

    public Map<String, Integer> materialsFor(int tier) {
        return tier >= 0 && tier < tierMaterials.size() ? tierMaterials.get(tier) : Map.of();
    }

    public int npcSlots(int tier) {
        if (npcSlots.length == 0) return 0;
        return npcSlots[Math.max(0, Math.min(npcSlots.length - 1, tier))];
    }

    /** Tier the kingdom needs before a building can reach {@code level} (1 to 3). */
    public int tierForLevel(int level) {
        int i = level - 1;
        if (i < 0 || levelTiers.length == 0) return 0;
        return levelTiers[Math.min(levelTiers.length - 1, i)];
    }

    /** Highest building level allowed at this tier. */
    public int maxLevelAt(int tier) {
        int lvl = 1;
        for (int l = 1; l <= ModuleDefinition.MAX_LEVEL; l++) if (tier >= tierForLevel(l)) lvl = l;
        return lvl;
    }

    /**
     * The Keep's level grows with the tier by itself: it has one level per tier (Camp = 1 ... Crown = 6), so every
     * tier-up visibly changes it. Play test 2026-12-18: with three levels, rising to Outpost changed nothing.
     */
    public int keepLevel(int tier) {
        return Math.max(1, tier + 1);
    }

    /** Share of the price refunded when demolishing something placed {@code minutesAgo} minutes ago. */
    public double refundShare(long minutesAgo) {
        return minutesAgo < fullRefundMinutes ? 1.0 : lateRefund;
    }
}
