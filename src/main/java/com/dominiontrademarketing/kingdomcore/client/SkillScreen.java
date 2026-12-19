package com.dominiontrademarketing.kingdomcore.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.google.gson.JsonArray;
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
 * Client only: classes and skill trees. Top: the five classes as tabs. Below: the viewed class's skills, one row per
 * tier (I-IV in the left margin, so labels never sit on the icons), each name shown in full.
 * Click a skill to see it, learn it (at the Class Master) or put it on a key. Opened by talking to the
 * Class Master, or anywhere with K (to look and change keys, not to buy).
 */
public class SkillScreen extends Screen implements LayoutCheck {
    private static final int TILE = 20;
    private static final int CLASS_TAB_H = 20;
    private static final int TIER_ROW = 24;
    private static final int GUTTER = 18;
    private static final String[] ROMAN = {"I", "II", "III", "IV"};

    private final boolean atMaster;
    private String viewClass = "";
    private String selected = "";
    private int left;
    private int top;
    private int panelW;
    private int panelH;
    private int treeX;
    private int treeY;
    private int cellW;
    private int detailY;
    private int tabsY;
    /** Class tabs laid out: {x, width} per class; names hidden when the row would be too wide. */
    private final List<int[]> classTabs = new ArrayList<>();
    private boolean tabNames;
    private static final int FAMILY_H = 14;
    private int familyY;
    /** The viewed family's classes (base, then spin-offs) as chips: {x, width}; empty if the family has no spin-offs. */
    private final List<int[]> familyChips = new ArrayList<>();
    private final List<String> familyIds = new ArrayList<>();

    public SkillScreen(boolean atMaster) {
        super(Component.literal("Skills"));
        this.atMaster = atMaster;
        String current = ClientState.classId();
        if (!current.isEmpty()) {
            viewClass = current;
        } else if (!ClientState.classes().isEmpty()) {
            viewClass = ClientState.str(ClientState.classes().get(0).getAsJsonObject(), "id");
        }
    }

    /** Called when new state arrives from the server. */
    void refresh() {
        rebuildWidgets();
    }

    @Nullable
    private JsonObject viewed() {
        return ClientState.classDef(viewClass);
    }

    private boolean viewingOwnClass() {
        return !viewClass.isEmpty() && viewClass.equals(ClientState.classId());
    }

    // ------------------------------------------------------------ families (base classes and their spin-offs)

    private static String familyOf(JsonObject cls) {
        String parent = ClientState.str(cls, "parent");
        return parent.isEmpty() ? ClientState.str(cls, "id") : parent;
    }

    /** The five base classes, for the tab row. Spin-offs sit under their base class. */
    private static List<JsonObject> baseClasses() {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : ClientState.classes()) {
            if (ClientState.str(e.getAsJsonObject(), "parent").isEmpty()) out.add(e.getAsJsonObject());
        }
        return out;
    }

    private static List<JsonObject> family(String base) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : ClientState.classes()) if (familyOf(e.getAsJsonObject()).equals(base)) out.add(e.getAsJsonObject());
        out.sort(java.util.Comparator.comparing(c -> ClientState.str(c, "parent").isEmpty() ? 0 : 1));
        return out;
    }

    private static boolean locked(JsonObject cls) {
        return cls.has("unlocked") && !ClientState.bool(cls, "unlocked");
    }

    @Override
    protected void init() {
        panelW = Math.min(430, width - 12);
        int inset = KingdomMenu.inset(this);
        panelH = Math.min(280, height - inset - 12);
        left = (width - panelW) / 2;
        top = inset + (height - inset - panelH) / 2;
        tabsY = top + 32;
        layoutClassTabs();
        familyY = tabsY + CLASS_TAB_H + 6;
        layoutFamily();
        treeX = left + 8 + GUTTER;
        treeY = familyY + FAMILY_H + 6;
        cellW = Math.max(60, (left + panelW - 8 - treeX) / 3);
        detailY = treeY + 4 * TIER_ROW + 2;

        JsonObject cls = viewed();
        if (cls == null) return;
        JsonObject skill = ClientState.skill(cls, selected);
        int by = top + panelH - 26;

        if (!viewingOwnClass() && locked(cls)) {
            Button b = Button.builder(Component.literal("Locked: see how to unlock above"), btn -> { })
                    .bounds(treeX, by, Math.min(200, left + panelW - 8 - treeX), 20).build();
            b.active = false;
            b.setTooltip(Tooltip.create(Component.literal(ClientState.str(cls, "hint"))));
            addRenderableWidget(b);
            return;
        }
        if (!viewingOwnClass()) {
            int cost = ClientState.integer(cls, "switchCost");
            boolean first = ClientState.classId().isEmpty();
            String label = (first ? "Become a " : "Switch to ") + ClientState.str(cls, "name") + (cost == 0 ? " (free)" : " (" + cost + " coins)");
            Button b = Button.builder(Component.literal(label), btn -> command("kingdom class choose " + viewClass))
                    .bounds(treeX, by, Math.min(200, left + panelW - 8 - treeX), 20).build();
            if (!atMaster) {
                b.active = false;
                b.setTooltip(Tooltip.create(Component.literal("Talk to the Class Master to pick a class.")));
            } else if (ClientState.coins() < cost) {
                b.active = false;
                b.setTooltip(Tooltip.create(Component.literal("You need " + cost + " coins. You have " + ClientState.coins() + ".")));
            } else if (!first && cost == 0) {
                b.setTooltip(Tooltip.create(Component.literal("Free: it's in your class's family, and the skills you share come with you.")));
            } else if (!first) {
                b.setTooltip(Tooltip.create(Component.literal("Skills you bought stay with each class, so you can come back to it later.")));
            }
            addRenderableWidget(b);
            return;
        }
        if (skill == null) return;

        boolean owned = ClientState.bool(skill, "owned");
        if (!owned) {
            int cost = ClientState.integer(skill, "cost");
            boolean open = tierOpen(cls, ClientState.integer(skill, "tier"));
            Button b = Button.builder(Component.literal(cost == 0 ? "Learn (free)" : "Learn (" + cost + " coins)"),
                    btn -> command("kingdom skills buy " + selected)).bounds(treeX, by, 120, 20).build();
            String why = null;
            if (!open) why = tierWhy(cls, ClientState.integer(skill, "tier"));
            else if (!atMaster) why = "Skills are learned at the Class Master.";
            else if (ClientState.coins() < cost) why = "You need " + cost + " coins. You have " + ClientState.coins() + ".";
            if (why != null) {
                b.active = false;
                b.setTooltip(Tooltip.create(Component.literal(why)));
            }
            addRenderableWidget(b);
        } else if (ClientState.bool(skill, "active")) {
            JsonArray slots = cls.getAsJsonArray("slots");
            for (int i = 0; i < 4; i++) {
                int slot = i + 1;
                boolean here = i < slots.size() && selected.equals(slots.get(i).getAsString());
                Button b = Button.builder(Component.literal((here ? "§6" : "") + KingdomClient.keyName(i)),
                        btn -> command("kingdom skills equip " + selected + " " + slot)).bounds(treeX + 52 + i * 26, by, 22, 20).build();
                b.setTooltip(Tooltip.create(Component.literal(here ? "On this key" : "Put on key " + KingdomClient.keyName(i))));
                addRenderableWidget(b);
            }
        }
    }

    /** Class tabs in one row: icon and name, or icons only if the names don't fit. */
    private void layoutClassTabs() {
        classTabs.clear();
        List<JsonObject> classes = baseClasses();
        int avail = panelW - 16;
        int total = 0;
        for (JsonObject c : classes) total += 26 + font.width(ClientState.str(c, "name")) + 4;
        tabNames = total <= avail;
        int x = left + 8;
        for (JsonObject c : classes) {
            int w = tabNames ? 26 + font.width(ClientState.str(c, "name")) : 22;
            classTabs.add(new int[] {x, w});
            x += w + 4;
        }
    }

    /** Chips for the viewed class's family: "Warrior  Werewolf  Berserker", locked ones greyed with a lock. */
    private void layoutFamily() {
        familyChips.clear();
        familyIds.clear();
        JsonObject cls = viewed();
        if (cls == null) return;
        List<JsonObject> fam = family(familyOf(cls));
        if (fam.size() < 2) return;
        int x = treeX0();
        for (JsonObject c : fam) {
            int w = font.width(chipLabel(c)) + 8;
            familyChips.add(new int[] {x, w});
            familyIds.add(ClientState.str(c, "id"));
            x += w + 4;
        }
    }

    private int treeX0() {
        return left + 8 + GUTTER;
    }

    private static String chipLabel(JsonObject c) {
        return ClientState.str(c, "name") + (locked(c) ? " (locked)" : "");
    }

    @Override
    public List<String> textProblems() {
        List<String> out = new ArrayList<>();
        for (JsonElement c : ClientState.classes()) {
            JsonObject cls = ClientState.classDef(ClientState.str(c.getAsJsonObject(), "id"));
            if (cls == null) continue;
            for (JsonElement e : cls.getAsJsonArray("skills")) {
                String name = ClientState.str(e.getAsJsonObject(), "name");
                if (font.width(name) > nameW()) out.add("skill name '" + name + "' is cut off (" + font.width(name) + " > " + nameW() + " px)");
            }
            out.addAll(ClassStatsView.problems(font, cls, left + panelW - 8 - treeX));
        }
        if (!classTabs.isEmpty()) {
            int[] last = classTabs.get(classTabs.size() - 1);
            if (last[0] + last[1] > left + panelW - 6) out.add("class tabs run out of the panel");
        }
        if (!familyChips.isEmpty()) {
            int[] last = familyChips.get(familyChips.size() - 1);
            if (last[0] + last[1] > left + panelW - 6) out.add("spin-off class chips run out of the panel");
        }
        return out;
    }

    private int nameW() {
        return cellW - TILE - 8;
    }

    /** Why a tier is locked (level or lower skills), from the server. */
    private static String tierWhy(JsonObject cls, int tier) {
        JsonArray why = cls.getAsJsonArray("tierWhy");
        if (why != null && tier >= 1 && tier <= why.size() && !why.get(tier - 1).getAsString().isEmpty()) return why.get(tier - 1).getAsString();
        return "Learn " + ClientState.integer(ClientState.get(), "skillsPerTier") + " skills from each tier below first.";
    }

    private static boolean tierOpen(JsonObject cls, int tier) {
        JsonArray tiers = cls.getAsJsonArray("tierOpen");
        return tier >= 1 && tier <= tiers.size() && tiers.get(tier - 1).getAsBoolean();
    }

    private void command(String command) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.connection.sendCommand(command);
    }

    // ------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        List<JsonObject> classes = baseClasses();
        for (int i = 0; i < classes.size() && i < classTabs.size(); i++) {
            if (inside(mouseX, mouseY, classTabs.get(i)[0], tabsY, classTabs.get(i)[1], CLASS_TAB_H)) {
                String base = ClientState.str(classes.get(i), "id");
                // your own class if it's in this family, else the base class
                JsonObject mine = ClientState.currentClass();
                viewClass = mine != null && familyOf(mine).equals(base) ? ClientState.classId() : base;
                selected = "";
                rebuildWidgets();
                return true;
            }
        }
        for (int i = 0; i < familyChips.size(); i++) {
            if (inside(mouseX, mouseY, familyChips.get(i)[0], familyY, familyChips.get(i)[1], FAMILY_H)) {
                viewClass = familyIds.get(i);
                selected = "";
                rebuildWidgets();
                return true;
            }
        }
        String hit = skillAt(mouseX, mouseY);
        if (hit != null) {
            selected = hit;
            rebuildWidgets();
            return true;
        }
        return false;
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** Positions of the skill tiles: [x, y] per skill, in the order of the class's skill list. */
    private List<int[]> tilePositions(JsonObject cls) {
        List<int[]> out = new ArrayList<>();
        int[] perTier = new int[5];
        for (JsonElement e : cls.getAsJsonArray("skills")) {
            int tier = Math.max(1, Math.min(4, ClientState.integer(e.getAsJsonObject(), "tier")));
            int col = perTier[tier]++;
            out.add(new int[] {treeX + col * cellW, treeY + (tier - 1) * TIER_ROW});
        }
        return out;
    }

    @Nullable
    private String skillAt(double mx, double my) {
        JsonObject cls = viewed();
        if (cls == null) return null;
        JsonArray skills = cls.getAsJsonArray("skills");
        List<int[]> pos = tilePositions(cls);
        for (int i = 0; i < skills.size(); i++) {
            if (inside(mx, my, pos.get(i)[0] - 1, pos.get(i)[1] - 1, cellW - 4, TILE + 2)) {
                return ClientState.str(skills.get(i).getAsJsonObject(), "id");
            }
        }
        return null;
    }

    // ------------------------------------------------------------ drawing

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Panels.panel(g, left, top, panelW, panelH);
        g.fill(left + 6, top + 28, left + panelW - 6, top + 29, 0x60E0B040);
        g.fill(left + 6, tabsY + CLASS_TAB_H + 3, left + panelW - 6, tabsY + CLASS_TAB_H + 4, 0x40E0B040);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        String header = atMaster ? "Class Master" : "Your skills";
        g.drawString(font, header, left + 10, top + 10, 0xFFFFD84A, true);
        String coins = ClientState.coins() + " coins";
        g.renderItem(ClientState.icon("minecraft:gold_nugget"), left + panelW - 26 - font.width(coins), top + 5);
        g.drawString(font, coins, left + panelW - 8 - font.width(coins), top + 10, 0xFFFFD84A, true);

        renderClasses(g, mouseX, mouseY);
        JsonObject cls = viewed();
        if (cls == null) {
            g.drawString(font, "No classes loaded.", treeX, treeY, 0xFFFF8080, true);
            return;
        }
        String title = "§f" + ClientState.str(cls, "name") + "  §7" + ClientState.str(cls, "role");
        int tx = left + 10 + font.width(header) + 12;
        int tw = left + panelW - 30 - font.width(coins) - tx;
        if (tw > 30) g.drawString(font, Panels.fit(font, title, tw), tx, top + 10, 0xFFFFFFFF, false);
        String tooltipSkill = renderTree(g, cls, mouseX, mouseY);
        renderDetail(g, cls);
        // hovering the class name at the top shows what the class is good and bad at
        if (tw > 30 && tooltipSkill == null && ClassStatsView.has(cls) && inside(mouseX, mouseY, tx, top + 6, Math.min(tw, font.width(title)), 14)) {
            g.renderComponentTooltip(font, ClassStatsView.tooltip(cls), mouseX, mouseY);
        }
        if (tooltipSkill != null) {
            JsonObject s = ClientState.skill(cls, tooltipSkill);
            if (s != null) g.renderComponentTooltip(font, tooltip(cls, s), mouseX, mouseY);
        }
    }

    private void renderClasses(GuiGraphics g, int mouseX, int mouseY) {
        List<JsonObject> classes = baseClasses();
        String tip = null;
        JsonObject viewedCls = viewed();
        String viewedFamily = viewedCls == null ? "" : familyOf(viewedCls);
        for (int i = 0; i < classes.size() && i < classTabs.size(); i++) {
            JsonObject c = classes.get(i);
            String id = ClientState.str(c, "id");
            int x = classTabs.get(i)[0];
            int w = classTabs.get(i)[1];
            boolean viewing = id.equals(viewedFamily);
            boolean mine = id.equals(ClientState.family());
            boolean hover = inside(mouseX, mouseY, x, tabsY, w, CLASS_TAB_H);
            g.fill(x, tabsY, x + w, tabsY + CLASS_TAB_H, viewing ? 0xFFE0B040 : hover ? 0xFF6A6A70 : 0xFF3A3842);
            g.fill(x + 1, tabsY + 1, x + w - 1, tabsY + CLASS_TAB_H - 1, viewing ? 0xFF4A3A18 : 0xFF24222A);
            g.renderItem(ClientState.icon(ClientState.str(c, "icon")), x + 3, tabsY + 2);
            if (tabNames) g.drawString(font, ClientState.str(c, "name"), x + 22, tabsY + 6, mine ? 0xFF7CFC7C : viewing ? 0xFFFFE080 : 0xFFD0D0D8, false);
            else if (hover) tip = ClientState.str(c, "name") + (mine ? " (your class)" : "");
            if (mine) g.fill(x + 2, tabsY + CLASS_TAB_H - 3, x + w - 2, tabsY + CLASS_TAB_H - 2, 0xFF7CFC7C);
        }
        renderFamily(g, mouseX, mouseY);
        if (tip != null) g.renderTooltip(font, Component.literal(tip), mouseX, mouseY);
    }

    private void renderFamily(GuiGraphics g, int mouseX, int mouseY) {
        if (familyChips.isEmpty()) return;
        g.drawString(font, "↳", left + 10, familyY + 3, 0xFFC8B070, false);
        for (int i = 0; i < familyChips.size(); i++) {
            JsonObject c = ClientState.classDef(familyIds.get(i));
            if (c == null) continue;
            int x = familyChips.get(i)[0];
            int w = familyChips.get(i)[1];
            boolean viewing = familyIds.get(i).equals(viewClass);
            boolean mine = familyIds.get(i).equals(ClientState.classId());
            boolean hover = inside(mouseX, mouseY, x, familyY, w, FAMILY_H);
            boolean lock = locked(c);
            g.fill(x, familyY, x + w, familyY + FAMILY_H, viewing ? 0xFFE0B040 : hover ? 0xFF6A6A70 : 0xFF3A3842);
            g.fill(x + 1, familyY + 1, x + w - 1, familyY + FAMILY_H - 1, viewing ? 0xFF4A3A18 : 0xFF1C1A22);
            int color = mine ? 0xFF7CFC7C : lock ? 0xFF8A8A8A : viewing ? 0xFFFFE080 : 0xFFD0D0D8;
            g.drawString(font, chipLabel(c), x + 4, familyY + 3, color, false);
        }
    }

    /** Draws the skill tiles. Returns the id of the skill under the mouse, if any. */
    @Nullable
    private String renderTree(GuiGraphics g, JsonObject cls, int mouseX, int mouseY) {
        boolean own = viewingOwnClass();
        for (int tier = 1; tier <= 4; tier++) {
            boolean open = tierOpen(cls, tier);
            int y = treeY + (tier - 1) * TIER_ROW;
            // the tier number sits in the margin, level with its row of icons
            String label = ROMAN[tier - 1];
            g.drawString(font, label, left + 8 + (GUTTER - 4 - font.width(label)) / 2, y + 6, own && !open ? 0xFF8C8C96 : 0xFFE0B040, false);
            if (own && !open) g.fill(left + 9, y + 16, left + 8 + GUTTER - 5, y + 17, 0xFF606068);
        }
        String hovered = null;
        JsonArray skills = cls.getAsJsonArray("skills");
        List<int[]> pos = tilePositions(cls);
        JsonArray slots = cls.getAsJsonArray("slots");
        for (int i = 0; i < skills.size(); i++) {
            JsonObject s = skills.get(i).getAsJsonObject();
            String id = ClientState.str(s, "id");
            int x = pos.get(i)[0];
            int y = pos.get(i)[1];
            boolean owned = ClientState.bool(s, "owned");
            boolean open = tierOpen(cls, ClientState.integer(s, "tier"));
            int cost = ClientState.integer(s, "cost");
            boolean buyable = own && !owned && open && ClientState.coins() >= cost;
            int border = owned ? 0xFF4CC24C : buyable ? 0xFFE0B040 : open ? 0xFF6A6A6A : 0xFF333333;
            if (id.equals(selected)) border = 0xFFFFFFFF;
            Panels.slot(g, x, y, TILE, border, 0xFF101018);
            ClientState.drawSkillIcon(g, s, x + 2, y + 2);
            if (!owned) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 200);
                g.fill(x, y, x + TILE, y + TILE, open ? 0x70000000 : 0xB0000000);
                g.pose().popPose();
            }
            int keyIndex = -1;
            for (int k = 0; k < slots.size(); k++) if (own && id.equals(slots.get(k).getAsString())) keyIndex = k;
            int nameColor = owned ? 0xFFFFFFFF : open ? 0xFFC8C8C8 : 0xFF9A9A9A; // locked names still readable (4.5:1+)
            g.drawString(font, Panels.fit(font, ClientState.str(s, "name"), nameW()), x + TILE + 4, y + 1, nameColor, false);
            String sub;
            int subColor;
            if (owned) {
                sub = !ClientState.bool(s, "active") ? "Passive" : keyIndex >= 0 ? "Key " + KingdomClient.keyName(keyIndex) : "Learned";
                subColor = keyIndex >= 0 ? 0xFFFFD84A : 0xFF4CC24C;
            } else {
                sub = (cost == 0 ? "Free" : cost + "c") + (ClientState.bool(s, "active") ? "" : " · passive");
                subColor = buyable ? 0xFFFFD84A : 0xFF959595;
            }
            g.drawString(font, Panels.fit(font, sub, nameW()), x + TILE + 4, y + 11, subColor, false);
            if (inside(mouseX, mouseY, x - 1, y - 1, cellW - 4, TILE + 2)) hovered = id;
        }
        return hovered;
    }

    private void renderDetail(GuiGraphics g, JsonObject cls) {
        int x = treeX;
        int y = detailY;
        int w = left + panelW - 8 - treeX;
        g.fill(x - 2, y - 2, x + w, y - 1, 0x40E0B040);
        JsonObject s = ClientState.skill(cls, selected);
        if (s == null && (locked(cls) || !ClientState.str(cls, "trait").isEmpty())) {
            renderClassInfo(g, cls, x, y, w);
            return;
        }
        if (s == null) {
            String hint = ClientState.classId().isEmpty() ? "Pick a class to start. Your first one is free. Click a class above to look at its skills."
                    : viewingOwnClass()
                    ? (atMaster ? "Click a skill to see it and learn it." : "Click a skill to put it on a key. Learn new skills at the Class Master.")
                    : "Look through this class's skills. " + (atMaster ? "Pick it with the button below." : "Pick classes at the Class Master.");
            int ly = y + 2;
            for (FormattedCharSequence line : font.split(Component.literal(hint), w)) {
                g.drawString(font, line, x, ly, 0xFFB0B0B0, false);
                ly += 10;
            }
            ClassStatsView.draw(g, font, cls, x, ly + 2, w, top + panelH - 28);
            return;
        }
        boolean active = ClientState.bool(s, "active");
        g.drawString(font, ClientState.str(s, "name"), x, y + 2, 0xFFFFD84A, true);
        String kind = active ? "Active · " + ClientState.integer(s, "cooldown") + "s cooldown" : "Passive · always on";
        g.drawString(font, kind, x + font.width(ClientState.str(s, "name")) + 8, y + 2, 0xFF9A9A9A, false);
        int ly = y + 14;
        int maxY = top + panelH - 30;
        for (FormattedCharSequence line : font.split(Component.literal(ClientState.str(s, "description")), w)) {
            if (ly + 9 > maxY) break;
            g.drawString(font, line, x, ly, 0xFFE8E8E8, false);
            ly += 10;
        }
        if (viewingOwnClass() && ClientState.bool(s, "owned") && active) {
            g.drawString(font, "Put on key:", x, top + panelH - 20, 0xFFB0B0B0, false);
        } else if (viewingOwnClass() && ClientState.bool(s, "owned")) {
            g.drawString(font, "Learned. Passives are always on.", x, top + panelH - 20, 0xFF4CC24C, false);
        }
    }

    /** A spin-off with nothing selected: its trait, while locked what unlocks it (with progress), then its stats. */
    private void renderClassInfo(GuiGraphics g, JsonObject cls, int x, int y, int w) {
        int ly = y + 2;
        int maxY = top + panelH - 30;
        String trait = ClientState.str(cls, "trait");
        if (!trait.isEmpty()) {
            g.drawString(font, "Trait: " + trait, x, ly, 0xFFFFD84A, true);
            ly += 11;
            for (FormattedCharSequence line : font.split(Component.literal(ClientState.str(cls, "traitText")), w)) {
                if (ly + 9 > maxY) return;
                g.drawString(font, line, x, ly, 0xFFE8E8E8, false);
                ly += 10;
            }
            ly += 3;
        }
        if (!locked(cls)) {
            String parent = ClientState.str(cls, "parent");
            JsonObject base = parent.isEmpty() ? null : ClientState.classDef(parent);
            if (base != null && ly + 9 <= maxY) {
                String note = "Skills marked ↺ are the " + ClientState.str(base, "name") + "'s: learned once, known in both. Uses "
                        + ClientState.str(base, "name") + " gear.";
                for (FormattedCharSequence line : font.split(Component.literal(note), w)) {
                    if (ly + 9 > maxY) return;
                    g.drawString(font, line, x, ly, 0xFF9A9A9A, false);
                    ly += 10;
                }
            }
            ClassStatsView.draw(g, font, cls, x, ly + 2, w, top + panelH - 28);
            return;
        }
        if (ly + 9 > maxY) return;
        g.drawString(font, "To unlock:", x, ly, 0xFFFF9A50, true);
        ly += 11;
        JsonArray reqs = cls.has("reqs") ? cls.getAsJsonArray("reqs") : new JsonArray();
        for (JsonElement e : reqs) {
            if (ly + 9 > maxY) return;
            JsonObject q = e.getAsJsonObject();
            boolean done = ClientState.bool(q, "done");
            String text = (done ? "✔ " : "✘ ") + ClientState.str(q, "text")
                    + (q.has("need") ? " (" + ClientState.integer(q, "have") + "/" + ClientState.integer(q, "need") + ")" : "");
            g.drawString(font, Panels.fit(font, text, w), x, ly, done ? 0xFF4CC24C : 0xFFE0E0E0, false);
            ly += 10;
        }
        ClassStatsView.draw(g, font, cls, x, ly + 2, w, top + panelH - 28);
    }

    private List<Component> tooltip(JsonObject cls, JsonObject s) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("§6" + ClientState.str(s, "name")));
        lines.add(Component.literal(ClientState.bool(s, "active")
                ? "§7Active, " + ClientState.integer(s, "cooldown") + "s cooldown" : "§7Passive, always on"));
        String desc = ClientState.str(s, "description");
        // Wrap long descriptions by hand so the tooltip stays narrow.
        StringBuilder line = new StringBuilder();
        for (String word : desc.split(" ")) {
            if (font.width(line + " " + word) > 200 && line.length() > 0) {
                lines.add(Component.literal("§f" + line));
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lines.add(Component.literal("§f" + line));
        if (ClientState.bool(s, "kept")) {
            JsonObject base = ClientState.classDef(ClientState.str(cls, "parent"));
            lines.add(Component.literal("§8↺ " + (base != null ? ClientState.str(base, "name") : "Base class") + " skill: learned once, known in both"));
        }
        if (viewingOwnClass()) {
            if (ClientState.bool(s, "owned")) {
                lines.add(Component.literal("§aLearned"));
            } else if (!tierOpen(cls, ClientState.integer(s, "tier"))) {
                lines.add(Component.literal("§8Locked: " + tierWhy(cls, ClientState.integer(s, "tier"))));
            } else {
                int cost = ClientState.integer(s, "cost");
                lines.add(Component.literal("§e" + (cost == 0 ? "Free" : cost + " coins")));
            }
        }
        return lines;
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
