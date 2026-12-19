package com.dominiontrademarketing.kingdomcore.boss.gate;

import java.util.ArrayList;
import java.util.List;

import com.dominiontrademarketing.kingdomcore.registry.ModGateBosses;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Boot check for the Act 2 gate bosses (the dungeon arena check already spawns each one with its home point and
 * rolls its loot). This checks the fight rules (the Rootmother's thornlings feed her, up to a cap): punish windows double the damage, wards cut it, the Drowned Bishop's
 * wave hits only on its front, his tide brings servants and wards him until they fall.
 */
public final class GateBossSelfTest {
    private GateBossSelfTest() {}

    public static String run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        List<String> bad = new ArrayList<>();
        if (GateBoss.BAR_HEALTH * 4 > 1024) bad.add("bar health x4 party scaling passes Minecraft's 1024 cap");
        if (GateBoss.takenDamage(10, true, false) != 20f || GateBoss.takenDamage(10, false, true) != 3f || GateBoss.takenDamage(10, false, false) != 10f) {
            bad.add("stun/ward damage rule");
        }
        if (!DrownedBishop.onWaveFront(5.0, 5.2) || DrownedBishop.onWaveFront(2.0, 5.2) || DrownedBishop.onWaveFront(9.0, 5.2)) bad.add("wave front");
        if (DrownedBishop.tideAt(0) <= DrownedBishop.tideAt(1) || DrownedBishop.tideAt(2) != 0f) bad.add("tide thresholds");
        if (DrownedBishop.servantsFor(1) < 3 || DrownedBishop.servantsFor(4) <= DrownedBishop.servantsFor(1)) bad.add("tide servants by party size");

        BlockPos at = level.getSharedSpawnPos().offset(-300, 0, -300).atY(210);
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        DrownedBishop bishop = ModGateBosses.DROWNED_BISHOP.get().create(level);
        try {
            if (bishop == null) return "FAIL drowned bishop didn't create";
            bishop.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(bishop);
            float plain = hit(level, bishop);
            if (bishop.getMaxHealth() > 1024 || bishop.hitShare() > 0.2f || plain > 10f * bishop.hitShare() + 0.01f) {
                bad.add("bishop health " + bishop.getMaxHealth() + " share " + bishop.hitShare() + " plain hit " + plain);
            }
            bishop.stun(40);
            float stunned = hit(level, bishop);
            if (!bishop.isStunned()) bad.add("stun didn't take");
            if (plain <= 0 || stunned < plain * 1.8f) bad.add("stunned hit " + stunned + " vs plain " + plain);
            for (int i = 0; i < 45; i++) bishop.tick();
            if (bishop.isStunned()) bad.add("stun didn't end");
            int tide = bishop.testTide(level);
            if (tide < 3) bad.add("tide brought " + tide + " servants");
            if (!bishop.warded()) bad.add("tide didn't ward him");
            float warded = hit(level, bishop);
            if (warded > plain * 0.5f) bad.add("warded hit " + warded + " vs plain " + plain);
            bishop.killServants(level);
            bishop.tick();
            if (bishop.warded()) bad.add("ward stayed after the servants fell");
        } finally {
            if (bishop != null) {
                bishop.killServants(level);
                bishop.discard();
            }
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
        String titan = forgeTitan(level, at, bad);
        String roots = rootmother(level, at, bad);
        String wyrm = stormWyrm(level, at, bad);
        String choir = paleChoir(level, at, bad);
        String oath = oathbreaker(level, at, bad);
        String king = hollowKing(level, at, bad);
        return bad.isEmpty() ? "OK drowned bishop: stun x2, ward x0.3, wave front, tide servants + ward; " + titan + "; " + roots + "; " + wyrm + "; " + choir + "; " + oath + "; " + king : "FAIL " + String.join("; ", bad);
    }

    /** Kharzul the Forge Titan: plates soak hits, the back plate only from behind, broken plates expose the core. */
    private static String forgeTitan(ServerLevel level, BlockPos at, List<String> bad) {
        Vec3 north = new Vec3(0, 0, -1);
        if (!ForgeTitan.fromBehind(north, new Vec3(0, 0, 3)) || ForgeTitan.fromBehind(north, new Vec3(0, 0, -3)) || ForgeTitan.fromBehind(north, new Vec3(3, 0, 0))) {
            bad.add("titan back-hit direction");
        }
        if (!ForgeTitan.slamHits(5, ForgeTitan.SLAM_RADIUS) || ForgeTitan.slamHits(ForgeTitan.SLAM_RADIUS + 1, ForgeTitan.SLAM_RADIUS)) bad.add("titan slam radius");
        Vec3 a = Vec3.ZERO, b = new Vec3(16, 0, 0);
        if (!ForgeTitan.inLane(new Vec3(8, 0, 0.5), a, b, ForgeTitan.LANE_HALF_WIDTH) || ForgeTitan.inLane(new Vec3(8, 0, 2.5), a, b, ForgeTitan.LANE_HALF_WIDTH)
                || ForgeTitan.inLane(new Vec3(-2, 0, 0), a, b, ForgeTitan.LANE_HALF_WIDTH)) {
            bad.add("titan molten lane");
        }
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        ForgeTitan titan = ModGateBosses.FORGE_TITAN.get().create(level);
        try {
            if (titan == null) {
                bad.add("forge titan didn't create");
                return "";
            }
            titan.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(titan);
            float plated = hit(level, titan);
            if (titan.testPlateDamage(ForgeTitan.PLATE_RIGHT) <= 0) bad.add("titan plate took nothing from a hit");
            // A hit with no direction counts as from the front: it never reaches the back plate.
            if (titan.testPlateDamage(ForgeTitan.PLATE_BACK) > 0) bad.add("front hit reached the back plate");
            float big = titan.plateHealth() + 1;
            titan.testPlateHit(ForgeTitan.PLATE_RIGHT, big);
            titan.testPlateHit(ForgeTitan.PLATE_LEFT, big);
            if (!titan.plateBroken(ForgeTitan.PLATE_RIGHT) || !titan.plateBroken(ForgeTitan.PLATE_LEFT)) bad.add("shoulder plates didn't break");
            if (titan.coreExposed()) bad.add("core exposed with the back plate on");
            float backOnly = hit(level, titan);
            if (titan.testPlateDamage(ForgeTitan.PLATE_BACK) > 0) bad.add("front hit broke into the back plate");
            titan.testPlateHit(ForgeTitan.PLATE_BACK, big);
            if (!titan.coreExposed()) bad.add("core not exposed after all plates broke");
            float exposed = hit(level, titan);
            if (plated <= 0 || exposed < plated * 2f) bad.add("titan exposed hit " + exposed + " vs plated " + plated);
            if (backOnly > plated * 1.2f) bad.add("titan front hit with only the back plate " + backOnly + " vs plated " + plated);
            return "titan plates x" + ForgeTitan.PLATED + " (back from behind), core exposed, slam/lanes";
        } finally {
            if (titan != null) titan.discard();
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** Vorath the Rootmother: lash cone, bloom thresholds, thornlings feed her up to the cap and stop when they fall. */
    private static String rootmother(ServerLevel level, BlockPos at, List<String> bad) {
        Vec3 north = new Vec3(0, 0, -1);
        double r = Rootmother.LASH_RANGE, cos = Rootmother.LASH_HALF_ANGLE_COS;
        if (!Rootmother.inCone(Vec3.ZERO, north, new Vec3(0, 0, -5), r, cos) || !Rootmother.inCone(Vec3.ZERO, north, new Vec3(3, 0, -4), r, cos)
                || Rootmother.inCone(Vec3.ZERO, north, new Vec3(0, 0, 4), r, cos) || Rootmother.inCone(Vec3.ZERO, north, new Vec3(5, 0, 0.5), r, cos)
                || Rootmother.inCone(Vec3.ZERO, north, new Vec3(0, 0, -(r + 1)), r, cos)) {
            bad.add("rootmother lash cone");
        }
        if (Rootmother.bloomAt(0) <= Rootmother.bloomAt(1) || Rootmother.bloomAt(1) <= Rootmother.bloomAt(2) || Rootmother.bloomAt(3) != 0f) bad.add("bloom thresholds");
        if (Rootmother.thornlingsFor(1) < 3 || Rootmother.thornlingsFor(4) <= Rootmother.thornlingsFor(1)) bad.add("thornlings by party size");
        float cap = 250 * Rootmother.REGROW_CAP;
        if (Rootmother.regrow(250, 0, 0) != 0f || Rootmother.regrow(250, 3, 0) <= 0f || Rootmother.regrow(250, 3, cap) != 0f
                || Rootmother.regrow(250, 50, cap - 1f) > 1.001f) {
            bad.add("regrow rule");
        }
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        Rootmother mother = ModGateBosses.ROOTMOTHER.get().create(level);
        try {
            if (mother == null) {
                bad.add("rootmother didn't create");
                return "";
            }
            mother.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(mother);
            float plain = hit(level, mother);
            if (plain <= 0 || plain > 10f * mother.hitShare() + 0.01f) bad.add("rootmother plain hit " + plain);
            int came = mother.testBloom(level);
            if (came < 3) bad.add("bloom brought " + came + " thornlings");
            if (mother.warded()) bad.add("rootmother warded during a bloom (she should only regrow)");
            mother.setHealth(mother.getMaxHealth() * 0.85f); // above the first bloom's 75%, so no second bloom starts
            float before = mother.getHealth();
            for (int i = 0; i < 40; i++) {
                mother.tickCount++; // the level counts ticks, not tick() itself
                mother.tick();
            }
            float fed = mother.getHealth() - before;
            if (fed <= 0) bad.add("thornlings didn't feed her");
            if (fed > mother.getMaxHealth() * Rootmother.REGROW_CAP + 0.01f) bad.add("regrew past the cap: " + fed);
            mother.killThornlings(level);
            mother.tick();
            if (mother.thornlingsAlive() != 0) bad.add("fallen thornlings still counted");
            float after = mother.getHealth();
            for (int i = 0; i < 40; i++) {
                mother.tickCount++; // the level counts ticks, not tick() itself
                mother.tick();
            }
            if (mother.getHealth() > after + 0.01f) bad.add("she regrew with no thornlings");
            return "rootmother lash cone, blooms 75/50/25, thornlings feed (cap " + Rootmother.REGROW_CAP + ") and stop";
        } finally {
            if (mother != null) {
                mother.killThornlings(level);
                mother.discard();
            }
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** Sereth the Storm Wyrm: storm thresholds, the eye, dives run past the target and a missed dive dazes it. */
    private static String stormWyrm(ServerLevel level, BlockPos at, List<String> bad) {
        if (StormWyrm.stormAt(0) <= StormWyrm.stormAt(1) || StormWyrm.stormAt(2) != 0f) bad.add("storm thresholds");
        if (!StormWyrm.inEye(StormWyrm.EYE_RADIUS - 1) || StormWyrm.inEye(StormWyrm.EYE_RADIUS + 1)) bad.add("eye of the storm");
        Vec3 end = StormWyrm.diveEnd(Vec3.ZERO, new Vec3(10, 0, 0));
        if (end.x < 10 + StormWyrm.DIVE_OVERSHOOT - 0.01 || Math.abs(end.z) > 0.01) bad.add("dive end " + end);
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        StormWyrm wyrm = ModGateBosses.STORM_WYRM.get().create(level);
        try {
            if (wyrm == null) {
                bad.add("storm wyrm didn't create");
                return "";
            }
            wyrm.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(wyrm);
            float plain = hit(level, wyrm);
            if (plain <= 0 || plain > 10f * wyrm.hitShare() + 0.01f) bad.add("storm wyrm plain hit " + plain);
            if (!wyrm.testDiveMiss(wyrm.position().add(8, 0, 0))) bad.add("a missed dive didn't daze it");
            float dazed = hit(level, wyrm);
            if (dazed < plain * 1.8f) bad.add("dazed wyrm hit " + dazed + " vs plain " + plain);
            for (int i = 0; i < StormWyrm.SKID_TICKS + 5; i++) wyrm.tick();
            if (wyrm.isStunned()) bad.add("wyrm daze didn't end");
            int ran = wyrm.testStorm();
            if (ran < StormWyrm.STORM_WINDUP + StormWyrm.STORM_TICKS || wyrm.storming()) bad.add("storm ran " + ran + " ticks");
            if (wyrm.isDeadOrDying()) bad.add("its own storm hurt it");
            return "storm wyrm missed dive dazes, storm 66/33 with a safe eye";
        } finally {
            if (wyrm != null) wyrm.discard();
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** The Pale Choir: chord rings (the safe one never hits), crescendo wards it until all three voices are silenced. */
    private static String paleChoir(ServerLevel level, BlockPos at, List<String> bad) {
        if (PaleChoir.band(1) != 0 || PaleChoir.band(5) != 1 || PaleChoir.band(9) != 2 || PaleChoir.band(13) != -1) bad.add("chord rings");
        for (int safe = 0; safe < PaleChoir.BANDS; safe++) {
            double inSafe = PaleChoir.BAND_WIDTH * safe + 1;
            if (PaleChoir.chordHits(inSafe, safe) || !PaleChoir.chordHits(PaleChoir.BAND_WIDTH * ((safe + 1) % PaleChoir.BANDS) + 1, safe)) bad.add("chord safe ring " + safe);
        }
        if (PaleChoir.chordHits(20, 0)) bad.add("chord hits far outside its rings");
        if (PaleChoir.crescendoAt(0) <= PaleChoir.crescendoAt(1) || PaleChoir.crescendoAt(2) != 0f) bad.add("crescendo thresholds");
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        PaleChoir choir = ModGateBosses.PALE_CHOIR.get().create(level);
        try {
            if (choir == null) {
                bad.add("pale choir didn't create");
                return "";
            }
            choir.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(choir);
            float plain = hit(level, choir);
            if (plain <= 0 || plain > 10f * choir.hitShare() + 0.01f) bad.add("pale choir plain hit " + plain);
            choir.testCrescendo();
            if (choir.voiceCount() != 3) bad.add("crescendo lit " + choir.voiceCount() + " voices");
            if (!choir.warded()) bad.add("crescendo didn't ward it");
            float warded = hit(level, choir);
            if (warded > plain * 0.5f) bad.add("singing choir hit " + warded + " vs plain " + plain);
            choir.testSilenceAll();
            if (choir.warded()) bad.add("ward stayed after all voices fell silent");
            if (!choir.isStunned()) bad.add("silenced choir not dazed");
            return "pale choir chord safe ring, crescendo ward until 3 voices silenced";
        } finally {
            if (choir != null) choir.discard();
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** Sir Aldric: a dodged or blocked overhead staggers him, lanes and lunges line up, the steed throws him after its charges. */
    private static String oathbreaker(ServerLevel level, BlockPos at, List<String> bad) {
        if (!Oathbreaker.staggers(true, 0) || Oathbreaker.staggers(true, 1) || Oathbreaker.staggers(false, 0)) bad.add("overhead stagger rule");
        net.minecraft.world.phys.Vec3 o = net.minecraft.world.phys.Vec3.ZERO, t = new net.minecraft.world.phys.Vec3(10, 0, 0);
        if (Oathbreaker.lungeEnd(o, t).x < 10 + Oathbreaker.LUNGE_OVERSHOOT - 0.01) bad.add("lunge stops short of its target");
        net.minecraft.world.phys.Vec3 lane = Oathbreaker.laneEnd(o, new net.minecraft.world.phys.Vec3(5, 0, 0));
        if (Math.abs(lane.x - Oathbreaker.CHARGE_LENGTH) > 0.01) bad.add("charge lane length " + lane.x);
        if (!Oathbreaker.inLane(o, lane, new net.minecraft.world.phys.Vec3(8, 0, 0.8)) || Oathbreaker.inLane(o, lane, new net.minecraft.world.phys.Vec3(8, 0, 2))
                || Oathbreaker.inLane(o, lane, new net.minecraft.world.phys.Vec3(-2, 0, 0))) bad.add("charge lane width");
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        Oathbreaker knight = ModGateBosses.OATHBREAKER.get().create(level);
        try {
            if (knight == null) {
                bad.add("oathbreaker didn't create");
                return "";
            }
            knight.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(knight);
            float plain = hit(level, knight);
            if (plain <= 0 || plain > 10f * knight.hitShare() + 0.01f) bad.add("oathbreaker plain hit " + plain);
            knight.testSummon();
            if (!knight.warded()) bad.add("summoning steed didn't ward him");
            knight.testMount();
            if (!knight.mounted() || knight.chargesLeft() != Oathbreaker.CHARGES) bad.add("steed didn't arrive with " + Oathbreaker.CHARGES + " charges");
            knight.testLastCharge();
            if (knight.mounted()) bad.add("still mounted after the last charge");
            if (!knight.isStunned()) bad.add("thrown knight not dazed");
            float dazed = hit(level, knight);
            if (dazed < plain * 1.5f) bad.add("thrown knight hit " + dazed + " vs plain " + plain);
            return "oathbreaker overhead stagger, lunge + lanes, steed ward then thrown after " + Oathbreaker.CHARGES + " charges";
        } finally {
            if (knight != null) knight.discard();
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static String hollowKing(ServerLevel level, BlockPos at, List<String> bad) {
        if (HollowKing.phaseAt(1f) != 1 || HollowKing.phaseAt(0.6f) != 2 || HollowKing.phaseAt(0.2f) != 3) bad.add("hollow king phases");
        if (HollowKing.staggerFor(3) <= HollowKing.staggerFor(1)) bad.add("crownless stagger not longer");
        net.minecraft.world.phys.Vec3 o = net.minecraft.world.phys.Vec3.ZERO, t = new net.minecraft.world.phys.Vec3(10, 0, 0);
        if (Math.abs(HollowKing.stepSpot(o, t).x - (10 + HollowKing.STEP_BEHIND)) > 0.01) bad.add("ash step not behind the target");
        java.util.Random r = new java.util.Random(7);
        int last = -1;
        for (int i = 0; i < 20; i++) {
            List<Integer> round = HollowKing.echoRound(r, last);
            if (new java.util.HashSet<>(round).size() != HollowKing.ECHOES.size()) bad.add("echo round misses a move: " + round);
            if (round.get(0) == last) bad.add("echo repeats across rounds");
            last = round.get(round.size() - 1);
        }
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        HollowKing boss = ModGateBosses.HOLLOW_KING.get().create(level);
        try {
            if (boss == null) {
                bad.add("hollow king didn't create");
                return "";
            }
            boss.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
            level.addFreshEntity(boss);
            float plain = hit(level, boss);
            if (plain <= 0 || plain > 10f * boss.hitShare() + 0.01f) bad.add("hollow king plain hit " + plain);
            boss.testRise();
            if (!boss.shardsAwake() || !boss.warded()) bad.add("shards didn't wake warded");
            int ran = boss.testEchoesUntilRest();
            if (ran != HollowKing.ECHOES_PER_REST || !boss.isStunned()) bad.add("not spent after " + ran + " echoes");
            float spent = hit(level, boss);
            if (spent < plain * 1.5f) bad.add("spent king hit " + spent + " vs plain " + plain);
            boss.testShatter();
            if (!boss.crownless()) bad.add("crown didn't shatter");
            return "hollow king 3 phases, ash step, " + HollowKing.ECHOES.size() + " echoes then spent, crown shatters";
        } finally {
            if (boss != null) boss.discard();
            for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) level.setBlock(at.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** One 10-damage hit with invulnerability frames cleared; returns the health it took off (healed back after). */
    private static float hit(ServerLevel level, GateBoss boss) {
        boss.invulnerableTime = 0;
        float before = boss.getHealth();
        boss.hurt(level.damageSources().generic(), 10f);
        float lost = before - boss.getHealth();
        boss.setHealth(boss.getMaxHealth());
        return lost;
    }
}
