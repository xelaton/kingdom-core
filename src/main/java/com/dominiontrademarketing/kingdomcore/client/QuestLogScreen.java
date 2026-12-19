package com.dominiontrademarketing.kingdomcore.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Client only: the quest log (J). Left: a "Next" row with the one quest to do now, then the main story, quests in
 * progress, daily contracts, and the rest grouped by kind (bounties, town requests, companions, mounts) under headers
 * that fold away, like FFXIV's journal and WoW's quest log (play test 2026-12-17: "idk what's important or not").
 * Right: the picked quest's story, where to go, objectives and reward, with Accept / Hand in / Track / Drop buttons.
 */
public class QuestLogScreen extends Screen implements LayoutCheck {
    private static final int ROW = 13;
    /** Groups in order; "daily" is the daily contracts row. Story and in-progress first, then available by kind. */
    private static final String[][] GROUPS = {
            {"story", "★ Main story"}, {"active", "In progress"}, {"daily", ""}, {"bounty", "Bounties"}, {"request", "Town requests"},
            {"companion", "Companions"}, {"mount", "Mounts"}, {"side", "Side quests"}, {"discover", "Discover"},
            {"cooldown", "Coming back soon"}, {"locked", "Locked"}, {"done", "Done"}};
    /** Folded groups, kept while the game runs. Waiting, locked and done start folded so the list shows what you can do. */
    private static final java.util.Set<String> FOLDED = new java.util.HashSet<>(java.util.List.of("cooldown", "locked", "done"));
    /** Row ids starting with this are group headers (click to fold or unfold). */
    private static final String HEADER = "#";

    /** The list row for today's daily contracts. */
    private static final String DAILY = "__daily";
    /** The world events toggle as last clicked, until the server's next sync says otherwise. */
    @javax.annotation.Nullable
    private Boolean eventsOn;
    private String selected = "";
    private boolean confirmDrop = false;
    private int left;
    private int top;
    private int panelW;
    private int panelH;
    private int listW;
    /** Clickable list rows: quest id and its y. */
    private final List<Object[]> rows = new ArrayList<>();
    /** How far the quest list is scrolled, and how tall it was last drawn (so long lists scroll instead of being cut). */
    private int listScroll;
    private int listContentH;

    public QuestLogScreen() {
        super(Component.literal("Quest log"));
        JsonObject shown = ClientState.shownQuest();
        JsonObject next = ClientState.questNext();
        if (next != null) selected = ClientState.str(next, "id");
        else if (shown != null) selected = ClientState.str(shown, "id");
        else selected = DAILY;
    }

    void refresh() {
        rebuildWidgets();
    }

    @Nullable
    private JsonObject quest(String id) {
        for (JsonElement e : ClientState.quests()) {
            if (ClientState.str(e.getAsJsonObject(), "id").equals(id)) return e.getAsJsonObject();
        }
        return null;
    }

    @Override
    protected void init() {
        panelW = Math.min(420, width - 12);
        int inset = KingdomMenu.inset(this);
        panelH = Math.min(250, height - inset - 12);
        left = (width - panelW) / 2;
        top = inset + (height - inset - panelH) / 2;
        listW = Math.min(150, panelW / 3 + 10);

        if (DAILY.equals(selected) && ClientState.contracts() != null) {
            // Optional world events (person 2026-12-17: must be optional): off until the player turns them on here
            boolean on = eventsOn != null ? eventsOn : ClientState.bool(ClientState.contracts(), "events");
            Button events = Button.builder(Component.literal(on ? "World events: §aOn" : "World events: §7Off"), b -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.connection.sendCommand(on ? "kingdom events off" : "kingdom events on");
                eventsOn = !on;
                rebuildWidgets();
            }).bounds(left + listW + 10, top + panelH - 26, 120, 20).build();
            events.setTooltip(Tooltip.create(Component.literal(on
                    ? "World events are on: every so often bandits, fallen stars or the restless dead turn up near someone out in the wilds. Join in for coins and loot. Click to turn off."
                    : "Off: nothing happens to you. Turn on to get optional world events near you out in the wilds (waves of enemies and an elite, for coins and loot).")));
            addRenderableWidget(events);
            Button titles = Button.builder(Component.literal("Titles"), b -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.connection.sendCommand("kingdom titles");
            }).bounds(left + listW + 134, top + panelH - 26, 100, 20).build();
            titles.setTooltip(Tooltip.create(Component.literal("Titles you've earned (wear one before your name) and your collections.")));
            addRenderableWidget(titles);
            return;
        }
        JsonObject q = quest(selected);
        if (q != null && ClientState.str(q, "status").equals("available")) {
            // Take any quest right here, no walk to the NPC (play test 2026-12-17: "why can't I make quests active").
            Button accept = Button.builder(Component.literal("§aAccept"), b -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.connection.sendCommand("kingdom quest accept " + selected);
            }).bounds(left + listW + 10, top + panelH - 26, 110, 20).build();
            accept.setTooltip(Tooltip.create(Component.literal("Start this quest now. It shows on screen right away.")));
            addRenderableWidget(accept);
            return;
        }
        if (q == null || !ClientState.str(q, "status").equals("active")) return;
        int bx = left + listW + 10;
        int by = top + panelH - 26;
        boolean handInHere = q.has("field") && q.get("field").getAsBoolean() && q.has("ready") && q.get("ready").getAsBoolean();
        if (handInHere) {
            // Quests are handed in from anywhere: no walk back to the NPC.
            Button handIn = Button.builder(Component.literal("§6Hand in now"), b -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.connection.sendCommand("kingdom quest turnin " + selected);
            }).bounds(bx, by, 110, 20).build();
            handIn.setTooltip(Tooltip.create(Component.literal("Finish this quest right here and get the reward.")));
            addRenderableWidget(handIn);
        }
        JsonObject shown = ClientState.shownQuest();
        boolean tracking = shown != null && selected.equals(ClientState.str(shown, "id"));
        Button track = Button.builder(Component.literal(tracking ? "§aTracked" : "Track"), b -> {
            ClientState.track(selected);
            rebuildWidgets();
        }).bounds(bx, by, 110, 20).build();
        track.active = !tracking;
        track.setTooltip(Tooltip.create(Component.literal("Show this quest on screen. Only one quest is shown at a time.")));
        if (!handInHere) addRenderableWidget(track);
        Button drop = Button.builder(Component.literal(confirmDrop ? "§cClick again to drop" : "Drop quest"), b -> {
            if (!confirmDrop) {
                confirmDrop = true;
                rebuildWidgets();
                return;
            }
            confirmDrop = false;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.connection.sendCommand("kingdom quest abandon " + selected);
        }).bounds(bx + 116, by, 110, 20).build();
        drop.setTooltip(Tooltip.create(Component.literal("Give up this quest. Kill progress is lost; you can take it again.")));
        addRenderableWidget(drop);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        for (Object[] row : rows) {
            int y = (int) row[1];
            if (mouseX >= left + 6 && mouseX < left + listW && mouseY >= y - 1 && mouseY < y + ROW - 1
                    && mouseY >= listTop() && mouseY < listBottom()) {
                String id = (String) row[0];
                if (id.startsWith(HEADER)) {
                    String group = id.substring(HEADER.length());
                    if (!FOLDED.remove(group)) FOLDED.add(group);
                    return true;
                }
                selected = id;
                confirmDrop = false;
                rebuildWidgets();
                return true;
            }
        }
        return false;
    }

    private int listTop() {
        return top + 28;
    }

    private int listBottom() {
        return top + panelH - 6;
    }

    private int maxListScroll() {
        return Math.max(0, listContentH - (listBottom() - listTop()));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= left && mouseX < left + listW + 4 && maxListScroll() > 0) {
            listScroll = net.minecraft.util.Mth.clamp(listScroll - (int) Math.round(scrollY * ROW * 2), 0, maxListScroll());
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Panels.panel(g, left, top, panelW, panelH);
        g.fill(left + listW + 4, top + 26, left + listW + 5, top + panelH - 6, 0x60E0B040);
        g.fill(left + 6, top + 24, left + panelW - 6, top + 25, 0x60E0B040);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.renderItem(ClientState.icon("minecraft:writable_book"), left + 8, top + 5);
        g.drawString(font, "Quest log", left + 28, top + 9, 0xFFFFD84A, true);
        String coins = ClientState.coins() + " coins";
        g.drawString(font, coins, left + panelW - 8 - font.width(coins), top + 9, 0xFFFFD84A, true);
        renderList(g, mouseX, mouseY);
        renderDetail(g);
    }

    private void renderList(GuiGraphics g, int mouseX, int mouseY) {
        rows.clear();
        int y0 = listTop() + 2;
        int y = y0 - listScroll;
        g.enableScissor(left + 2, listTop(), left + listW + 2, listBottom());
        boolean overList = mouseY >= listTop() && mouseY < listBottom();
        String nextId = ClientState.questNext() == null ? "" : ClientState.str(ClientState.questNext(), "id");
        JsonObject nextQ = quest(nextId);
        if (nextQ != null) {
            // The one thing to do now, pinned on top (like a "recommended" quest in MMO logs).
            boolean sel = nextId.equals(selected);
            boolean hover = overList && mouseX >= left + 6 && mouseX < left + listW && mouseY >= y - 1 && mouseY < y + ROW - 1;
            g.fill(left + 6, y - 2, left + listW, y + ROW - 2, sel ? 0x80E0B040 : hover ? 0x60C09030 : 0x40C09030);
            g.drawString(font, Panels.fit(font, "▶ Next: " + shortName(ClientState.str(nextQ, "name")), listW - 6), left + 8, y,
                    0xFFFFE070, true);
            rows.add(new Object[] {nextId, y});
            y += ROW + 4;
        }
        for (String[] group : GROUPS) {
            if (group[0].equals("daily")) {
                y = dailyRow(g, mouseX, mouseY, overList, y);
                continue;
            }
            List<JsonObject> in = new ArrayList<>();
            for (JsonElement e : ClientState.quests()) {
                if (inGroup(e.getAsJsonObject(), group[0])) in.add(e.getAsJsonObject());
            }
            if (in.isEmpty()) continue;
            boolean folded = FOLDED.contains(group[0]);
            boolean hoverHead = overList && mouseX >= left + 6 && mouseX < left + listW && mouseY >= y - 1 && mouseY < y + ROW - 1;
            if (hoverHead) g.fill(left + 6, y - 2, left + listW, y + ROW - 2, 0x20FFFFFF);
            String head = (folded ? "▸ " : "▾ ") + (group[1] + " " + in.size()).toUpperCase(java.util.Locale.ROOT);
            g.drawString(font, head, left + 8, y + 2, group[0].equals("story") ? 0xFFFFD84A : 0xFFD8B060, false);
            g.fill(left + 12 + font.width(head), y + 6, left + listW - 2, y + 7, 0x50C8A050);
            rows.add(new Object[] {HEADER + group[0], y});
            y += ROW + 2;
            if (!folded) {
                for (JsonObject q : in) {
                    String id = ClientState.str(q, "id");
                    boolean sel = id.equals(selected);
                    boolean hover = overList && mouseX >= left + 6 && mouseX < left + listW && mouseY >= y - 1 && mouseY < y + ROW - 1;
                    if (sel || hover) g.fill(left + 6, y - 2, left + listW, y + ROW - 2, sel ? 0x60E0B040 : 0x30FFFFFF);
                    String status = ClientState.str(q, "status");
                    int color = switch (status) {
                        case "active" -> ClientState.bool(q, "ready") ? 0xFF7CFC7C : 0xFFFFFFFF;
                        case "available" -> 0xFFFFE080;
                        default -> 0xFF808080;
                    };
                    JsonObject shownQ = ClientState.shownQuest();
                    String prefix = id.equals(nextId) ? "▶ " : shownQ != null && id.equals(ClientState.str(shownQ, "id")) ? "» " : "";
                    // reward on the right so players can weigh quests at a glance
                    int coins = ClientState.integer(q, "rewardCoins");
                    String reward = !ClientState.str(q, "rewardCompanion").isEmpty() ? "ally" : coins > 0 ? coins + "c" : "";
                    int rw = reward.isEmpty() ? 0 : font.width(reward) + 4;
                    g.drawString(font, Panels.fit(font, prefix + shortName(ClientState.str(q, "name")), listW - 14 - rw), left + 12, y, color, false);
                    if (rw > 0) g.drawString(font, reward, left + listW - 2 - font.width(reward), y,
                            status.equals("available") || status.equals("active") ? 0xFFC8A040 : 0xFF9A9A9A, false);
                    rows.add(new Object[] {id, y});
                    y += ROW;
                }
            }
            y += 5;
        }
        if (rows.stream().allMatch(r -> DAILY.equals(r[0]))) g.drawString(font, "No quests yet.", left + 8, y, 0xFF808080, false);
        g.disableScissor();
        listContentH = y + listScroll - y0;
        if (maxListScroll() > 0) {
            listScroll = Math.min(listScroll, maxListScroll());
            int vh = listBottom() - listTop();
            int th = Math.max(12, vh * vh / Math.max(1, listContentH));
            int ty = listTop() + (int) ((long) (vh - th) * listScroll / maxListScroll());
            g.fill(left + listW, listTop(), left + listW + 2, listBottom(), 0x40000000);
            g.fill(left + listW, ty, left + listW + 2, ty + th, 0xFFE0B040);
        } else {
            listScroll = 0;
        }
    }

    /** Today's daily contracts as one row; returns the next y. */
    private int dailyRow(GuiGraphics g, int mouseX, int mouseY, boolean overList, int y) {
        JsonObject daily = ClientState.contracts();
        if (daily == null || !daily.has("list") || daily.getAsJsonArray("list").size() == 0) return y;
        int done = 0;
        for (JsonElement e : daily.getAsJsonArray("list")) if (ClientState.bool(e.getAsJsonObject(), "done")) done++;
        int total = daily.getAsJsonArray("list").size();
        boolean sel = DAILY.equals(selected);
        boolean hover = overList && mouseX >= left + 6 && mouseX < left + listW && mouseY >= y - 1 && mouseY < y + ROW - 1;
        if (sel || hover) g.fill(left + 6, y - 2, left + listW, y + ROW - 2, sel ? 0x60E0B040 : 0x30FFFFFF);
        g.drawString(font, Panels.fit(font, "☀ Daily contracts " + done + "/" + total, listW - 6), left + 8, y,
                done == total ? 0xFF7CFC7C : 0xFFFFB040, false);
        rows.add(new Object[] {DAILY, y});
        return y + ROW + 5;
    }

    /** "Alchemist: Glowing Cave-shrooms" -> "Glowing Cave-shrooms" for the narrow list; the giver shows on the right. */
    static String shortName(String name) {
        int colon = name.indexOf(": ");
        return colon > 0 && colon < 14 ? name.substring(colon + 2) : name;
    }

    /**
     * Main story parts you're on or can take sit on top, then quests in progress; quests you can take group by kind
     * (bounty, request, companion, mount, side); the rest by status (cooldown, locked, done).
     */
    static boolean inGroup(JsonObject q, String group) {
        String status = ClientState.str(q, "status");
        boolean open = status.equals("active") || status.equals("available");
        boolean mainStory = q.has("story") && open;
        if (group.equals("story")) return mainStory;
        if (mainStory) return false;
        if (status.equals("available")) return group.equals(ClientState.str(q, "category").isEmpty() ? "side" : ClientState.str(q, "category"));
        return status.equals(group);
    }

    /** "Bounty", "Town request"... for the detail line under the name. */
    private static String kind(JsonObject q) {
        return switch (ClientState.str(q, "category")) {
            case "bounty" -> "Bounty";
            case "request" -> "Town request";
            case "companion" -> "Companion quest";
            case "mount" -> "Mount quest";
            case "discover" -> "Discover";
            default -> "Side quest";
        };
    }

    private void renderDetail(GuiGraphics g) {
        int x = left + listW + 10;
        int w = left + panelW - 10 - x;
        int y = top + 30;
        if (DAILY.equals(selected) && ClientState.contracts() != null) {
            renderDaily(g, x, w, y, ClientState.contracts());
            return;
        }
        JsonObject q = quest(selected);
        if (q == null) {
            for (FormattedCharSequence line : font.split(Component.literal(
                    "Pick a quest on the left. Get quests from the Tavern Keeper and bounties from the Bounty Master in town."), w)) {
                g.drawString(font, line, x, y, 0xFFB0B0B0, false);
                y += 10;
            }
            return;
        }
        String status = ClientState.str(q, "status");
        g.drawString(font, Panels.fit(font, ClientState.str(q, "name"), w), x, y, 0xFFFFD84A, true);
        y += 11;
        String sub = q.has("story")
                ? "★ " + ClientState.str(q, "story") + ", part " + ClientState.integer(q, "part") + " of " + ClientState.integer(q, "parts")
                : kind(q) + " · from the " + ClientState.str(q, "giver") + (ClientState.bool(q, "repeatable") ? " · repeats" : "");
        g.drawString(font, Panels.fit(font, sub, w), x, y, 0xFF9A9A9A, false);
        y += 11;
        String area = ClientState.str(q, "area");
        if (!area.isEmpty() && !status.equals("done")) {
            g.drawString(font, Panels.fit(font, "Where: " + area, w), x, y, 0xFF9AB8D0, false);
            y += 11;
        }
        JsonObject next = ClientState.questNext();
        if (next != null && selected.equals(ClientState.str(next, "id"))) {
            // why this one matters, in one line (wraps to two at most)
            int lines = 0;
            for (FormattedCharSequence line : font.split(Component.literal("▶ Do this next. " + ClientState.str(next, "why")), w)) {
                if (lines++ == 2) break;
                g.drawString(font, line, x, y, 0xFFFFE070, false);
                y += 10;
            }
        }
        y += 3;
        String desc = ClientState.str(q, "description");
        if (!desc.isEmpty()) {
            for (FormattedCharSequence line : font.split(Component.literal(desc), w)) {
                g.drawString(font, line, x, y, 0xFFD8D8DE, false);
                y += 11;
            }
            y += 5;
        }
        g.drawString(font, "OBJECTIVES", x, y, 0xFFD8B060, false);
        y += 12;
        boolean active = status.equals("active");
        for (JsonElement e : q.getAsJsonArray("objectives")) {
            JsonObject o = e.getAsJsonObject();
            int have = ClientState.integer(o, "have");
            int count = ClientState.integer(o, "count");
            boolean done = active && have >= count;
            String amount = count == 1 ? "" : active ? "  " + have + "/" + count : "  x" + count;
            String text = (done ? "✔ " : "• ") + ClientState.str(o, "text") + amount;
            for (FormattedCharSequence line : font.split(Component.literal(text), w - 6)) {
                g.drawString(font, line, x + 4, y, done ? 0xFF7CFC7C : 0xFFE8E8E8, false);
                y += 10;
            }
        }
        y += 4;
        StringBuilder reward = new StringBuilder("Reward: ");
        int coins = ClientState.integer(q, "rewardCoins");
        if (coins > 0) reward.append("§e").append(coins).append(" coins");
        String companion = ClientState.str(q, "rewardCompanion");
        if (!companion.isEmpty()) reward.append(coins > 0 ? "§7, " : "").append("§b").append(companion).append(" joins you");
        g.drawString(font, reward.toString(), x, y, 0xFFB0B0B0, false);
        y += 14;
        if (q.has("chain")) {
            // The whole story at a glance: done, this part, and what comes next.
            for (JsonElement e : q.getAsJsonArray("chain")) {
                if (y > top + panelH - 50) break;
                JsonObject c = e.getAsJsonObject();
                String state = ClientState.str(c, "state");
                String mark = state.equals("done") ? "✔ " : state.equals("now") ? "▶ " : "○ ";
                int color = state.equals("done") ? 0xFF7CFC7C : state.equals("now") ? 0xFFFFD84A : 0xFF9A9A9A;
                g.drawString(font, Panels.fit(font, mark + ClientState.str(c, "name"), w - 6), x + 4, y, color, false);
                y += 10;
            }
            y += 4;
        }
        String note = switch (status) {
            case "active" -> ClientState.bool(q, "ready")
                    ? "§aDone! Hand it in with the button below."
                    : "§7In progress.";
            case "available" -> "§eAccept it below, or at the " + ClientState.str(q, "giver") + ".";
            case "cooldown" -> "§7Back in " + minutesLeft(q) + " min.";
            case "locked" -> "§8Locked: " + ClientState.str(q, "locked") + ".";
            default -> "§7Finished.";
        };
        for (FormattedCharSequence line : font.split(Component.literal(note), w)) {
            if (y > top + panelH - 40) break;
            g.drawString(font, line, x, y, 0xFFFFFFFF, false);
            y += 10;
        }
    }

    private void renderDaily(GuiGraphics g, int x, int w, int y, JsonObject daily) {
        g.drawString(font, "Daily contracts", x, y, 0xFFFFD84A, true);
        y += 11;
        long mins = daily.has("resetIn") ? daily.get("resetIn").getAsLong() : 0;
        String reset = "New ones in " + (mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m" : mins + "m");
        g.drawString(font, Panels.fit(font, reset, w), x, y, 0xFF9A9A9A, false);
        y += 13;
        for (FormattedCharSequence line : font.split(Component.literal(
                "The same three for everyone each day. They count by themselves; party members nearby share kills."), w)) {
            g.drawString(font, line, x, y, 0xFFE8E8E8, false);
            y += 10;
        }
        y += 4;
        for (JsonElement e : daily.getAsJsonArray("list")) {
            JsonObject c = e.getAsJsonObject();
            boolean done = ClientState.bool(c, "done");
            int count = ClientState.integer(c, "count");
            String text = (done ? "✔ " : "• ") + ClientState.str(c, "text") + (count > 1 ? "  " + ClientState.integer(c, "have") + "/" + count : "")
                    + "  §e+" + ClientState.integer(c, "coins");
            for (FormattedCharSequence line : font.split(Component.literal(text), w - 6)) {
                g.drawString(font, line, x + 4, y, done ? 0xFF7CFC7C : 0xFFE8E8E8, false);
                y += 10;
            }
            String where = ClientState.str(c, "where");
            if (!done && !where.isEmpty()) {
                g.drawString(font, Panels.fit(font, "Where: " + where, w - 12), x + 12, y, 0xFF9AB8D0, false);
                y += 10;
            }
        }
        y += 6;
        String chest = ClientState.bool(daily, "chest")
                ? "§aDaily Chest earned! Right-click it to open."
                : "§7Finish all three for a §6Daily Chest§7 (" + ClientState.integer(daily, "chestCoins") + " coins and loot).";
        for (FormattedCharSequence line : font.split(Component.literal(chest), w)) {
            if (y > top + panelH - 40) break;
            g.drawString(font, line, x, y, 0xFFFFFFFF, false);
            y += 10;
        }
    }

    private static long minutesLeft(JsonObject q) {
        Minecraft mc = Minecraft.getInstance();
        long now = mc.level == null ? 0 : mc.level.getGameTime();
        long ready = q.has("readyAt") ? q.get("readyAt").getAsLong() : 0;
        return Math.max(1, (ready - now + 1199) / 1200);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public int[] layoutPanel() {
        return new int[] {left, top, panelW, panelH};
    }
}
