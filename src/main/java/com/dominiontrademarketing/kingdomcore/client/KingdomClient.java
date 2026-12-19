package com.dominiontrademarketing.kingdomcore.client;

import java.util.List;

import org.lwjgl.glfw.GLFW;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.network.KingdomActionPayload;
import com.dominiontrademarketing.kingdomcore.registry.ModEntities;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/** Client only: keybinds, the HUD, screens and the NPC/companion renderer. */
public final class KingdomClient {
    private static final String CATEGORY = "key.categories.kingdom_core";

    /** Ability keys Z, X, C, V and companion key G. Players can change them in Controls. */
    private static final List<KeyMapping> ACTION_KEYS = List.of(
            new KeyMapping("key.kingdom_core.ability_1", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY),
            new KeyMapping("key.kingdom_core.ability_2", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY),
            new KeyMapping("key.kingdom_core.ability_3", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY),
            new KeyMapping("key.kingdom_core.ability_4", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, CATEGORY),
            new KeyMapping("key.kingdom_core.companion", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY));
    private static final KeyMapping SKILLS_KEY =
            new KeyMapping("key.kingdom_core.skills", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY);
    private static final KeyMapping QUESTS_KEY =
            new KeyMapping("key.kingdom_core.quests", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);
    private static final KeyMapping CURSE_KEY =
            new KeyMapping("key.kingdom_core.curse", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Y, CATEGORY);
    private static final KeyMapping POUCH_KEY =
            // Alt+P: plain P is the town map (TownClient), and every other plain letter is taken
            new KeyMapping("key.kingdom_core.pouch", net.neoforged.neoforge.client.settings.KeyConflictContext.IN_GAME,
                    net.neoforged.neoforge.client.settings.KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_P, CATEGORY);
    private static final KeyMapping GUIDE_KEY =
            new KeyMapping("key.kingdom_core.guide", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, CATEGORY);

    /** Dodge: tap Left Alt (a tap, so Alt + another key for the other Kingdom keys never dodges). */
    private static final KeyMapping DODGE_KEY =
            new KeyMapping("key.kingdom_core.dodge", net.neoforged.neoforge.client.settings.KeyConflictContext.IN_GAME,
                    InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, CATEGORY);
    /** Longest press, in ticks, that still counts as a tap. */
    private static final int DODGE_TAP_TICKS = 8;
    private static int dodgeHeld = -1;
    /** Dodge taps sent to the server (the agent play test reads it). */
    public static int dodgesSent = 0;
    private static boolean dodgeComboKey = false;

    private KingdomClient() {}

    public static void init(IEventBus modBus) {
        modBus.addListener(KingdomClient::onRegisterKeys);
        modBus.addListener(KingdomClient::onRegisterRenderers);
        modBus.addListener(KingdomClient::onRegisterGuiLayers);
        TownClient.init(modBus);
        VitalsHud.init(modBus);
        RewardToasts.init();
        TravelClient.init(modBus);
        KingdomMenu.init(modBus);
        Nav.init();
        TitleBanner.init();
        com.dominiontrademarketing.kingdomcore.client.map.MapLandmarks.init(modBus);
        MatesClient.init(modBus);
        WorldToScreen.init();
        TargetPlate.init(modBus);
        EnemyOutline.init();
        KingdomPreview.init(modBus);
        QuestMarkers.init(modBus);
        LootBeams.init();
        CombatFxClient.init();
        RangedFeelClient.init();
        DashClient.init();
        ShoulderCam.init(modBus);
        CameraFeel.init();
        OreSenseClient.init();
        Ambience.init(modBus);
        Brightness.init();
        NeoForge.EVENT_BUS.addListener(KingdomClient::onKey);
        Notice.init();
        NeoForge.EVENT_BUS.addListener(KingdomClient::onScreenInit);
        NeoForge.EVENT_BUS.addListener(KingdomClient::onScreenClick);
        com.dominiontrademarketing.kingdomcore.skills.ArcherAmmo.clientIsArcher =
                p -> p == net.minecraft.client.Minecraft.getInstance().player && com.dominiontrademarketing.kingdomcore.skills.ArcherAmmo.ARCHER.equals(ClientState.family());
        LayoutTest.register();
        PlaytestClient.register();
        NeoForge.EVENT_BUS.addListener(KingdomClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(KingdomClient::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(DepthHud::onBossBar);
    }

    /** The key currently bound to skill slot {@code slot} (0 to 3), like "Z". */
    public static String keyName(int slot) {
        return ACTION_KEYS.get(slot).getTranslatedKeyMessage().getString();
    }

    /** The key that opens the Kingdom menu, like "`". */
    public static String menuKeyName() {
        return KingdomMenu.keyName();
    }

    /** The key bound to the quest log, like "J". */
    public static String questKeyName() {
        return QUESTS_KEY.getTranslatedKeyMessage().getString();
    }

    private static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        ACTION_KEYS.forEach(event::register);
        event.register(SKILLS_KEY);
        event.register(CURSE_KEY);
        event.register(QUESTS_KEY);
        event.register(GUIDE_KEY);
        event.register(POUCH_KEY);
        event.register(DODGE_KEY);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.COMPANION.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEntities.ANIMAL_COMPANION.get(), AnimalCompanionRenderer::new);
        event.registerEntityRenderer(ModEntities.NPC.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEntities.GUARDIAN.get(), GuardianRenderer::new);
        event.registerEntityRenderer(ModEntities.RAID_CAPTAIN.get(), CaptainRenderer::new);
        event.registerEntityRenderer(ModEntities.ROOST_BEAST.get(), BeastRenderer::new);
        event.registerEntityRenderer(ModEntities.RAID_TROOPER.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEntities.TRAINING_DUMMY.get(), SkinnedHumanoidRenderer::new);
        EnemyRenderers.register(event);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "hud"), HudLayer::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "depth"), DepthHud::render);
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientState.clear();
        KingdomPreview.clear();
        DepthHud.clear();
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        OtherModKeys.freeOnce();
        if (mc.player == null || mc.getConnection() == null) return;
        VeilstepDash.tick(mc);
        for (int i = 0; i < ACTION_KEYS.size(); i++) {
            while (ACTION_KEYS.get(i).consumeClick()) {
                PacketDistributor.sendToServer(new KingdomActionPayload(i, moveInput(mc)));
            }
        }
        tickDodge(mc);
        while (CURSE_KEY.consumeClick()) {
            PacketDistributor.sendToServer(new KingdomActionPayload(KingdomActionPayload.CURSE));
        }
        while (SKILLS_KEY.consumeClick()) {
            if (mc.screen == null) mc.setScreen(new SkillScreen(false));
        }
        while (QUESTS_KEY.consumeClick()) {
            if (mc.screen == null) mc.setScreen(new QuestLogScreen());
        }
        while (POUCH_KEY.consumeClick()) {
            if (mc.screen == null) mc.player.connection.sendCommand("kingdom pouch");
        }
        while (GUIDE_KEY.consumeClick()) {
            if (mc.screen == null) mc.player.connection.sendCommand("kingdom guide");
        }
    }

    /** The dodge key, like "Left Alt". */
    public static String dodgeKeyName() {
        return DODGE_KEY.getTranslatedKeyMessage().getString();
    }

    /** Dodges on release of a short tap. Any other key pressed while it's held (Alt + P and so on) cancels the dodge. */
    private static void tickDodge(Minecraft mc) {
        while (DODGE_KEY.consumeClick()) {
            // presses are handled on release below
        }
        boolean down = DODGE_KEY.isDown() && mc.screen == null;
        if (down) {
            if (dodgeHeld < 0) {
                dodgeHeld = 0;
                dodgeComboKey = false;
            } else {
                dodgeHeld++;
            }
            return;
        }
        if (dodgeHeld >= 0 && dodgeHeld <= DODGE_TAP_TICKS && !dodgeComboKey && mc.screen == null) {
            PacketDistributor.sendToServer(new KingdomActionPayload(KingdomActionPayload.DODGE, moveInput(mc)));
            dodgesSent++;
        }
        dodgeHeld = -1;
    }

    private static void onKey(net.neoforged.neoforge.client.event.InputEvent.Key event) {
        if (dodgeHeld >= 0 && event.getAction() == GLFW.GLFW_PRESS && !DODGE_KEY.isActiveAndMatches(InputConstants.getKey(event.getKey(), event.getScanCode()))) {
            dodgeComboKey = true;
        }
    }

    /** The key bound to the loot pouch, like "Alt + P". */
    public static String pouchKeyName() {
        return POUCH_KEY.getTranslatedKeyMessage().getString();
    }

    /**
     * A Stash button just below the inventory panel, on the right (the Kingdom menu's icon row above the panel already
     * opens the pouch). It follows the panel when the recipe book slides it sideways. Stash puts all loot and junk in
     * the pouch without leaving the inventory.
     */
    private static void onScreenInit(net.neoforged.neoforge.client.event.ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen inv)) return;
        int w = 44;
        net.minecraft.client.gui.components.Button b = new net.minecraft.client.gui.components.Button(0, 0, w, 14,
                net.minecraft.network.chat.Component.literal("Stash"), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null) mc.player.connection.sendCommand("kingdom pouch deposit quiet");
                }, java.util.function.Supplier::get) {
            @Override
            protected void renderWidget(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
                setX(inv.getGuiLeft() + inv.getXSize() - w);
                setY(inv.getGuiTop() + inv.getYSize() + 2);
                super.renderWidget(g, mouseX, mouseY, partialTick);
            }
        };
        b.setX(inv.getGuiLeft() + inv.getXSize() - w);
        b.setY(inv.getGuiTop() + inv.getYSize() + 2);
        b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(net.minecraft.network.chat.Component.literal(
                "Put all loot (mob drops, ores, boss materials) and junk blocks (cobblestone, dirt, gravel, seeds...) "
                        + "in your pouch in one click. Junk in your hotbar stays. Tip: Alt-click any stack to send just that one ("
                        + pouchKeyName() + " opens the pouch).")));
        event.addListener(b);
        // The menu row above the panel now shows the six groups, so the pouch would be two clicks away
        // (Character, then Pouch). A Pouch button next to Stash keeps it one click, like SkyBlock's sack button.
        int pw = 44;
        net.minecraft.client.gui.components.Button pouch = new net.minecraft.client.gui.components.Button(0, 0, pw, 14,
                net.minecraft.network.chat.Component.literal("Pouch"), btn -> KingdomMenu.open(KingdomMenu.Tab.POUCH),
                java.util.function.Supplier::get) {
            @Override
            protected void renderWidget(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
                setX(inv.getGuiLeft() + inv.getXSize() - w - 2 - pw);
                setY(inv.getGuiTop() + inv.getYSize() + 2);
                super.renderWidget(g, mouseX, mouseY, partialTick);
            }
        };
        pouch.setX(inv.getGuiLeft() + inv.getXSize() - w - 2 - pw);
        pouch.setY(inv.getGuiTop() + inv.getYSize() + 2);
        pouch.setTooltip(net.minecraft.client.gui.components.Tooltip.create(net.minecraft.network.chat.Component.literal(
                "Open your loot pouch (" + pouchKeyName() + ").")));
        event.addListener(pouch);
    }

    /**
     * Alt-click a stack in your own inventory, in the inventory or any chest-like screen, to send it to the pouch;
     * Alt + Shift-click sends every stack of that item. Tools, armour and named items are left alone.
     */
    private static void onScreenClick(net.neoforged.neoforge.client.event.ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !net.minecraft.client.gui.screens.Screen.hasAltDown()) return;
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen)) return;
        if (screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.containerMenu.getCarried().isEmpty()) return;
        net.minecraft.world.inventory.Slot slot = screen.getSlotUnderMouse();
        if (slot == null || slot.container != mc.player.getInventory() || slot.getContainerSlot() >= 36 || !slot.hasItem()) return;
        if (!PouchScreen.fits(slot.getItem())) return;
        mc.player.connection.sendCommand("kingdom pouch put " + slot.getContainerSlot() + " "
                + net.minecraft.client.gui.screens.Screen.hasShiftDown() + " quiet");
        event.setCanceled(true);
    }

    /** The movement keys held right now, for dodges that go the way the player steers. */
    private static int moveInput(Minecraft mc) {
        int in = 0;
        if (mc.options.keyUp.isDown()) in |= KingdomActionPayload.FORWARD;
        if (mc.options.keyDown.isDown()) in |= KingdomActionPayload.BACK;
        if (mc.options.keyLeft.isDown()) in |= KingdomActionPayload.LEFT;
        if (mc.options.keyRight.isDown()) in |= KingdomActionPayload.RIGHT;
        return in;
    }
}
