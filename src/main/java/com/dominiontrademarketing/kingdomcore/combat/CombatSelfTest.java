package com.dominiontrademarketing.kingdomcore.combat;

import java.util.ArrayList;
import java.util.List;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.gear.WeaponRolls;
import com.dominiontrademarketing.kingdomcore.registry.ModEffects;
import com.dominiontrademarketing.kingdomcore.skills.Abilities;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Boot-check tests for combat: Better Combat data for our weapons, and dodge, stagger, heavy attacks and combos. */
public final class CombatSelfTest {
    private CombatSelfTest() {}

    /** Every Kingdom Core weapon has a Better Combat swing file whose parent preset exists. */
    public static String weaponAttributes(MinecraftServer server) {
        List<String> bad = new ArrayList<>();
        int checked = 0;
        for (Item item : BuiltInRegistries.ITEM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            if (!id.getNamespace().equals(KingdomCore.MODID) || !WeaponRolls.isWeapon(item)) continue;
            checked++;
            ResourceLocation file = ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "weapon_attributes/" + id.getPath() + ".json");
            var res = server.getResourceManager().getResource(file);
            if (res.isEmpty()) {
                bad.add(id.getPath() + " has no swing file");
                continue;
            }
            try (var reader = res.get().openAsReader()) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                ResourceLocation parent = ResourceLocation.parse(json.get("parent").getAsString());
                ResourceLocation parentFile = ResourceLocation.fromNamespaceAndPath(parent.getNamespace(), "weapon_attributes/" + parent.getPath() + ".json");
                if (server.getResourceManager().getResource(parentFile).isEmpty()) bad.add(id.getPath() + ": no preset " + parent);
            } catch (Exception e) {
                bad.add(id.getPath() + ": " + e);
            }
        }
        if (checked < 15) bad.add("only " + checked + " weapons found");
        return bad.isEmpty() ? "OK " + checked + " weapons" : "FAIL " + String.join("; ", bad);
    }

    /** Dodge, stagger, heavy attacks, combos and the numbers toggle, on real mobs. */
    public static String run(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        Combat.reset();
        List<Monster> mobs = new ArrayList<>();
        try {
            hero.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            kinds(bad);
            dodge(bad, level, hero, center, mobs);
            stagger(bad, level, hero, center, mobs);
            heavy(bad, level, hero, center, mobs);
            combos(bad, level, hero, center, mobs);
            ricochet(bad, level, hero, center, mobs);
            rangedFeel(bad, level, hero, center, mobs);
            if (!CombatFx.numbersOn(hero)) bad.add("numbers start off");
            CombatFx.setNumbers(hero, false);
            if (CombatFx.numbersOn(hero)) bad.add("numbers didn't turn off");
            CombatFx.setNumbers(hero, true);
            if (!CombatFx.numbersOn(hero)) bad.add("numbers didn't turn back on");
        } finally {
            mobs.forEach(m -> m.discard());
            hero.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            Combat.reset();
        }
        return bad.isEmpty() ? "OK dodge, counter, stagger, heavy lunge/slam, shatter, combust, ricochet, ranged feel, numbers toggle" : "FAIL " + String.join("; ", bad);
    }

    private static void kinds(List<String> bad) {
        check(bad, "sword", Combat.kind(new ItemStack(Items.IRON_SWORD)), "blade");
        check(bad, "axe", Combat.kind(new ItemStack(Items.IRON_AXE)), "heavy");
        check(bad, "bow", Combat.kind(new ItemStack(Items.BOW)), "ranged");
        check(bad, "hand", Combat.kind(ItemStack.EMPTY), "fists");
        Item knife = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "alley_knife"));
        check(bad, "alley knife", Combat.kind(new ItemStack(knife)), "light");
        Item hammer = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "gatekeeper_hammer"));
        check(bad, "gatekeeper hammer", Combat.kind(new ItemStack(hammer)), "heavy");
    }

    private static void check(List<String> bad, String what, String got, String want) {
        if (!want.equals(got)) bad.add(what + " swings as " + got + ", not " + want);
    }

    private static void dodge(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        Monster mob = spawn(level, center.offset(2, 0, 0), mobs);
        var hit = hero.damageSources().mobAttack(mob);
        if (Dodge.avoids(hero, hit)) bad.add("safe without dodging");
        if (!Dodge.use(hero, 0)) bad.add("dodge refused");
        if (Dodge.use(hero, 0)) bad.add("dodge has no cooldown");
        // The dodge glide eases out (fastest first) and adds up to its distance.
        double sum = 0, last = Double.MAX_VALUE;
        for (int i = 0; i < Dodge.TICKS; i++) {
            double v = Dash.speed(Dodge.DISTANCE, Dodge.TICKS, i);
            if (v > last) bad.add("dash speeds up at tick " + i);
            last = v;
            sum += v;
        }
        if (Math.abs(sum - Dodge.DISTANCE) > 1.0E-6) bad.add("dash covers " + sum + " blocks, not " + Dodge.DISTANCE);
        if (!Dodge.avoids(hero, hit)) bad.add("dodge didn't avoid a mob hit");
        if (Dodge.avoids(hero, hero.damageSources().fall())) bad.add("dodge avoided fall damage");
        // the dodged hit opened a counter: the next hit is stronger, once
        Dodge.forget(hero.getUUID());
        float plain = hitOnce(hero, mob, 4f);
        Dodge.use(hero, 0);
        Dodge.avoids(hero, hit);
        float counter = hitOnce(hero, mob, 4f);
        if (counter < plain * 1.4f) bad.add("counter hit " + counter + " vs plain " + plain);
        float after = hitOnce(hero, mob, 4f);
        if (after > plain * 1.1f) bad.add("counter used twice");
        Dodge.forget(hero.getUUID());
    }

    private static void stagger(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        Monster mob = spawn(level, center.offset(2, 0, 2), mobs);
        Monster other = spawn(level, center.offset(3, 0, 2), mobs);
        float fresh = hitOnce(hero, other, 4f);
        int hits = 0;
        while (!mob.hasEffect(ModEffects.STAGGERED) && hits < 8) {
            hitOnce(hero, mob, 8f);
            hits++;
            if (hits == 1 && mob.hasEffect(ModEffects.STAGGERED)) bad.add("one bare-hand hit staggered");
        }
        if (!mob.hasEffect(ModEffects.STAGGERED)) {
            bad.add("no stagger after " + hits + " hits (bar " + Stagger.fill(mob, level.getServer().getTickCount()) + ")");
            return;
        }
        float staggered = hitOnce(hero, mob, 4f);
        if (staggered < fresh * 1.2f) bad.add("staggered enemy took " + staggered + " vs " + fresh);
        // a staggered enemy's swing misses
        float before = other.getHealth();
        other.invulnerableTime = 0;
        other.hurt(mob.damageSources().mobAttack(mob), 4f);
        if (other.getHealth() < before) bad.add("staggered enemy still landed a hit");
        // no stagger lock: immune right after
        mob.removeEffect(ModEffects.STAGGERED);
        for (int i = 0; i < 4; i++) hitOnce(hero, mob, 8f);
        if (mob.hasEffect(ModEffects.STAGGERED)) bad.add("staggered again with no break");
    }

    private static void heavy(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        Monster mob = spawn(level, center.offset(-2, 0, 0), mobs);
        Monster near = spawn(level, center.offset(-3, 0, 1), mobs);
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        WeaponRolls.write(axe, new com.dominiontrademarketing.kingdomcore.rules.WeaponRollSettings.Roll("common", 0, java.util.Map.of(), "", 0, "Test", ""));
        hero.setItemInHand(InteractionHand.MAIN_HAND, axe);
        float plain = hitOnce(hero, mob, 6f);
        HeavyAttacks.armForTest(hero);
        float nearBefore = near.getHealth();
        float heavy = hitOnce(hero, mob, 6f);
        if (heavy < plain * 1.4f) bad.add("heavy axe hit " + heavy + " vs plain " + plain);
        if (near.getHealth() >= nearBefore) bad.add("slam didn't hit the enemy next to the target");
        hero.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static void combos(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        Monster mob = spawn(level, center.offset(-2, 0, -2), mobs);
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        WeaponRolls.write(axe, new com.dominiontrademarketing.kingdomcore.rules.WeaponRollSettings.Roll("common", 0, java.util.Map.of(), "", 0, "Test", ""));
        hero.setItemInHand(InteractionHand.MAIN_HAND, axe);
        HeavyAttacks.armForTest(hero);
        float heavy = hitOnce(hero, mob, 6f);
        mob.setTicksFrozen(mob.getTicksRequiredToFreeze() + 100);
        HeavyAttacks.armForTest(hero);
        float shatter = hitOnce(hero, mob, 6f);
        if (shatter < heavy * 1.3f) bad.add("shatter " + shatter + " vs heavy " + heavy);
        if (mob.isFullyFrozen()) bad.add("shatter didn't break the ice");
        hero.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

        mob.removeEffect(ModEffects.STAGGERED);
        mob.setRemainingFireTicks(200);
        float plainSkill = skillHit(hero, mob, "fireball", 4f);
        float combust = skillHit(hero, mob, "meteor", 4f);
        if (combust < plainSkill * 1.25f) bad.add("combust " + combust + " vs " + plainSkill);
        mob.clearFire();
    }

    // ------------------------------------------------------------ helpers

    private static float hitOnce(FakePlayer hero, Monster mob, float amount) {
        mob.setHealth(mob.getMaxHealth());
        mob.invulnerableTime = 0;
        float before = mob.getHealth();
        mob.hurt(hero.damageSources().playerAttack(hero), amount);
        return before - mob.getHealth();
    }

    private static float skillHit(FakePlayer hero, Monster mob, String skill, float amount) {
        mob.setHealth(mob.getMaxHealth());
        mob.invulnerableTime = 0;
        float before = mob.getHealth();
        Abilities.asSkill(skill, () -> Abilities.hit(hero, mob, amount));
        return before - mob.getHealth();
    }

    /** A vindicator: no armor, not undead, and 24 health so test hits never kill it. AI off so it stays put. */
    /** Archer's Ricochet: a fully drawn arrow hit bounces a second arrow into the next enemy; a bounce never bounces again. */
    private static void ricochet(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        var r = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(level.getServer()).player(hero.getUUID());
        String classBefore = r.classId;
        java.util.Set<String> before = r.skills.get("archer");
        java.util.Set<String> owned = new java.util.HashSet<>(before == null ? java.util.Set.of() : before);
        owned.add("full_quiver");
        r.skills.put("archer", owned);
        r.classId = "archer";
        try {
            Monster first = spawn(level, center.offset(4, 0, 4), mobs);
            spawn(level, center.offset(7, 0, 4), mobs);
            net.minecraft.world.entity.projectile.Arrow shot = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
            shot.setCritArrow(true);
            java.util.function.Supplier<Integer> bounces = () -> level.getEntitiesOfClass(net.minecraft.world.entity.projectile.AbstractArrow.class,
                    first.getBoundingBox().inflate(10), a -> a.getTags().contains(com.dominiontrademarketing.kingdomcore.skills.Passives.RICOCHET)).size();
            com.dominiontrademarketing.kingdomcore.skills.Passives.ricochet(hero, first, shot);
            int made = bounces.get();
            if (made != 1) bad.add("ricochet made " + made + " bounce arrows, not 1");
            var bounce = level.getEntitiesOfClass(net.minecraft.world.entity.projectile.AbstractArrow.class, first.getBoundingBox().inflate(10),
                    a -> a.getTags().contains(com.dominiontrademarketing.kingdomcore.skills.Passives.RICOCHET));
            if (!bounce.isEmpty()) {
                if (bounce.get(0).getOwner() != hero) bad.add("ricochet arrow isn't the archer's");
                com.dominiontrademarketing.kingdomcore.skills.Passives.ricochet(hero, first, bounce.get(0));
                if (bounces.get() != made) bad.add("a ricochet arrow bounced again");
            }
            net.minecraft.world.entity.projectile.Arrow weak = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
            com.dominiontrademarketing.kingdomcore.skills.Passives.ricochet(hero, first, weak);
            if (bounces.get() != made) bad.add("a half drawn arrow bounced");
            level.getEntitiesOfClass(net.minecraft.world.entity.projectile.AbstractArrow.class, first.getBoundingBox().inflate(10),
                    a -> a.getTags().contains(com.dominiontrademarketing.kingdomcore.skills.Passives.RICOCHET)).forEach(a -> a.discard());
        } finally {
            r.classId = classBefore;
            if (before == null) r.skills.remove("archer");
            else r.skills.put("archer", before);
        }
    }

    /** Archer/Mage feel (RangedFeel): skill hits all land, faster draw, aim help, headshots, point blank, arcane burst. */
    private static void rangedFeel(List<String> bad, ServerLevel level, FakePlayer hero, BlockPos center, List<Monster> mobs) {
        // Two skill hits in the same tick both land (Minecraft used to swallow the second).
        Monster dummy = spawn(level, center.offset(-3, 0, 0), mobs);
        dummy.invulnerableTime = 0;
        float h0 = dummy.getHealth();
        Abilities.asSkill("triple_shot", () -> Abilities.hit(hero, dummy, 2f));
        float h1 = dummy.getHealth();
        Abilities.asSkill("triple_shot", () -> Abilities.hit(hero, dummy, 2f));
        if (h1 >= h0) bad.add("first skill hit did nothing");
        if (dummy.getHealth() >= h1) bad.add("second skill hit in the same tick was swallowed");
        dummy.setHealth(dummy.getMaxHealth());
        var skillArrow = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
        skillArrow.addTag(Abilities.SKILL_PROJECTILE);
        dummy.hurt(hero.damageSources().arrow(skillArrow, hero), 2f);
        float a1 = dummy.getHealth();
        dummy.hurt(hero.damageSources().arrow(skillArrow, hero), 2f);
        if (dummy.getHealth() >= a1) bad.add("second skill arrow in the same tick was swallowed");
        skillArrow.discard();

        // Hollowhorn: its arrow and both ghost arrows land on one target in the same moment (they used to be swallowed).
        dummy.setHealth(dummy.getMaxHealth());
        dummy.invulnerableTime = 0;
        ItemStack horn = new ItemStack(com.dominiontrademarketing.kingdomcore.registry.ModItems.drop("hollowhorn"));
        var main = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), horn);
        dummy.hurt(hero.damageSources().arrow(main, hero), 4f);
        for (int g = 0; g < com.dominiontrademarketing.kingdomcore.item.SecretItems.Hollowhorn.GHOST_ARROWS; g++) {
            float before = dummy.getHealth();
            var ghost = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
            ghost.addTag(com.dominiontrademarketing.kingdomcore.item.SecretItems.Hollowhorn.GHOST_TAG);
            dummy.hurt(hero.damageSources().arrow(ghost, hero), 2f);
            if (dummy.getHealth() >= before) bad.add("Hollowhorn ghost arrow " + (g + 1) + " was swallowed on the arrow's target");
            ghost.discard();
        }
        main.discard();

        // Faster draw: 15 ticks is a full-power shot for an Archer.
        if (net.minecraft.world.item.BowItem.getPowerForTime(RangedFeel.drawCharge(RangedFeel.FULL_DRAW_TICKS)) < 1f) bad.add("a full draw isn't full power");
        if (RangedFeel.FULL_DRAW_TICKS > 10) bad.add("full draw takes " + RangedFeel.FULL_DRAW_TICKS + " ticks");
        // Quick shot: a tap rests the bow for the rest of a full draw; a full draw has no rest.
        if (RangedFeel.quickShotRest(2) != RangedFeel.FULL_DRAW_TICKS - 2) bad.add("tap rest is " + RangedFeel.quickShotRest(2));
        if (RangedFeel.quickShotRest(RangedFeel.FULL_DRAW_TICKS) != 0) bad.add("a full draw still rests the bow");

        // Aim help: an arrow shot just past an enemy curves onto it; one shot far off doesn't.
        Monster mark = spawn(level, center.offset(10, 0, 0), mobs);
        Vec3 c = mark.getBoundingBox().getCenter();
        var shot = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
        shot.setPos(c.x - 10, c.y, c.z - 0.6);
        shot.setDeltaMovement(3, 0, 0);
        shot.setBaseDamage(2.0);
        RangedFeel.aim(hero, shot);
        if (Math.abs(shot.getDeltaMovement().length() - 3 * RangedFeel.ARROW_SPEED) > 0.01) bad.add("archer arrow not faster");
        if (Math.abs(shot.getBaseDamage() * RangedFeel.ARROW_SPEED - 2.0 * RangedFeel.SHOT_DAMAGE) > 0.01) bad.add("archer arrow damage isn't 85% of the old shot");
        for (int i = 0; i < 3; i++) RangedFeel.steer(shot);
        if (shot.getDeltaMovement().z <= 0.01) bad.add("aimed arrow didn't curve toward the enemy (" + shot.getDeltaMovement() + ")");
        if (shot.getDeltaMovement().normalize().dot(c.subtract(shot.position()).normalize()) < Math.cos(Math.toRadians(1))) {
            bad.add("aimed arrow 3.4 degrees off isn't on target after its nudges (" + shot.getDeltaMovement() + ")");
        }
        var wide = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
        wide.setPos(c.x - 10, c.y, c.z - 6);
        wide.setDeltaMovement(3, 0, 0);
        RangedFeel.aim(hero, wide);
        for (int i = 0; i < 3; i++) RangedFeel.steer(wide);
        if (Math.abs(wide.getDeltaMovement().z) > 1.0E-6) bad.add("arrow 30 degrees off still homed");

        // Headshots: an arrow at head height counts, one at the legs or a skill arrow doesn't.
        var head = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
        head.setPos(mark.getX() - 2, mark.getY() + mark.getBbHeight() * 0.9, mark.getZ());
        head.setDeltaMovement(3, 0, 0);
        if (!RangedFeel.headshot(head, mark)) bad.add("head-high arrow wasn't a headshot");
        head.setPos(mark.getX() - 2, mark.getY() + 0.5, mark.getZ());
        if (RangedFeel.headshot(head, mark)) bad.add("leg-high arrow was a headshot");
        head.setPos(mark.getX() - 2, mark.getY() + mark.getBbHeight() * 0.9, mark.getZ());
        head.addTag(Abilities.SKILL_PROJECTILE);
        if (RangedFeel.headshot(head, mark)) bad.add("skill arrow counted as a headshot");
        shot.discard();
        wide.discard();
        head.discard();

        // Point blank: close enemies are shoved away, far ones aren't.
        dummy.setDeltaMovement(Vec3.ZERO);
        if (!RangedFeel.pointBlank(hero, dummy)) bad.add("no point-blank shove at 3 blocks");
        else if (dummy.getDeltaMovement().x > -0.3) bad.add("point-blank shove too weak or wrong way (" + dummy.getDeltaMovement() + ")");
        if (RangedFeel.pointBlank(hero, mark)) bad.add("point-blank shove at 10 blocks");

        // Triple Shot: all three arrows curve onto the enemy at the crosshair, even with another enemy right by a
        // side arrow's line. Its own lane, clear of the mobs the other checks left standing.
        Monster focusMark = spawn(level, center.offset(10, 0, -6), mobs);
        Monster side = spawn(level, center.offset(10, 0, -5), mobs);
        Vec3 fc = focusMark.getBoundingBox().getCenter();
        Vec3 heroAt = hero.position();
        float yRot = hero.getYRot(), xRot = hero.getXRot();
        hero.moveTo(fc.x - 10, focusMark.getY(), fc.z, 0, 0);
        hero.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, fc);
        var arrowsBox = hero.getBoundingBox().inflate(3);
        level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Arrow.class, arrowsBox).forEach(net.minecraft.world.entity.Entity::discard);
        var focus = RangedFeel.focusTarget(hero);
        if (focus != focusMark) bad.add("Triple Shot focus is " + (focus == null ? "nobody" : focus == side ? "the side enemy" : focus.toString()));
        com.dominiontrademarketing.kingdomcore.skills.ArcherSkills.tripleShot(hero);
        var fan = level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Arrow.class, arrowsBox, a -> a.getTags().contains(Abilities.SKILL_PROJECTILE));
        if (fan.size() != 3) bad.add("Triple Shot made " + fan.size() + " arrows");
        for (var a : fan) {
            int id = RangedFeel.aimTargetId(a);
            if (id != focusMark.getId()) bad.add("a Triple Shot arrow aims at " + (id == side.getId() ? "the side enemy" : id < 0 ? "nothing" : "entity " + id));
            a.discard();
        }
        side.discard();
        focusMark.discard();
        hero.moveTo(heroAt.x, heroAt.y, heroAt.z, yRot, xRot);

        // Arcane Burst: every 4th bolt hit.
        RangedFeel.reset();
        for (int i = 1; i <= 3; i++) if (RangedFeel.arcaneCharge(hero)) bad.add("bolt " + i + " burst early");
        if (!RangedFeel.arcaneCharge(hero)) bad.add("4th bolt didn't burst");
        if (RangedFeel.charge(hero) != 0) bad.add("charge didn't restart after a burst");
    }

    private static Monster spawn(ServerLevel level, BlockPos pos, List<Monster> mobs) {
        Monster m = EntityType.VINDICATOR.create(level);
        m.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        m.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.COMMAND, null);
        m.setNoAi(true);
        m.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        level.addFreshEntity(m);
        mobs.add(m);
        return m;
    }
}
