"""Wild sites: small structures that generate in the world (ruins, camps, shrines) with a Wild Cache in each.

  python3 tools/wild/wild.py [PREVIEW_DIR]

Writes one structure template per site to src/main/resources/data/kingdom_core/structure/wild/<site>.nbt and the
worldgen JSON that makes them generate (worldgen/structure/wild_<site>.json, template_pool/wild/<site>.json,
structure_set/wild_sites.json and the biome tags tags/worldgen/biome/has_wild/<site>.json). With PREVIEW_DIR it also draws a preview picture of every site (no Minecraft needed).

Same seed, same sites. Blocks not set are left as they are in the world (structure void); interiors are set to air
on purpose so hills don't fill them. Every site has exactly one kingdom_core:wild_cache; its block entity names the
site, which picks the guards, loot and lore pages (data/kingdom_core/kingdom_settings/wild.json).
"""

import math
import os
import random
import sys

import nbtw

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(ROOT, "..", ".."))
OUT = os.path.join(REPO, "src/main/resources/data/kingdom_core/structure/wild")
SEED = 1217

AIR = "minecraft:air"


class Site:
    """A block grid for one site. y = ground is the layer that replaces the grass."""

    def __init__(self, name, w, d, ground=0, seed=0):
        self.name, self.w, self.d, self.ground = name, w, d, ground
        self.blocks = {}
        self.nbt = {}
        self.rng = random.Random(SEED * 31 + seed)

    # -- basic edits
    def put(self, x, y, z, state, nbt=None):
        if not (0 <= x < self.w and 0 <= z < self.d and y >= 0):
            return
        if state is None:
            self.blocks.pop((x, y, z), None)
            return
        if ":" not in state.split("[")[0]:
            state = "minecraft:" + state
        self.blocks[(x, y, z)] = state
        if nbt is not None:
            self.nbt[(x, y, z)] = nbt
        else:
            self.nbt.pop((x, y, z), None)

    def get(self, x, y, z):
        return self.blocks.get((x, y, z))

    def fill(self, x0, y0, z0, x1, y1, z1, state):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.put(x, y, z, state() if callable(state) else state)

    def air(self, x0, y0, z0, x1, y1, z1):
        self.fill(x0, y0, z0, x1, y1, z1, AIR)

    def chance(self, p):
        return self.rng.random() < p

    def pick(self, *pairs):
        """pick(("a", 3), ("b", 1)) -> a weighted choice."""
        total = sum(w for _, w in pairs)
        r = self.rng.random() * total
        for s, w in pairs:
            r -= w
            if r <= 0:
                return s
        return pairs[-1][0]

    # -- materials
    def bricks(self):
        return self.pick(("stone_bricks", 6), ("mossy_stone_bricks", 3), ("cracked_stone_bricks", 2))

    def cobble(self):
        return self.pick(("cobblestone", 5), ("mossy_cobblestone", 4), ("andesite", 1))

    def rubble(self, x, y, z, h=1):
        for i in range(h):
            self.put(x, y + i, z, self.pick(("cobblestone", 3), ("mossy_cobblestone", 3), ("gravel", 2), ("stone_bricks", 1)))
        if self.chance(0.5):
            self.put(x, y + h, z, self.pick(("cobblestone_slab", 2), ("mossy_cobblestone_slab", 2), ("stone_brick_slab", 1)))

    def cache(self, x, y, z, site, facing="south"):
        self.put(x, y, z, "kingdom_core:wild_cache[facing=%s]" % facing,
                 {"id": "kingdom_core:wild_cache", "site": self.name if site is None else site})

    def ground_patch(self, cx, cz, r, *pairs, p=1.0):
        for x in range(cx - r, cx + r + 1):
            for z in range(cz - r, cz + r + 1):
                if (x - cx) ** 2 + (z - cz) ** 2 <= r * r + r and self.chance(p):
                    self.put(x, self.ground, z, self.pick(*pairs))

    def plants(self, n, *pairs, area=None):
        """Scatters plants on the ground layer where nothing stands (they replace air above the grass)."""
        x0, z0, x1, z1 = area or (0, 0, self.w - 1, self.d - 1)
        for _ in range(n):
            x, z = self.rng.randint(x0, x1), self.rng.randint(z0, z1)
            if self.get(x, self.ground + 1, z) is None and self.get(x, self.ground, z) in (None, "minecraft:grass_block",
                                                                                          "minecraft:coarse_dirt", "minecraft:podzol"):
                if self.get(x, self.ground, z) is None:
                    self.put(x, self.ground, z, "grass_block")
                self.put(x, self.ground + 1, z, self.pick(*pairs))

    def vines(self, n):
        """Hangs vines on the outside of walls."""
        faces = {"north": (0, -1), "south": (0, 1), "west": (-1, 0), "east": (1, 0)}
        keys = [k for k, v in self.blocks.items() if "brick" in v or "cobble" in v or "log" in v]
        for _ in range(n):
            if not keys:
                return
            x, y, z = self.rng.choice(keys)
            if y <= self.ground + 1:
                continue
            face, (dx, dz) = self.rng.choice(list(faces.items()))
            # the vine hangs in the block next to the wall, attached on the side facing the wall
            vx, vz = x + dx, z + dz
            back = {"north": "south", "south": "north", "west": "east", "east": "west"}[face]
            for k in range(self.rng.randint(1, 4)):
                if self.get(vx, y - k, vz) not in (None, AIR) or y - k <= self.ground:
                    break
                self.put(vx, y - k, vz, "vine[%s=true]" % back)

    # -- output
    def write(self):
        if sum(1 for v in self.blocks.values() if v.startswith("kingdom_core:wild_cache")) != 1:
            raise SystemExit(self.name + ": needs exactly one wild cache")
        h = max(y for _, y, _ in self.blocks) + 1
        palette, index, blocks = [], {}, []
        for (x, y, z), state in sorted(self.blocks.items(), key=lambda kv: (kv[0][1], kv[0][2], kv[0][0])):
            if state not in index:
                index[state] = len(palette)
                name, _, props = state.partition("[")
                entry = {"Name": name}
                if props:
                    entry["Properties"] = dict(kv.split("=") for kv in props.rstrip("]").split(","))
                palette.append(entry)
            b = {"pos": [x, y, z], "state": index[state]}
            if (x, y, z) in self.nbt:
                b["nbt"] = self.nbt[(x, y, z)]
            blocks.append(b)
        root = {"DataVersion": 3955, "size": [self.w, h, self.d], "entities": [], "palette": palette, "blocks": blocks}
        os.makedirs(OUT, exist_ok=True)
        nbtw.write(os.path.join(OUT, self.name + ".nbt"), root)
        return h


# ---------------------------------------------------------------- shared pieces

def gable(s, x0, z0, x1, z1, y, mat, along="x", trim=None):
    """A gable roof of stairs over x0..x1, z0..z1 with the ridge along x (or z), one block of overhang."""
    if along == "x":
        lo, hi = z0 - 1, z1 + 1
        layers = (hi - lo + 1) // 2
        for i in range(layers):
            for x in range(x0 - 1, x1 + 2):
                s.put(x, y + i, lo + i, "%s_stairs[facing=south]" % mat)
                s.put(x, y + i, hi - i, "%s_stairs[facing=north]" % mat)
            # gable ends
            for z in range(lo + i + 1, hi - i):
                for x in (x0, x1):
                    if s.get(x, y + i, z) is None:
                        s.put(x, y + i, z, trim or "%s_planks" % mat)
        if (hi - lo + 1) % 2 == 1:
            for x in range(x0 - 1, x1 + 2):
                s.put(x, y + layers, lo + layers, "%s_slab[type=bottom]" % mat)
    else:
        lo, hi = x0 - 1, x1 + 1
        layers = (hi - lo + 1) // 2
        for i in range(layers):
            for z in range(z0 - 1, z1 + 2):
                s.put(lo + i, y + i, z, "%s_stairs[facing=east]" % mat)
                s.put(hi - i, y + i, z, "%s_stairs[facing=west]" % mat)
            for x in range(lo + i + 1, hi - i):
                for z in (z0, z1):
                    if s.get(x, y + i, z) is None:
                        s.put(x, y + i, z, trim or "%s_planks" % mat)
        if (hi - lo + 1) % 2 == 1:
            for z in range(z0 - 1, z1 + 2):
                s.put(lo + layers, y + layers, z, "%s_slab[type=bottom]" % mat)


def log_cabin(s, x0, z0, x1, z1, y, h, log="spruce_log", fill="spruce_planks", floor="spruce_planks",
              door=("south", None), windows=True):
    """A cabin with log corners, plank walls, a floor, air inside and a door gap."""
    s.fill(x0, y - 1, z0, x1, y - 1, z1, floor)
    for yy in range(y, y + h):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                edge_x, edge_z = x in (x0, x1), z in (z0, z1)
                if edge_x and edge_z:
                    s.put(x, yy, z, log + "[axis=y]")
                elif edge_x or edge_z:
                    s.put(x, yy, z, fill)
                else:
                    s.put(x, yy, z, AIR)
    # top beam
    for x in range(x0, x1 + 1):
        s.put(x, y + h, z0, log + "[axis=x]")
        s.put(x, y + h, z1, log + "[axis=x]")
    for z in range(z0 + 1, z1):
        s.put(x0, y + h, z, log + "[axis=z]")
        s.put(x1, y + h, z, log + "[axis=z]")
        for x in range(x0 + 1, x1):
            s.put(x, y + h, z, AIR)
    side, at = door
    mid_x, mid_z = (x0 + x1) // 2, (z0 + z1) // 2
    dx, dz = {"south": (at or mid_x, z1), "north": (at or mid_x, z0), "east": (x1, at or mid_z), "west": (x0, at or mid_z)}[side]
    s.put(dx, y, dz, AIR)
    s.put(dx, y + 1, dz, AIR)
    if windows:
        for x in range(x0 + 2, x1 - 1, 3):
            for z in (z0, z1):
                if (x, z) != (dx, dz):
                    s.put(x, y + 1, z, "glass_pane")
        for z in range(z0 + 2, z1 - 1, 3):
            for x in (x0, x1):
                if (x, z) != (dx, dz):
                    s.put(x, y + 1, z, "glass_pane")
    return dx, dz


def campfire(s, x, z, lit=True, seats=True):
    g = s.ground
    s.put(x, g, z, "coarse_dirt")
    s.put(x, g + 1, z, "campfire[lit=%s,facing=south]" % ("true" if lit else "false"))
    if seats:
        s.put(x - 2, g + 1, z, "spruce_log[axis=z]")
        s.put(x + 2, g + 1, z, "spruce_log[axis=z]")
        s.put(x, g + 1, z + 2, "spruce_log[axis=x]")


# ---------------------------------------------------------------- the sites

def ruined_watchtower():
    s = Site("ruined_watchtower", 15, 15, seed=1)
    g, cx, cz, r = 0, 7, 7, 4
    s.ground_patch(cx, cz, 6, ("coarse_dirt", 3), ("gravel", 1), ("grass_block", 4), ("podzol", 1))
    # the tower: a ring of stone that breaks off unevenly at the top
    for x in range(cx - r, cx + r + 1):
        for z in range(cz - r, cz + r + 1):
            d = math.hypot(x - cx, z - cz)
            if d > r + 0.5:
                continue
            ang = math.atan2(z - cz, x - cx)
            top = int(9 + 4 * math.sin(ang * 2 + 0.7) + 2 * math.sin(ang * 5))
            s.put(x, g, z, "stone_bricks" if d > r - 0.5 else s.pick(("spruce_planks", 4), ("coarse_dirt", 1)))
            if d > r - 0.5:
                for y in range(g + 1, g + top):
                    s.put(x, y, z, s.bricks())
                if s.chance(0.4):
                    s.put(x, g + top, z, s.pick(("stone_brick_slab", 1), ("mossy_stone_brick_slab", 1)))
            else:
                s.air(x, g + 1, z, x, g + 14, z)
    # door with an arch on the south, arrow slits
    s.air(cx, g + 1, cz + r, cx, g + 3, cz + r)
    s.put(cx - 1, g + 3, cz + r, "stone_brick_stairs[facing=east,half=top]")
    s.put(cx + 1, g + 3, cz + r, "stone_brick_stairs[facing=west,half=top]")
    for (x, z) in ((cx - r, cz), (cx + r, cz), (cx, cz - r)):
        s.put(x, g + 6, z, AIR)
        s.put(x, g + 7, z, AIR)
    # half of the upper floor has fallen in; a ladder still reaches it
    for x in range(cx - r + 1, cx + r):
        for z in range(cz - r + 1, cz):
            if math.hypot(x - cx, z - cz) < r - 0.5 and s.chance(0.85):
                s.put(x, g + 6, z, "spruce_slab[type=top]")
    for y in range(g + 1, g + 7):
        s.put(cx + 2, y, cz - r + 1, "ladder[facing=south]")
    s.air(cx + 2, g + 6, cz - r + 1, cx + 2, g + 6, cz - r + 1)
    s.put(cx + 2, g + 6, cz - r + 1, "ladder[facing=south]")
    # inside: a camp the goblins left, the cache by the back wall
    s.put(cx - 2, g + 1, cz - 2, "barrel[facing=up]")
    s.put(cx - 2, g + 2, cz - 2, "barrel[facing=up]")
    s.put(cx - 1, g + 1, cz - 3, "hay_block")
    s.put(cx + 2, g + 1, cz + 1, "lantern")
    s.put(cx, g + 1, cz + 1, "campfire[lit=false]")
    s.cache(cx, g + 1, cz - 3, None, "south")
    # fallen stones outside, from the broken east wall
    for i in range(7):
        x, z = cx + r + 1 + s.rng.randint(0, 2), cz - 3 + s.rng.randint(0, 6)
        s.rubble(x, g + 1, z, s.rng.randint(1, 2))
    for i in range(4):
        s.rubble(cx - r - 1 - s.rng.randint(0, 1), g + 1, cz + s.rng.randint(-3, 3), 1)
    # a lookout post the goblins put up: fence and torch
    s.put(cx - 5, g + 1, cz + 5, "spruce_fence")
    s.put(cx - 5, g + 2, cz + 5, "spruce_fence")
    s.put(cx - 5, g + 3, cz + 5, "lantern")
    s.vines(26)
    s.plants(14, ("short_grass", 6), ("fern", 2), ("poppy", 1), ("dandelion", 1))
    return s


def tent(s, x0, z0, length, color, facing_door="south"):
    """An A-frame tent 3 wide along z, open at the front (south end)."""
    g = s.ground
    for z in range(z0, z0 + length):
        s.put(x0, g + 1, z, "%s_wool" % color)
        s.put(x0 + 4, g + 1, z, "%s_wool" % color)
        s.put(x0 + 1, g + 2, z, "%s_wool" % color)
        s.put(x0 + 3, g + 2, z, "%s_wool" % color)
        s.put(x0 + 2, g + 3, z, "spruce_slab[type=bottom]")
        s.air(x0 + 1, g + 1, z, x0 + 3, g + 1, z)
        s.put(x0 + 2, g + 2, z, AIR)
        for x in range(x0 + 1, x0 + 4):
            s.put(x, g, z, "spruce_planks" if z > z0 else "coarse_dirt")
    # back wall
    for (x, y) in ((x0 + 1, 1), (x0 + 2, 1), (x0 + 3, 1), (x0 + 2, 2)):
        s.put(x, g + y, z0, "%s_wool" % color)
    s.put(x0 + 1, g + 1, z0 + length, "spruce_fence")
    s.put(x0 + 3, g + 1, z0 + length, "spruce_fence")


def bandit_camp():
    s = Site("bandit_camp", 21, 21, seed=2)
    g, c = 0, 10
    s.ground_patch(c, c, 9, ("coarse_dirt", 4), ("grass_block", 3), ("dirt_path", 2), ("podzol", 1), p=0.9)
    # sharpened palisade with a gap at the front and a couple of broken stretches
    for a in range(0, 360, 6):
        ang = math.radians(a)
        x, z = int(round(c + 9 * math.cos(ang))), int(round(c + 9 * math.sin(ang)))
        if 75 <= a <= 105:   # the way in (south)
            continue
        if 200 <= a <= 215:  # broken
            s.put(x, g + 1, z, "spruce_log[axis=y]")
            continue
        h = 2 + (1 if s.chance(0.4) else 0)
        for y in range(g + 1, g + 1 + h):
            s.put(x, y, z, "spruce_log[axis=y]")
        s.put(x, g + 1 + h, z, "spruce_fence")
    # gate posts with lanterns and a skull warning
    for x in (c - 3, c + 3):
        for y in range(g + 1, g + 4):
            s.put(x, y, c + 9, "stripped_spruce_log[axis=y]")
        s.put(x, g + 4, c + 9, "lantern")
    s.put(c, g, c + 9, "dirt_path")
    s.put(c, g, c + 8, "dirt_path")
    # tents
    tent(s, 3, 3, 5, "brown")
    tent(s, 13, 3, 5, "green")
    tent(s, 2, 11, 4, "brown")
    # the chief's tent is red and holds the cache
    tent(s, 13, 11, 5, "red")
    s.cache(15, g + 1, 12, None, "south")
    s.put(14, g + 1, 13, "red_carpet")
    s.put(16, g + 1, 13, "white_carpet")
    # fire, benches, cooking
    campfire(s, c, c + 1)
    s.put(c + 1, g + 1, c - 1, "smoker[facing=south]")
    # supplies
    for (x, z) in ((8, 3), (9, 3), (8, 4)):
        s.put(x, g + 1, z, "barrel[facing=up]")
    s.put(9, g + 2, 3, "barrel[facing=up]")
    s.put(12, g + 1, 9, "hay_block")
    s.put(7, g + 1, 9, "crafting_table")
    # a training dummy
    s.put(5, g + 1, 16, "spruce_fence")
    s.put(5, g + 2, 16, "hay_block")
    s.put(5, g + 3, 16, "carved_pumpkin[facing=east]")
    # a weapon rack
    for x in (9, 10, 11):
        s.put(x, g + 1, 4, "spruce_fence")
    s.put(10, g + 2, 4, "spruce_trapdoor[facing=south,half=bottom,open=false]")
    # lantern posts
    for (x, z) in ((7, 12), (13, 8)):
        s.put(x, g + 1, z, "spruce_fence")
        s.put(x, g + 2, z, "spruce_fence")
        s.put(x, g + 3, z, "lantern")
    s.plants(12, ("short_grass", 5), ("fern", 2), ("dead_bush", 1), area=(1, 1, 19, 19))
    return s


def wayside_shrine():
    s = Site("wayside_shrine", 11, 11, seed=3)
    g, c = 0, 5
    s.ground_patch(c, c, 5, ("grass_block", 3), ("moss_block", 1), ("podzol", 1))
    # stepped stone base
    s.fill(c - 3, g, c - 3, c + 3, g, c + 3, "stone_bricks")
    s.fill(c - 2, g + 1, c - 2, c + 2, g + 1, c + 2, "polished_andesite")
    for x in range(c - 3, c + 4):
        for z in range(c - 3, c + 4):
            if max(abs(x - c), abs(z - c)) == 3 and s.chance(0.6):
                s.put(x, g, z, s.bricks())
    s.put(c, g + 1, c, "chiseled_stone_bricks")
    # four pillars and a little pyramid roof
    for (x, z) in ((c - 2, c - 2), (c + 2, c - 2), (c - 2, c + 2), (c + 2, c + 2)):
        for y in range(g + 2, g + 5):
            s.put(x, y, z, "stone_brick_wall" if y < g + 4 else s.bricks())
    for x in range(c - 3, c + 4):
        for z in range(c - 3, c + 4):
            m = max(abs(x - c), abs(z - c))
            if m == 3:
                f = "south" if z == c + 3 else "north" if z == c - 3 else "east" if x == c + 3 else "west"
                s.put(x, g + 5, z, "deepslate_tile_stairs[facing=%s]" % {"south": "north", "north": "south", "east": "west", "west": "east"}[f])
            elif m <= 2:
                s.put(x, g + 5, z, "deepslate_tiles" if m == 2 else "deepslate_tile_slab[type=bottom]" if m == 1 else "deepslate_tiles")
    s.put(c, g + 6, c, "deepslate_tile_wall")
    s.put(c, g + 7, c, "lightning_rod")
    s.air(c - 1, g + 2, c - 1, c + 1, g + 4, c + 1)
    s.put(c, g + 4, c, "lantern[hanging=true]")
    # the altar: a statue base with candles, the cache in front of it
    s.put(c, g + 2, c - 1, "chiseled_stone_bricks")
    s.put(c, g + 3, c - 1, "candle[candles=3,lit=true]")
    s.put(c - 1, g + 2, c - 1, "candle[candles=2,lit=true]")
    s.put(c + 1, g + 2, c - 1, "lectern[facing=south]")
    s.cache(c, g + 2, c, None, "south")
    # flowers left by travellers
    for (x, z) in ((c - 2, c + 3), (c + 2, c + 3), (c - 3, c), (c + 3, c)):
        s.put(x, g + 1, z, s.pick(("flower_pot", 1), ("potted_cornflower", 2), ("potted_poppy", 2)))
    s.plants(16, ("short_grass", 4), ("cornflower", 2), ("oxeye_daisy", 2), ("allium", 1), ("lily_of_the_valley", 1))
    s.vines(6)
    return s


def travelers_camp():
    s = Site("travelers_camp", 11, 11, seed=4)
    g, c = 0, 5
    s.ground_patch(c, c, 4, ("coarse_dirt", 3), ("grass_block", 2), ("dirt_path", 1))
    campfire(s, c, c + 1, lit=False, seats=False)
    s.put(c + 2, g + 1, c + 1, "spruce_log[axis=z]")
    # a lean-to of spruce: poles and a sloped roof of trapdoors over a bedroll
    for z in range(c - 3, c):
        s.put(c - 3, g + 1, z, "spruce_fence")
        s.put(c - 3, g + 2, z, "spruce_fence")
        s.put(c - 3, g + 3, z, "spruce_slab[type=bottom]")
        s.put(c - 2, g + 3, z, "spruce_stairs[facing=west,half=bottom]")
        s.put(c - 1, g + 2, z, "spruce_stairs[facing=west,half=bottom]")
        s.put(c, g + 1, z, "spruce_trapdoor[facing=west,half=bottom,open=false]")
    s.put(c - 2, g + 1, c - 3, "red_carpet")
    s.put(c - 2, g + 1, c - 2, "red_carpet")
    s.put(c - 2, g + 1, c - 1, "white_carpet")
    s.air(c - 2, g + 2, c - 3, c - 2, g + 2, c - 1)
    s.air(c - 1, g + 1, c - 3, c - 1, g + 1, c - 1)
    # their pack and the cache
    s.put(c + 2, g + 1, c - 2, "barrel[facing=east]")
    s.put(c + 3, g + 1, c - 2, "barrel[facing=up]")
    s.cache(c + 1, g + 1, c - 3, None, "south")
    s.put(c + 3, g + 1, c + 2, "lantern")
    s.put(c - 1, g + 1, c + 3, "cauldron")
    s.plants(10, ("short_grass", 5), ("fern", 2), ("sweet_berry_bush[age=2]", 1))
    return s


def fallen_keep():
    s = Site("fallen_keep", 23, 23, seed=5)
    g = 0
    x0, z0, x1, z1 = 3, 3, 19, 19
    s.ground_patch(11, 11, 11, ("grass_block", 4), ("coarse_dirt", 2), ("gravel", 1), ("podzol", 1))
    # curtain wall with a broken gatehouse on the south side
    for x in range(x0, x1 + 1):
        for z in range(z0, z1 + 1):
            on_wall = x in (x0, x1) or z in (z0, z1)
            if not on_wall:
                continue
            n = math.sin(x * 0.9) + math.sin(z * 0.7)
            h = 4 + int(2 * n) + (2 if s.chance(0.15) else 0)
            if (x - 15) ** 2 + (z - 3) ** 2 < 9:   # a collapsed stretch at the north east
                h = s.rng.randint(0, 1)
            s.put(x, g, z, "stone_bricks")
            for y in range(g + 1, g + 1 + max(0, h)):
                s.put(x, y, z, s.bricks())
            if h >= 4 and s.chance(0.5):
                s.put(x, g + 1 + h, z, s.bricks())
    # corner towers, one standing tall, the others broken
    for i, (cx, cz) in enumerate(((x0, z0), (x1, z0), (x0, z1), (x1, z1))):
        top = (12, 6, 8, 5)[i]
        for x in range(cx - 2, cx + 3):
            for z in range(cz - 2, cz + 3):
                if abs(x - cx) == 2 or abs(z - cz) == 2:
                    if abs(x - cx) == 2 and abs(z - cz) == 2:
                        continue
                    t = top - (s.rng.randint(0, 3) if top < 10 else 0)
                    for y in range(g, g + t):
                        s.put(x, y, z, s.bricks())
                    if top >= 10 and (x + z) % 2 == 0:
                        s.put(x, g + t, z, s.bricks())
                else:
                    s.put(x, g, z, "cobblestone")
                    s.air(x, g + 1, z, x, g + top, z)
    # gatehouse arch
    gx = 11
    s.air(gx - 1, g + 1, z1, gx + 1, g + 3, z1)
    for x in (gx - 2, gx + 2):
        for y in range(g + 1, g + 7):
            s.put(x, y, z1, "stone_bricks")
            s.put(x, y, z1 + 1, s.bricks())
    s.put(gx - 1, g + 4, z1, "stone_brick_stairs[facing=east,half=top]")
    s.put(gx + 1, g + 4, z1, "stone_brick_stairs[facing=west,half=top]")
    s.put(gx, g + 4, z1, "chiseled_stone_bricks")
    s.fill(gx - 1, g + 5, z1, gx + 1, g + 6, z1, "stone_bricks")
    s.put(gx - 1, g + 3, z1 + 1, "iron_bars")
    s.put(gx + 1, g + 3, z1 + 1, "iron_bars")
    for z in range(z1 - 1, z1 + 4):
        s.put(gx, g, z, "dirt_path")
    # inner courtyard: air above, overgrown
    s.air(x0 + 1, g + 1, z0 + 1, x1 - 1, g + 10, z1 - 1)
    # the old hall at the back: three walls, a broken roof, the cache inside
    hx0, hz0, hx1, hz1 = 6, 4, 16, 9
    for x in range(hx0, hx1 + 1):
        for z in range(hz0, hz1 + 1):
            s.put(x, g, z, s.pick(("polished_andesite", 3), ("stone_bricks", 2), ("cobblestone", 1)))
            if x in (hx0, hx1) or z == hz1:
                hh = 6 if z != hz1 else 5 - (1 if s.chance(0.3) else 0)
                for y in range(g + 1, g + hh):
                    s.put(x, y, z, s.bricks())
    s.air(10, g + 1, hz1, 12, g + 3, hz1)        # wide doorway
    s.put(10, g + 3, hz1, "stone_brick_stairs[facing=east,half=top]")
    s.put(12, g + 3, hz1, "stone_brick_stairs[facing=west,half=top]")
    for x in (hx0, hx1):
        for z in (hz0 + 2, hz0 + 4):
            s.put(x, g + 3, z, "iron_bars")
    # what's left of the roof beams
    for x in range(hx0, hx1 + 1, 2):
        if s.chance(0.7):
            for z in range(hz0, hz1 + 1):
                if s.chance(0.85):
                    s.put(x, g + 6, z, "dark_oak_log[axis=z]")
    for x in range(hx0 + 1, hx0 + 5):
        for z in range(hz0, hz1 + 1):
            s.put(x, g + 6, z, "deepslate_tile_slab[type=bottom]")
    # throne and banners on the back wall, cache before the throne
    s.put(11, g + 1, hz0 + 1, "stone_brick_stairs[facing=south]")
    s.put(10, g + 1, hz0 + 1, "stone_brick_wall")
    s.put(12, g + 1, hz0 + 1, "stone_brick_wall")
    s.put(10, g + 2, hz0 + 1, "soul_lantern")
    s.put(12, g + 2, hz0 + 1, "soul_lantern")
    s.put(9, g + 2, hz0 + 1, "cobweb")
    s.cache(11, g + 1, hz0 + 3, None, "south")
    s.put(11, g + 1, hz0 + 4, "red_carpet")
    s.put(11, g + 1, hz0 + 5, "red_carpet")
    # a well and fallen columns in the yard
    s.put(6, g, 15, "water")
    for (x, z) in ((5, 14), (6, 14), (7, 14), (5, 15), (7, 15), (5, 16), (6, 16), (7, 16)):
        s.put(x, g + 1, z, s.pick(("cobblestone_wall", 2), ("mossy_cobblestone_wall", 2)))
    for x in range(13, 18):
        s.put(x, g + 1, 14, "stone_brick_slab[type=bottom]" if x % 2 else "stone_bricks")
    for i in range(10):
        s.rubble(s.rng.randint(x0 + 1, x1 - 1), g + 1, s.rng.randint(10, z1 - 1), 1)
    for i in range(10):
        x, z = s.rng.choice(((s.rng.randint(0, 22), s.rng.choice((0, 1, 21, 22))), (s.rng.choice((0, 1, 21, 22)), s.rng.randint(0, 22))))
        s.rubble(x, g + 1, z, s.rng.randint(1, 2))
    s.vines(60)
    s.plants(40, ("short_grass", 6), ("fern", 3), ("poppy", 1), ("azure_bluet", 1),
             area=(x0 + 1, 10, x1 - 1, z1 - 1))
    return s


def barrow():
    G = 5
    s = Site("barrow", 17, 17, ground=G, seed=6)
    c = 8
    # the mound: a grassy dome over a stone crypt
    for x in range(17):
        for z in range(17):
            d = math.hypot(x - c, z - c)
            if d > 7.5:
                continue
            top = int(round(4.2 * math.cos(min(1, d / 7.5) * math.pi / 2)))
            for y in range(0, G + top):
                s.put(x, y, z, "dirt")
            s.put(x, G + top, z, "grass_block")
    # crypt chamber (y 1..3) and a passage south to the entrance
    s.fill(c - 3, 0, c - 3, c + 3, 4, c + 3, lambda: s.bricks())
    s.air(c - 2, 1, c - 2, c + 2, 3, c + 2)
    s.fill(c - 2, 0, c - 2, c + 2, 0, c + 2, lambda: s.pick(("stone_bricks", 2), ("mossy_stone_bricks", 1), ("cracked_stone_bricks", 1)))
    for z in range(c + 3, 16):
        y = 1 + max(0, (z - (c + 4)))     # the passage climbs to the ground
        y = min(y, G + 1)
        for x in (c - 2, c + 2):
            for yy in range(y - 1, y + 4):
                s.put(x, yy, z, s.bricks())
        s.put(c - 1, y - 1, z, "stone_bricks")
        s.put(c, y - 1, z, "stone_bricks")
        s.put(c + 1, y - 1, z, "stone_bricks")
        s.air(c - 1, y, z, c + 1, y + 2, z)
        s.fill(c - 1, y + 3, z, c + 1, y + 3, z, lambda: s.bricks())
        if z > c + 3 and y > 1:
            s.put(c - 1, y - 1, z, "stone_brick_stairs[facing=north]")
            s.put(c, y - 1, z, "stone_brick_stairs[facing=north]")
            s.put(c + 1, y - 1, z, "stone_brick_stairs[facing=north]")
    # the entrance: a stone frame with a lintel, and standing stones around the mound
    for y in range(G + 1, G + 5):
        s.put(c - 2, y, 16, "stone_bricks")
        s.put(c + 2, y, 16, "stone_bricks")
    s.fill(c - 2, G + 4, 16, c + 2, G + 4, 16, "chiseled_stone_bricks")
    s.air(c - 1, G + 1, 16, c + 1, G + 3, 16)
    for a in range(0, 360, 45):
        if a == 90:
            continue
        ang = math.radians(a)
        x, z = int(round(c + 8 * math.cos(ang))), int(round(c + 8 * math.sin(ang)))
        for y in range(G + 1, G + 1 + s.rng.randint(2, 3)):
            s.put(x, y, z, s.pick(("cobblestone", 2), ("mossy_cobblestone", 2), ("andesite", 1)))
    # inside: stone coffins, candles, bones, the cache at the far end
    for x in (c - 2, c + 2):
        for z in (c - 1, c + 1):
            s.put(x, 1, z, "stone_brick_slab[type=bottom]")
    s.put(c - 2, 2, c, "candle[candles=3,lit=true]")
    s.put(c + 2, 2, c, "candle[candles=2,lit=true]")
    s.put(c, 1, c - 2 + 1, "chiseled_stone_bricks")
    s.cache(c, 2, c - 1, None, "south")
    s.put(c - 1, 1, c - 2, "skeleton_skull[rotation=8]")
    s.put(c + 1, 1, c - 2, "bone_block[axis=y]")
    s.put(c + 1, 1, c + 2, "cobweb")
    s.put(c - 2, 3, c - 2, "cobweb")
    s.put(c, 3, c, "soul_lantern[hanging=true]")
    s.plants(14, ("short_grass", 5), ("fern", 2), ("lily_of_the_valley", 1))
    return s


def desert_ruin():
    G = 3
    s = Site("desert_ruin", 17, 17, ground=G, seed=7)
    c = 8
    s.ground_patch(c, c, 8, ("sand", 6), ("smooth_sandstone", 1), ("cut_sandstone", 1))
    # half-buried walls of an old temple
    def sand_stone():
        return s.pick(("sandstone", 4), ("cut_sandstone", 3), ("smooth_sandstone", 1), ("chiseled_sandstone", 1))
    for x in range(2, 15):
        for z in (2, 14):
            h = max(0, int(3 + 2 * math.sin(x * 0.8 + z)) - (2 if s.chance(0.25) else 0))
            for y in range(G, G + h):
                s.put(x, y, z, sand_stone())
    for z in range(3, 14):
        for x in (2, 14):
            h = max(0, int(2 + 2 * math.sin(z * 0.9 + x)) - (2 if s.chance(0.3) else 0))
            for y in range(G, G + h):
                s.put(x, y, z, sand_stone())
    s.air(7, G, 14, 9, G + 4, 14)
    # columns, some toppled
    for (x, z, h) in ((5, 5, 7), (11, 5, 4), (5, 11, 3), (11, 11, 6)):
        for y in range(G, G + h):
            s.put(x, y, z, "cut_sandstone" if y < G + h - 1 else "chiseled_sandstone")
    for x in range(7, 12):
        s.put(x, G + 1, 12, "cut_sandstone_slab[type=bottom]")
    # a lintel over the old door
    s.fill(6, G + 5, 14, 10, G + 5, 14, "smooth_sandstone")
    for x in (6, 10):
        for y in range(G, G + 5):
            s.put(x, y, 14, "cut_sandstone")
    s.put(8, G + 5, 14, "chiseled_red_sandstone")
    # stairs down into a small sunken room with the cache
    s.fill(5, 0, 5, 11, G - 1, 9, "cut_sandstone")
    s.air(6, 1, 6, 10, G, 8)
    s.fill(6, 0, 6, 10, 0, 8, "smooth_sandstone")
    for i, z in enumerate((9, 10, 11)):
        s.air(8, G - i, z, 8, G + 1, z)
        s.put(8, G - 1 - i, z, "sandstone_stairs[facing=north]")
        s.put(7, G - 1 - i, z, "cut_sandstone")
        s.put(9, G - 1 - i, z, "cut_sandstone")
    s.air(8, 1, 9, 8, G, 9)
    s.put(8, 0, 9, "smooth_sandstone")
    s.put(6, 1, 6, "decorated_pot")
    s.put(10, 1, 6, "decorated_pot")
    s.put(7, 2, 6, "orange_glazed_terracotta")
    s.put(9, 2, 6, "orange_glazed_terracotta")
    s.put(6, 2, 8, "torch")
    s.put(10, 2, 8, "torch")
    s.cache(8, 1, 6, None, "south")
    # a hole in the floor above lets light in
    for (x, z) in ((7, 7), (9, 7)):
        s.put(x, G, z, "air")
    for i in range(10):
        x, z = s.rng.randint(0, 16), s.rng.randint(0, 16)
        if s.get(x, G, z) is None:
            s.put(x, G, z, "sand")
            if s.chance(0.5):
                s.put(x, G + 1, z, "dead_bush")
    s.plants(8, ("dead_bush", 1))
    return s


def frozen_outpost():
    s = Site("frozen_outpost", 15, 15, seed=8)
    g = 0
    s.ground_patch(7, 7, 7, ("snow_block", 3), ("packed_ice", 1), ("gravel", 1), ("coarse_dirt", 1))
    dx, dz = log_cabin(s, 3, 3, 10, 9, g + 1, 4, log="spruce_log", fill="stripped_spruce_log[axis=y]", floor="spruce_planks",
                       door=("south", 6))
    gable(s, 3, 3, 10, 9, g + 5, "spruce", along="x", trim="spruce_planks")
    # snow lies on the roof
    for (x, y, z), st in list(s.blocks.items()):
        if "spruce_stairs" in st or "spruce_slab" in st:
            if s.get(x, y + 1, z) is None and s.chance(0.7):
                s.put(x, y + 1, z, "snow[layers=1]")
    # inside: a cold stove, bunks, the cache
    s.put(4, g + 1, 4, "furnace[facing=south]")
    s.put(5, g + 1, 4, "barrel[facing=up]")
    s.put(9, g + 1, 4, "white_carpet")
    s.put(9, g + 1, 5, "white_carpet")
    s.put(4, g + 1, 8, "spruce_trapdoor[facing=north,half=bottom,open=false]")
    s.cache(8, g + 1, 4, None, "south")
    s.put(6, g + 4, 6, "lantern[hanging=true]")
    s.put(7, g + 1, 8, "snow[layers=2]")
    # a lookout post and a broken fence around a yard
    for y in range(g + 1, g + 6):
        s.put(12, y, 12, "spruce_log[axis=y]")
    s.fill(11, g + 6, 11, 13, g + 6, 13, "spruce_slab[type=bottom]")
    for (x, z) in ((11, 11), (13, 11), (11, 13), (13, 13)):
        s.put(x, g + 7, z, "spruce_fence")
    s.put(12, g + 7, 12, "lantern")
    for y in range(g + 1, g + 6):
        s.put(12, y, 11, "ladder[facing=north]")
    for x in range(1, 14):
        if s.chance(0.6):
            s.put(x, g + 1, 13 if x < 10 else 14, "spruce_fence")
    campfire(s, 7, 12, lit=False, seats=False)
    for i in range(10):
        x, z = s.rng.randint(0, 14), s.rng.randint(0, 14)
        if s.get(x, g + 1, z) is None and s.get(x, g, z) not in (None, "minecraft:packed_ice"):
            s.put(x, g + 1, z, "snow[layers=%d]" % s.rng.randint(1, 3))
    return s


def bog_hovel():
    s = Site("bog_hovel", 13, 13, seed=9)
    g = 0
    s.ground_patch(6, 6, 6, ("mud", 3), ("grass_block", 2), ("moss_block", 1), ("coarse_dirt", 1), p=0.8)
    # stilts and a platform
    plat = g + 3
    for (x, z) in ((3, 3), (9, 3), (3, 9), (9, 9), (6, 3), (6, 9)):
        for y in range(g, plat):
            s.put(x, y, z, "mangrove_log[axis=y]")
    s.fill(2, plat, 2, 10, plat, 10, "dark_oak_planks")
    for x in range(2, 11):
        for z in range(2, 11):
            if (x in (2, 10) or z in (2, 10)) and s.chance(0.25):
                s.put(x, plat, z, None)
    # walls of mud brick and dark wood, a crooked roof of moss
    for y in range(plat + 1, plat + 4):
        for x in range(3, 10):
            for z in range(3, 9):
                if x in (3, 9) or z in (3, 8):
                    corner = x in (3, 9) and z in (3, 8)
                    s.put(x, y, z, "dark_oak_log[axis=y]" if corner else s.pick(("mud_bricks", 3), ("packed_mud", 1)))
                else:
                    s.put(x, y, z, AIR)
    s.air(6, plat + 1, 8, 6, plat + 2, 8)
    s.put(4, plat + 2, 8, "glass_pane")
    s.put(9, plat + 2, 5, "glass_pane")
    for x in range(2, 11):
        for z in range(2, 10):
            d = abs(x - 6)
            y = plat + 4 + (2 - min(2, d // 2))
            if 3 <= x <= 9 and 3 <= z <= 8:
                s.air(x, plat + 4, z, x, y - 1, z)
            s.put(x, y, z, s.pick(("moss_block", 3), ("dark_oak_planks", 1)))
            if s.chance(0.3):
                s.put(x, y + 1, z, s.pick(("moss_carpet", 3), ("azalea", 1)))
    # ladder up from the mud
    for y in range(g + 1, plat + 1):
        s.put(6, y, 11, "ladder[facing=south]")
    s.put(6, plat, 10, "dark_oak_planks")
    s.put(6, plat, 11, None)
    # inside: cauldron, brewing stand, hanging herbs, the cache
    s.put(4, plat + 1, 4, "water_cauldron[level=2]")
    s.put(5, plat + 1, 4, "brewing_stand")
    s.put(8, plat + 1, 7, "barrel[facing=up]")
    s.put(4, plat + 1, 7, "bone_block[axis=y]")
    s.put(4, plat + 2, 7, "candle[candles=2,lit=true]")
    s.put(6, plat + 4, 5, "soul_lantern[hanging=true]")
    s.cache(8, plat + 1, 4, None, "west")
    # outside lanterns on poles in the mud
    for (x, z) in ((1, 11), (11, 1)):
        s.put(x, g + 1, z, "mangrove_fence")
        s.put(x, g + 2, z, "mangrove_fence")
        s.put(x, g + 3, z, "soul_lantern")
    s.plants(8, ("brown_mushroom", 1), ("red_mushroom", 1), ("fern", 2), ("short_grass", 2))
    s.vines(20)
    return s


def hunters_lodge():
    s = Site("hunters_lodge", 15, 15, seed=10)
    g = 0
    s.ground_patch(7, 7, 7, ("podzol", 3), ("coarse_dirt", 2), ("grass_block", 2))
    log_cabin(s, 3, 3, 11, 9, g + 1, 4, log="spruce_log", fill="spruce_log[axis=y]", floor="spruce_planks", door=("south", 7))
    gable(s, 3, 3, 11, 9, g + 5, "dark_oak", along="x", trim="stripped_spruce_log[axis=y]")
    # a stone chimney
    for y in range(g + 1, g + 10):
        s.put(3, y, 6, "cobblestone" if y < g + 9 else "cobblestone_wall")
    s.put(4, g + 1, 6, "campfire[lit=true,facing=east]")
    s.put(4, g + 2, 6, "cobblestone")
    # inside: pelts, a table, the cache
    s.put(6, g + 1, 5, "brown_carpet")
    s.put(7, g + 1, 5, "brown_carpet")
    s.put(6, g + 1, 6, "brown_carpet")
    s.put(10, g + 1, 4, "barrel[facing=up]")
    s.put(10, g + 1, 5, "smoker[facing=west]")
    s.put(8, g + 1, 8, "spruce_fence")
    s.put(8, g + 2, 8, "spruce_pressure_plate")
    s.put(9, g + 1, 8, "spruce_stairs[facing=west]")
    s.put(7, g + 4, 6, "lantern[hanging=true]")
    s.cache(5, g + 1, 4, None, "south")
    # a drying rack and woodpile outside
    for z in range(4, 9):
        s.put(13, g + 1, z, "spruce_log[axis=z]" if z % 2 else "oak_log[axis=z]")
        if s.chance(0.6):
            s.put(13, g + 2, z, "spruce_log[axis=z]")
    s.put(5, g + 1, 12, "spruce_fence")
    s.put(9, g + 1, 12, "spruce_fence")
    for x in range(5, 10):
        s.put(x, g + 2, 12, "spruce_fence")
    s.put(6, g + 1, 12, "hay_block")
    s.put(8, g + 1, 12, "barrel[facing=up]")
    s.put(7, g + 3, 12, "lantern")
    s.put(7, g, 10, "dirt_path")
    s.put(7, g, 11, "dirt_path")
    s.plants(14, ("fern", 4), ("short_grass", 3), ("sweet_berry_bush[age=3]", 1))
    return s


SITES = [ruined_watchtower, bandit_camp, wayside_shrine, travelers_camp, fallen_keep, barrow, desert_ruin,
         frozen_outpost, bog_hovel, hunters_lodge]


def preview(sites, out):
    sys.path.insert(0, os.path.join(REPO, "tools", "town"))
    import numpy as np
    import render
    from PIL import Image, ImageDraw

    os.makedirs(out, exist_ok=True)
    tiles = []
    for s in sites:
        h = max(y for _, y, _ in s.blocks) + 1
        pal = ["minecraft:air"]
        W = np.zeros((s.w, h, s.d), dtype=np.uint16)
        for (x, y, z), st in s.blocks.items():
            if st == AIR:
                continue
            if st not in pal:
                pal.append(st)
            W[x, y, z] = pal.index(st)
        # grass under everything so the site sits in a field
        for x in range(s.w):
            for z in range(s.d):
                if W[x, s.ground, z] == 0:
                    if "minecraft:grass_block" not in pal:
                        pal.append("minecraft:grass_block")
                    W[x, s.ground, z] = pal.index("minecraft:grass_block")
        cols = np.zeros((len(pal), 3), dtype=np.float32)
        for i, st in enumerate(pal):
            name = st.split("[")[0].split(":")[1]
            if name == "wild_cache":
                cols[i] = (235, 170, 40)
                continue
            for sub, c in render.COLORS:
                if sub in name:
                    cols[i] = c
                    break
            else:
                cols[i] = (150, 150, 150)
        img = render.front_view(W, cols, t=10, bg=(170, 196, 220))
        img.save(os.path.join(out, s.name + ".png"))
        tiles.append((s.name, img))
    # one contact sheet
    cw = max(i.width for _, i in tiles)
    ch = max(i.height for _, i in tiles) + 24
    cols_n = 4
    rows = (len(tiles) + cols_n - 1) // cols_n
    sheet = Image.new("RGB", (cw * cols_n, ch * rows), (40, 44, 52))
    d = ImageDraw.Draw(sheet)
    for i, (n, img) in enumerate(tiles):
        x, y = (i % cols_n) * cw, (i // cols_n) * ch
        sheet.paste(img, (x + (cw - img.width) // 2, y + 22))
        d.text((x + 8, y + 4), n.replace("_", " "), fill=(240, 220, 160), font=render.font(16))
    sheet.save(os.path.join(out, "all-sites.png"))


# Biomes each site can generate in (tags first). Never oceans, rivers or beaches: the site would float on water.
BIOMES = {
    "ruined_watchtower": ["#c:is_plains", "#minecraft:is_forest", "#c:is_forest", "#c:is_taiga", "#minecraft:is_hill",
                          "#c:is_mountain/slope", "minecraft:meadow", "#c:is_savanna"],
    "bandit_camp": ["#c:is_plains", "#c:is_savanna", "#minecraft:is_forest", "#c:is_forest", "minecraft:meadow"],
    "wayside_shrine": ["#c:is_plains", "#minecraft:is_forest", "#c:is_forest", "#c:is_taiga", "minecraft:meadow",
                       "#c:is_flower_forest"],
    "travelers_camp": ["#c:is_plains", "#minecraft:is_forest", "#c:is_forest", "#c:is_taiga", "#c:is_savanna"],
    "fallen_keep": ["#minecraft:is_forest", "#c:is_forest", "#c:is_taiga", "#c:is_plains", "#minecraft:is_hill"],
    "barrow": ["#c:is_plains", "#minecraft:is_hill", "#c:is_taiga", "minecraft:meadow", "#c:is_mountain/slope"],
    "desert_ruin": ["#c:is_desert", "#c:is_badlands"],
    "frozen_outpost": ["#c:is_snowy_plains", "minecraft:snowy_taiga", "minecraft:grove", "minecraft:snowy_slopes"],
    "bog_hovel": ["#c:is_swamp"],
    "hunters_lodge": ["#c:is_taiga", "#c:is_snowy_plains", "minecraft:grove", "#c:is_forest"],
}
# Draft: one site per 11x11 chunk cell (about 176 blocks), at least 4 chunks apart, kept away from villages.
# Was 16/5 until 2026-12-18 ("the world feels empty": ~1 thing to find per 300 blocks). Old land gets sites from
# wild/OldLandSites as it loads.
SPACING, SEPARATION, SALT = 11, 4, 1217121


def write_worldgen(built):
    import json
    data = os.path.join(REPO, "src/main/resources/data/kingdom_core")

    def dump(rel, obj):
        path = os.path.join(data, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            json.dump(obj, f, indent=2)
            f.write("\n")

    for s in built:
        dump("tags/worldgen/biome/has_wild/%s.json" % s.name, {"replace": False, "values": [
            {"id": b, "required": False} for b in BIOMES[s.name]]})
        dump("worldgen/template_pool/wild/%s.json" % s.name, {
            "fallback": "minecraft:empty",
            "elements": [{"weight": 1, "element": {
                "element_type": "minecraft:single_pool_element", "location": "kingdom_core:wild/" + s.name,
                "projection": "rigid", "processors": "minecraft:empty"}}]})
        dump("worldgen/structure/wild_%s.json" % s.name, {
            "type": "kingdom_core:level_jigsaw",   # jigsaw that only starts on level ground (LevelJigsaw.java)
            "biomes": "#kingdom_core:has_wild/" + s.name,
            "step": "surface_structures",
            "spawn_overrides": {},
            "terrain_adaptation": "beard_thin",
            "start_pool": "kingdom_core:wild/" + s.name,
            "size": 1,
            # single pool elements sit one block down from the first free block (ground level delta 1), so y = 0
            # replaces the top block of the terrain; sink deeper sites by their ground level
            "start_height": {"absolute": -s.ground},
            "project_start_to_heightmap": "WORLD_SURFACE_WG",
            "max_distance_from_center": 32,
            "use_expansion_hack": False})
    # /locate structure #kingdom_core:wild_sites finds the nearest of any kind
    dump("tags/worldgen/structure/wild_sites.json", {"replace": False, "values": ["kingdom_core:wild_" + s.name for s in built]})
    dump("worldgen/structure_set/wild_sites.json", {
        "structures": [{"structure": "kingdom_core:wild_" + s.name, "weight": w} for s, w in
                       zip(built, [WEIGHTS[s.name] for s in built])],
        "placement": {"type": "minecraft:random_spread", "spacing": SPACING, "separation": SEPARATION, "salt": SALT,
                      "exclusion_zone": {"other_set": "minecraft:villages", "chunk_count": 5}}})


# How often each site comes up where several fit (Draft).
WEIGHTS = {"ruined_watchtower": 3, "bandit_camp": 3, "wayside_shrine": 2, "travelers_camp": 2, "fallen_keep": 2,
           "barrow": 2, "desert_ruin": 3, "frozen_outpost": 3, "bog_hovel": 3, "hunters_lodge": 2}


def main():
    built = []
    for f in SITES:
        s = f()
        h = s.write()
        built.append(s)
        print("%-18s %2d x %2d x %2d  ground %d  blocks %d" % (s.name, s.w, h, s.d, s.ground, len(s.blocks)))
    write_worldgen(built)
    if len(sys.argv) > 1:
        preview(built, sys.argv[1])


if __name__ == "__main__":
    main()
