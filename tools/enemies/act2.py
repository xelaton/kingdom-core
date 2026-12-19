"""Act 2 gate bosses (bosses past the Snow Queen, thread "Design endgame bosses past the Snow Queen").

Same reference style as remodel.py (sculpt.py toolkit: exaggerated shapes, limbs split at the joints, cutout planes
for drapes, hue-shifted ramps, clustered shading). Each make_* writes geo/entity/<name>.geo.json,
animations/entity/<name>.animation.json and textures/entity/<name>.png with the bone and animation names the Java
boss uses.

Run: python3 tools/enemies/act2.py [name ...]   (make_enemies.py also runs every model in ACT2)
"""
import sculpt as S
from sculpt import Mat, Ramp, keys, osc, overlay, put, rect

# ---- palettes (darkest -> lightest, cool shadows, warm lights) ---------------------------------------------------
ROBE = Ramp("101c22", "1a2e36", "28444c", "3a5e62", "54807e")          # sea-rotted vestments
TRIM = Ramp("3e2a0e", "6e4e18", "a07c28", "d0aa48", "ecd27e")          # tarnished gold
DROWNED = Ramp("34423c", "52645a", "768a7e", "9cb0a2", "c2d2c4")       # bloated drowned skin
BRONZE = Ramp("2e1e0e", "5a3a1a", "8a5e2a", "b88a44", "dcb46e")
VERDIGRIS = Ramp("1e4a3e", "2e6a56", "468c70", "6aae8c")
IRON = Ramp("16181c", "262a30", "3c424a", "5a626c", "7c8690")
RUST = Ramp("3a1a0c", "5e2c12", "84441c", "a8622a")
KELP = Ramp("10240e", "1a3a16", "28561e", "3c722a", "5a8e36")
BARNACLE = Ramp("5a5448", "8a8270", "b8b098", "dcd6c0")
SEA_GLOW = "7affd8"
SEA_GLOW_CORE = "e6fff6"


def _barnacles(mat, ramp, seed, every=5):
    """Paint fn: base material with little barnacle rings scattered on the side faces."""
    def fn(geo, f):
        mat(geo, f)
        for face in ("north", "south", "east", "west", "top"):
            fx, fy, w, h = f[face]
            for i in range(max(1, (w * h) // (every * every))):
                x = int(S._h(fx, fy, i, seed) * w)
                y = int(S._h(fy, fx, i, seed + 1) * h)
                put(geo, f, face, x, y, ramp[3])
                put(geo, f, face, x + 1, y, ramp[2])
                put(geo, f, face, x, y + 1, ramp[1])
    return fn


def make_drowned_bishop(name="drowned_bishop", seed=48):
    """The Drowned Bishop (Act 2 boss 9): a bloated priest of the sunken cathedral, risen with the tide. Tall mitre
    crusted with barnacles, rotted teal vestments with a tarnished gold stole, kelp hanging off him, a bronze
    bell (his toll) in the right hand and a rusted anchor on a chain in the left. Hunched, belly forward, small
    glowing sea-green eyes in a swollen face.
    Refs: Bloodborne's Celestial Emissary / Vicar silhouettes (tall hat, hunched cleric), Mowzie's Mobs barako
    (bloated brute), Born in Chaos drowned for the palette; kept original."""
    g = S.Model(name, 256, 256, seed)
    robe = Mat(ROBE, seed=seed, scale=2.4, streak=True, lo=0.3, hi=0.7)
    robe_d = Mat(ROBE, mid=1, seed=seed + 1, scale=2.4, streak=True, lo=0.3, hi=0.7)
    robe_rot = overlay(robe, S.drip(Mat(KELP, mid=1, seed=seed + 9, scale=1.6), band=0, var=2, top=False, seed=seed))
    trim = Mat(TRIM, seed=seed + 2, scale=1.4, lo=0.35, hi=0.62)
    skin = Mat(DROWNED, seed=seed + 3, scale=2.8, lo=0.25, hi=0.75)
    skin_l = Mat(DROWNED, mid=3, seed=seed + 4, scale=2.8, lo=0.25, hi=0.75)
    bronze = _barnacles(Mat(BRONZE, seed=seed + 5, scale=1.6), VERDIGRIS, seed, every=4)
    iron = _barnacles(Mat(IRON, seed=seed + 6, scale=1.4), RUST, seed + 1, every=4)
    mitre = _barnacles(Mat(ROBE, mid=3, seed=seed + 7, scale=2.0), BARNACLE, seed + 2, every=4)
    kelp = S.ragged_plane(Mat(KELP, seed=seed + 8, scale=1.2, streak=True, ao=False), var=5, holes=0.06, seed=seed)
    kelp_s = S.ragged_plane(Mat(KELP, mid=1, seed=seed + 10, scale=1.2, streak=True, ao=False), var=3, seed=seed + 3)
    hem = S.ragged_plane(Mat(ROBE, mid=1, seed=seed + 11, scale=1.8, streak=True, ao=False), var=3, holes=0.04, seed=seed + 4)
    stole = S.ragged_plane(Mat(TRIM, mid=2, seed=seed + 12, scale=1.2, ao=False), var=2, seed=seed + 5)

    def face_paint(geo, f):
        skin(geo, f)
        fx, fy, w, h = f["north"]                               # 9 x 9
        rect(geo, f, "north", 0, 0, w, 2, DROWNED[1])           # shade under the mitre band
        for ex in (1, w - 3):                                   # small sunken eyes, glowing
            rect(geo, f, "north", ex, 3, 2, 1, SEA_GLOW)
            put(geo, f, "north", ex + (1 if ex == 1 else 0), 3, SEA_GLOW_CORE)
            rect(geo, f, "north", ex, 2, 2, 1, DROWNED[0])
        rect(geo, f, "north", 3, 4, 3, 2, DROWNED[3])           # swollen nose
        put(geo, f, "north", 4, 5, DROWNED[1])
        rect(geo, f, "north", 2, 7, 5, 1, "1a1412")             # slack mouth
        put(geo, f, "north", 3, 7, BARNACLE[2]); put(geo, f, "north", 5, 7, BARNACLE[1])   # rotten teeth
        rect(geo, f, "north", 1, 6, 1, 2, DROWNED[1]); rect(geo, f, "north", w - 2, 6, 1, 2, DROWNED[1])  # jowl creases

    def mitre_paint(geo, f):
        mitre(geo, f)
        for face in ("north", "south"):                         # gold cross and band
            fx, fy, w, h = f[face]
            rect(geo, f, face, w // 2 - 1, 1, 2, h - 2, TRIM[3])
            rect(geo, f, face, 1, 3, w - 2, 1, TRIM[3])
            rect(geo, f, face, 0, h - 1, w, 1, TRIM[2])

    def belly_paint(geo, f):
        skin_l(geo, f)
        fx, fy, w, h = f["north"]
        rect(geo, f, "north", w // 2, h // 2, 1, 1, DROWNED[1])  # navel
        for x in range(0, w, 3):                                # pale stretch streaks
            put(geo, f, "north", x, 2 + (x % 4), DROWNED[4])

    def robe_trimmed(geo, f):
        robe_rot(geo, f)
        for face in ("north", "south", "east", "west"):
            fx, fy, w, h = f[face]
            rect(geo, f, face, 0, 0, w, 1, TRIM[2])

    root = g.bone("root", (0, 0, 0))
    # legs: short and hidden under the skirt, only the bare swollen feet show at the hem
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        leg = g.bone(f"{side}_leg", (3.5 * sx, 9, 0), root)
        g.cube(leg, (xo(1.5, 5), 2, -2.5), (5, 8, 5), robe_d)
        g.cube(leg, (xo(1, 6), 0, -5), (6, 3, 7), skin)                                     # bare foot
        for dx in (0, 2, 4):
            g.cube(leg, (xo(1 + dx, 1), 0, -6), (1, 1, 1), skin_l)                          # toes

    body = g.bone("body", (0, 12, 0), root)
    g.cube(body, (-10, 2, -7), (20, 4, 15), robe_rot)                                      # flared hem
    g.cube(body, (-9, 6, -6.5), (18, 8, 14), robe)                                         # skirt
    for z, w in ((-7.2, 20), (8.2, 20)):
        g.plane(body, (-10, -1, z), w, 5, hem)                                             # tattered hem fringe
    for sx in (-1, 1):
        g.plane(body, (-7.5, -1, 0), 15, 5, hem, rot=(0, 90, 0), pivot=(10.2 * sx, -1, 0))
    g.plane(body, (-1.5, 0, -7.3), 3, 14, stole)                                           # stole hanging down the front

    belly = g.bone("belly", (0, 14, 0), body, rotation=(-6, 0, 0))
    g.cube(belly, (-9.5, 13, -8), (19, 10, 15), robe_trimmed)                              # bloated middle
    g.cube(belly, (-6, 14, -10), (12, 9, 3), belly_paint)                                  # belly through the torn robe
    chest = g.bone("chest", (0, 23, 1), belly, rotation=(16, 0, 0))
    g.cube(chest, (-8.5, 22, -6), (17, 8, 13), robe)
    g.cube(chest, (-10.5, 28, -7), (21, 4, 15), robe_trimmed)                              # heavy mantle
    g.cube(chest, (-11, 30, -6), (22, 2, 13), trim)                                        # gold collar
    for sx in (-1, 1):
        g.plane(chest, (3.5 * sx - 1.5, 14, -7.4), 3, 17, stole)                           # stole ends
    g.plane(chest, (-9, 12, 8.2), 18, 19, kelp)                                            # kelp down the back
    for sx in (-1, 1):
        g.plane(chest, (-6, 15, 0), 12, 16, kelp_s, rot=(0, 90, 0), pivot=(10.7 * sx, 15, 0))

    head = g.bone("head", (0, 31, -2), chest, rotation=(-18, 0, 0))
    g.cube(head, (-4.5, 31, -7), (9, 9, 8), face_paint)
    g.cube(head, (-5.5, 30, -6), (11, 4, 7), skin, inflate=0.2)                            # jowls / double chin
    g.cube(head, (-4.5, 39.5, -6), (9, 2, 7), trim)                                        # mitre band
    g.cube(head, (-4, 41.5, -5.5), (8, 8, 6), mitre_paint, rot=(0, 0, 4))
    g.cube(head, (-3, 49, -4.5), (6, 5, 4), mitre_paint, rot=(0, 0, 9), pivot=(0, 49, -2.5))
    g.cube(head, (-1.5, 53.5, -3.5), (3, 3, 2), mitre, rot=(0, 0, 14), pivot=(0, 53.5, -2.5))
    g.plane(head, (-4, 33, 1.2), 8, 10, kelp_s, rot=(-8, 0, 0), pivot=(0, 41, 1.2))         # lappets / weed behind

    # right arm: the bronze bell (his toll)
    arm_r = g.bone("right_arm", (-10.5, 29, 0), chest, rotation=(-10, 0, 8))
    g.cube(arm_r, (-16, 21, -3.5), (6, 10, 7), robe_trimmed)                                # wide sleeve
    fore_r = g.bone("right_forearm", (-13, 21.5, -0.5), arm_r, rotation=(-30, 0, 0))
    g.cube(fore_r, (-16.5, 13, -4), (7, 9, 7), robe)
    g.plane(fore_r, (-16.5, 8, 3.2), 7, 6, kelp_s)                                         # sleeve weed
    g.cube(fore_r, (-15, 9.5, -2.5), (4, 4, 4), skin)                                      # hand
    bell = g.bone("bell", (-13, 9.5, -0.5), fore_r)
    g.cube(bell, (-13.5, 7, -1), (1, 3, 1), iron)                                          # handle
    g.cube(bell, (-16, 1.5, -3.5), (6, 6, 6), bronze)                                      # bell
    g.cube(bell, (-17, -0.5, -4.5), (8, 2, 8), bronze)                                     # flared lip
    g.cube(bell, (-14, -2, -1.5), (2, 2, 2), iron)                                         # clapper

    # left arm: the anchor on its chain
    arm_l = g.bone("left_arm", (10.5, 29, 0), chest, rotation=(-6, 0, -8))
    g.cube(arm_l, (10, 21, -3.5), (6, 10, 7), robe_trimmed)
    fore_l = g.bone("left_forearm", (13, 21.5, -0.5), arm_l, rotation=(-14, 0, 0))
    g.cube(fore_l, (9.5, 13, -4), (7, 9, 7), robe)
    g.plane(fore_l, (9.5, 8, 3.2), 7, 6, kelp_s)
    g.cube(fore_l, (11, 9.5, -2.5), (4, 4, 4), skin)
    anchor = g.bone("anchor", (13, 10, -0.5), fore_l, rotation=(28, 0, 0))                  # dragged behind him
    g.cube(anchor, (12.5, 7.5, -1), (1, 3, 1), iron)                                       # chain
    g.cube(anchor, (11.5, 4.5, -2), (3, 3, 3), iron)                                       # ring
    g.cube(anchor, (12, -7, -1.5), (2, 12, 2), iron)                                       # shank
    g.cube(anchor, (9, 1.5, -1.5), (8, 2, 2), iron)                                        # stock
    g.cube(anchor, (7, -9, -1.5), (12, 3, 2), iron)                                        # crown arms
    for dx in (7, 17):
        g.cube(anchor, (dx, -7, -2), (2, 5, 3), iron, rot=(0, 0, 18 if dx < 10 else -18), pivot=(dx + 1, -9, -0.5))  # flukes

    # ---- animations (DrownedBishop.java: idle, walk, attack, toll, hook, dazed, summon) ----
    I = 3.2
    idle = {
        "root": {"position": osc(I, (0, 0.4, 0))},
        "belly": {"rotation": osc(I, (2, 0, 1.5))},                                         # heavy, wet breathing
        "head": {"rotation": osc(I, (3, 8, 2), (0, 0, 0), 0.8)},
        "right_arm": {"rotation": osc(I, (3, 0, 2), (0, 0, 0), 0.3)},
        "left_arm": {"rotation": osc(I, (3, 0, -2), (0, 0, 0), 0.5)},
        "bell": {"rotation": osc(I / 2, (0, 0, 6))},
        "anchor": {"rotation": osc(I, (5, 0, 3), (0, 0, 0), 0.9)},
    }
    W = 1.4
    walk = {  # a slow, rolling waddle: body rolls side to side, anchor drags and swings
        "root": {"position": osc(W, (0, 0.8, 0), (0, 0, 0), 0, 2)},
        "body": {"rotation": osc(W, (0, 4, 6))},
        "belly": {"rotation": osc(W, (3, 0, -3), (0, 0, 0), 0.4)},
        "head": {"rotation": osc(W, (2, -4, -4), (0, 0, 0), 0.8)},
        "right_leg": {"rotation": osc(W, (22, 0, 0))}, "left_leg": {"rotation": osc(W, (-22, 0, 0))},
        "right_arm": {"rotation": osc(W, (-10, 0, 0))}, "left_arm": {"rotation": osc(W, (10, 0, 0))},
        "bell": {"rotation": osc(W, (0, 0, 12), (0, 0, 0), 0.6)},
        "anchor": {"rotation": osc(W, (12, 0, 4), (0, 0, 0), 1.0)},
    }
    attack = {  # wind the anchor up over his shoulder, then bring it down hard
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.3, [-14, -18, 0]), (0.5, [20, 10, 0]), (0.9, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-160, 0, -20]), (0.5, [-30, 0, 0]), (0.9, [0, 0, 0]))},
        "left_forearm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-20, 0, 0]), (0.5, [0, 0, 0]), (0.9, [0, 0, 0]))},
        "anchor": {"rotation": keys((0, [0, 0, 0]), (0.3, [-30, 0, 0]), (0.5, [40, 0, 0]), (0.9, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.3, [-10, 0, 0]), (0.5, [12, 0, 0]), (0.9, [0, 0, 0]))},
    }
    toll = {  # lift the bell high and shake it (1.5 s wind-up the Java waits for, then the ring goes out)
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.4, [-12, 0, 0]), (1.4, [-12, 0, 0]), (1.6, [8, 0, 0]), (2.0, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.4, [-20, 0, 0]), (1.4, [-20, 0, 0]), (2.0, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.4, [-170, 0, 10]), (1.4, [-170, 0, 10]), (1.6, [-120, 0, 0]), (2.0, [0, 0, 0]))},
        "right_forearm": {"rotation": keys((0, [0, 0, 0]), (0.4, [20, 0, 0]), (2.0, [0, 0, 0]))},
        "bell": {"rotation": {**{f"{0.4 + 0.1 * i:.4f}": [0, 0, 24 if i % 2 else -24] for i in range(11)},
                              "0.0000": [0, 0, 0], "1.6000": [0, 0, 30], "2.0000": [0, 0, 0]}},
    }
    hook = {  # whip the anchor out at someone far away, then haul it in
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.5, [-8, 25, 0]), (0.7, [10, -20, 0]), (1.4, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.5, [-40, 0, -70]), (0.7, [-90, 0, 0]), (1.0, [-70, 0, 0]), (1.4, [0, 0, 0]))},
        "anchor": {"rotation": keys((0, [0, 0, 0]), (0.5, [0, 0, -40]), (0.7, [-80, 0, 0]), (1.0, [-60, 0, 0]), (1.4, [0, 0, 0]))},
    }
    D = 1.0
    dazed = {  # slumped, swaying, bell hanging: the punish window
        "chest": {"rotation": osc(D, (3, 0, 6), (26, 0, 0))},
        "head": {"rotation": osc(D, (4, 0, 10), (28, 0, 0), 0.6)},
        "right_arm": {"rotation": osc(D, (4, 0, 3), (10, 0, 12), 0.3)},
        "left_arm": {"rotation": osc(D, (4, 0, -3), (10, 0, -12), 0.3)},
        "bell": {"rotation": osc(D, (0, 0, 8), (0, 0, 0), 1.0)},
        "root": {"position": osc(D, (0, 0.3, 0), (0, -1.5, 0))},
    }
    summon = {  # both arms to the sky: the tide comes
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.5, [-22, 0, 0]), (1.5, [-22, 0, 0]), (2.0, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.5, [-30, 0, 0]), (1.5, [-30, 0, 0]), (2.0, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.5, [-160, 0, 30]), (1.5, [-160, 0, 30]), (2.0, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.5, [-160, 0, -30]), (1.5, [-160, 0, -30]), (2.0, [0, 0, 0]))},
        "bell": {"rotation": osc(0.4, (0, 0, 20))},
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "toll": {"loop": False, "animation_length": 2.0, "bones": toll},
        "hook": {"loop": False, "animation_length": 1.4, "bones": hook},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
        "summon": {"loop": False, "animation_length": 2.0, "bones": summon},
    }, bounds=(5, 5))
    return g.img



FORGE_IRON = Ramp("141416", "24262a", "383c42", "52585e", "727a80")      # blackened forge iron
BRASS = Ramp("3a240c", "6a4616", "9a6e24", "c89a3c", "e8c870")
EMBER = Ramp("5a1004", "a82a06", "f0620e", "ffa22a", "ffe08a")
SOOT = Ramp("0c0c0e", "18181c", "26262c", "34343c")


def _rivets(mat, ramp, every=4):
    """Paint fn: plate material with a rivet every few pixels along the edges of each side face."""
    def fn(geo, f):
        mat(geo, f)
        for face in ("north", "south", "east", "west"):
            fx, fy, w, h = f[face]
            if w < 3 or h < 3:
                continue
            for x in range(1, w - 1, every):
                put(geo, f, face, x, 1, ramp[4]); put(geo, f, face, x, h - 2, ramp[3])
    return fn


def make_forge_titan(name="forge_titan", seed=50):
    """Kharzul, the Forge Titan (Act 2 boss 10): a giant dwarf-built war automaton from the molten foundry. Squat,
    massive and top-heavy: a riveted iron barrel torso with a furnace glowing through a grate in the chest, a small
    helmed head sunk between huge shoulders, brass trim, twin smokestacks on the back, a sledgehammer fused to the
    right arm and a clawed chain-hand on the left. The armor plates on both arms and the back are their own bones
    (plate_*) so they can come off when broken (the fight's weak-spot rule).
    Refs: Mowzie's Mobs Ferrous Wroughtnaut (plated golem), Dwarf Fortress / Deep Rock steampunk machines,
    Iron's Spells keeper silhouette; kept original."""
    g = S.Model(name, 256, 256, seed)
    iron = Mat(FORGE_IRON, seed=seed, scale=2.2, lo=0.3, hi=0.72)
    iron_d = Mat(FORGE_IRON, mid=1, seed=seed + 1, scale=2.2, lo=0.3, hi=0.72)
    plate = _rivets(Mat(FORGE_IRON, mid=3, seed=seed + 2, scale=2.6, lo=0.3, hi=0.72), BRASS)
    brass = Mat(BRASS, seed=seed + 3, scale=1.4, lo=0.35, hi=0.65)
    soot = Mat(SOOT, seed=seed + 4, scale=1.6)

    def grate(geo, f):
        iron_d(geo, f)
        fx, fy, w, h = f["north"]
        for y in range(1, h - 1):
            for x in range(1, w - 1):
                hot = EMBER[4 if (y > h // 2 and abs(x - w // 2) < 2) else 3 if y > h // 3 else 2]
                put(geo, f, "north", x, y, FORGE_IRON[0] if x % 2 == 0 else hot)

    def visor(geo, f):
        iron(geo, f)
        fx, fy, w, h = f["north"]
        rect(geo, f, "north", 1, 2, w - 2, 1, EMBER[3])          # glowing eye slit
        put(geo, f, "north", w // 2, 2, EMBER[4])
        rect(geo, f, "north", 0, 0, w, 1, BRASS[3])
        for x in range(1, w - 1, 2):
            put(geo, f, "north", x, h - 1, FORGE_IRON[0])        # breathing holes

    def stack_top(geo, f):
        soot(geo, f)
        rect(geo, f, "top", 1, 1, f["top"][2] - 2, f["top"][3] - 2, EMBER[1])

    root = g.bone("root", (0, 0, 0))
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        leg = g.bone(f"{side}_leg", (6 * sx, 16, 0), root)
        g.cube(leg, (xo(2, 9), 8, -4.5), (9, 9, 9), iron)                                    # thigh
        g.cube(leg, (xo(1.5, 10), 0, -6), (10, 9, 11), plate)                                # boot
        g.cube(leg, (xo(1.5, 10), 9, -5), (10, 2, 10), brass)                                # knee ring

    body = g.bone("body", (0, 17, 0), root)
    g.cube(body, (-10, 15, -7), (20, 6, 14), iron_d)                                          # hips
    chest = g.bone("chest", (0, 21, 0), body, rotation=(8, 0, 0))
    g.cube(chest, (-12, 21, -9), (24, 18, 18), iron)                                          # barrel torso
    g.cube(chest, (-5, 25, -10), (10, 10, 1), grate)                                          # furnace grate
    g.cube(chest, (-12.5, 37, -9.5), (25, 2, 19), brass)                                      # collar ring
    g.cube(chest, (-12.5, 22, -9.5), (25, 2, 19), brass)                                      # belly ring
    back = g.bone("plate_back", (0, 30, 9), chest)
    g.cube(back, (-10, 23, 9), (20, 14, 3), plate)                                            # back armor plate
    for sx in (-1, 1):
        st = g.bone(f"stack_{'right' if sx < 0 else 'left'}", (5 * sx, 37, 10), chest)
        g.cube(st, (5 * sx - 2, 36, 9), (4, 12, 4), soot)                                     # smokestacks
        g.cube(st, (5 * sx - 2.5, 48, 8.5), (5, 2, 5), stack_top)
    head = g.bone("head", (0, 39, -3), chest)
    g.cube(head, (-4, 38, -8), (8, 7, 8), visor)                                              # helm sunk low
    g.cube(head, (-5, 44, -8.5), (10, 2, 9), brass)                                           # helm crest ring
    g.cube(head, (-1, 46, -8), (2, 3, 8), plate)                                              # crest

    # right arm: the hammer
    arm_r = g.bone("right_arm", (-14, 35, 0), chest, rotation=(0, 0, 6))
    g.cube(arm_r, (-22, 29, -6), (10, 10, 12), iron)                                          # shoulder
    pr = g.bone("plate_right_arm", (-17, 39, 0), arm_r)
    g.cube(pr, (-23, 33, -7), (12, 8, 14), plate)                                             # shoulder plate
    fore_r = g.bone("right_forearm", (-17, 29, 0), arm_r, rotation=(-20, 0, 0))
    g.cube(fore_r, (-21, 16, -4.5), (8, 13, 9), iron_d)
    g.cube(fore_r, (-21.5, 15, -5), (9, 3, 10), brass)
    hammer = g.bone("hammer", (-17, 14, 0), fore_r)
    g.cube(hammer, (-18, 2, -1), (2, 13, 2), iron_d)                                          # haft
    g.cube(hammer, (-23, -6, -6), (12, 9, 12), plate)                                         # head
    g.cube(hammer, (-23.5, -3.5, -6.5), (13, 2, 13), brass)

    # left arm: the claw and chain
    arm_l = g.bone("left_arm", (14, 35, 0), chest, rotation=(0, 0, -6))
    g.cube(arm_l, (12, 29, -6), (10, 10, 12), iron)
    pl = g.bone("plate_left_arm", (17, 39, 0), arm_l)
    g.cube(pl, (11, 33, -7), (12, 8, 14), plate)
    fore_l = g.bone("left_forearm", (17, 29, 0), arm_l, rotation=(-24, 0, 0))
    g.cube(fore_l, (13, 16, -4.5), (8, 13, 9), iron_d)
    g.cube(fore_l, (12.5, 15, -5), (9, 3, 10), brass)
    claw = g.bone("claw", (17, 14, 0), fore_l)
    for dx, rz in ((13, 12), (16.5, 0), (20, -12)):
        g.cube(claw, (dx, 6, -2.5), (2, 9, 3), iron_d, rot=(-18, 0, rz), pivot=(dx + 1, 14, -1))   # claw fingers

    # ---- animations (ForgeTitan.java: idle, walk, attack, slam, pour, grab, dazed) ----
    I = 3.0
    idle = {
        "root": {"position": osc(I, (0, 0.3, 0))},
        "chest": {"rotation": osc(I, (1.5, 2, 0))},
        "head": {"rotation": osc(I, (2, 10, 0), (0, 0, 0), 0.8)},
        "right_arm": {"rotation": osc(I, (2, 0, 1), (0, 0, 0), 0.4)},
        "left_arm": {"rotation": osc(I, (2, 0, -1), (0, 0, 0), 0.4)},
        "claw": {"rotation": osc(I / 2, (4, 0, 0))},
    }
    W = 1.6
    walk = {  # heavy stomp: root dips on each footfall, torso rolls
        "root": {"position": osc(W, (0, -0.8, 0), (0, 0, 0), 0, 2)},
        "body": {"rotation": osc(W, (0, 3, 4))},
        "right_leg": {"rotation": osc(W, (20, 0, 0))}, "left_leg": {"rotation": osc(W, (-20, 0, 0))},
        "right_arm": {"rotation": osc(W, (-12, 0, 0))}, "left_arm": {"rotation": osc(W, (12, 0, 0))},
        "head": {"rotation": osc(W, (0, -3, -3), (0, 0, 0), 0.6)},
    }
    attack = {  # backhand hammer swing
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.3, [0, 30, 0]), (0.55, [6, -30, 0]), (0.9, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-60, 0, -50]), (0.55, [-80, 0, 30]), (0.9, [0, 0, 0]))},
        "right_forearm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-30, 0, 0]), (0.55, [0, 0, 0]), (0.9, [0, 0, 0]))},
    }
    slam = {  # raise the hammer over the head (1.25 s), then drive it into the floor
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.9, [-18, 0, 0]), (1.25, [-18, 0, 0]), (1.4, [24, 0, 0]), (2.0, [24, 0, 0]), (2.4, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.9, [-175, 0, 20]), (1.25, [-175, 0, 20]), (1.4, [-60, 0, 0]), (2.0, [-60, 0, 0]), (2.4, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.9, [-160, 0, -20]), (1.25, [-160, 0, -20]), (1.4, [-55, 0, 0]), (2.0, [-55, 0, 0]), (2.4, [0, 0, 0]))},
        "root": {"position": keys((0, [0, 0, 0]), (1.25, [0, 1.5, 0]), (1.4, [0, -1.5, 0]), (2.4, [0, 0, 0]))},
    }
    pour = {  # hunch forward, furnace flares and pours along the floor
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.6, [30, 0, 0]), (1.8, [30, 0, 0]), (2.2, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.6, [-20, 0, 0]), (1.8, [-20, 0, 0]), (2.2, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-30, 0, -30]), (1.8, [-30, 0, -30]), (2.2, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-30, 0, 30]), (1.8, [-30, 0, 30]), (2.2, [0, 0, 0]))},
    }
    grab = {  # fire the claw out on its chain and drag it back
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.5, [-40, 0, 40]), (0.7, [-95, 0, 0]), (1.1, [-80, 0, 0]), (1.5, [0, 0, 0]))},
        "claw": {"rotation": keys((0, [0, 0, 0]), (0.6, [-40, 0, 0]), (0.75, [20, 0, 0]), (1.5, [0, 0, 0]))},
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.5, [0, -20, 0]), (0.7, [0, 15, 0]), (1.5, [0, 0, 0]))},
    }
    D = 1.2
    dazed = {  # overheated: vents open, slumped, arms hanging
        "chest": {"rotation": osc(D, (2, 0, 4), (22, 0, 0))},
        "head": {"rotation": osc(D, (3, 0, 6), (18, 0, 0), 0.5)},
        "right_arm": {"rotation": osc(D, (3, 0, 2), (20, 0, 10), 0.3)},
        "left_arm": {"rotation": osc(D, (3, 0, -2), (20, 0, -10), 0.3)},
        "root": {"position": osc(D, (0, 0.3, 0), (0, -2, 0))},
        "stack_right": {"rotation": osc(D / 2, (0, 0, 4))}, "stack_left": {"rotation": osc(D / 2, (0, 0, -4))},
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "slam": {"loop": False, "animation_length": 2.4, "bones": slam},
        "pour": {"loop": False, "animation_length": 2.2, "bones": pour},
        "grab": {"loop": False, "animation_length": 1.5, "bones": grab},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
    }, bounds=(6, 6))
    return g.img


# ---- Vorath the Rootmother -----------------------------------------------------------------------------------------
BARK = Ramp("1c120c", "32201a", "4c3226", "684634", "866046")           # blighted bark
BLIGHT = Ramp("241a2e", "3a2a48", "56406a", "76588e")                   # purple rot in the cracks
MOSS = Ramp("14220e", "22381a", "365426", "4e7436", "6c944a")
AMBER = Ramp("5a2a04", "9a4e08", "d88a14", "ffc23a", "ffe89a")          # the heart-sap glow


def _cracked(mat, ramp, glow, seed, every=6):
    """Paint fn: bark with blight-purple cracks running down the side faces, a few lit from inside."""
    def fn(geo, f):
        mat(geo, f)
        for face in ("north", "south", "east", "west"):
            fx, fy, w, h = f[face]
            for i in range(max(1, w // every)):
                x = int(S._h(fx, fy, i, seed) * w)
                y0 = int(S._h(fy, fx, i, seed + 1) * max(1, h // 2))
                n = 2 + int(S._h(fx + i, fy, i, seed + 2) * max(1, h // 2))
                for k in range(n):
                    if y0 + k >= h:
                        break
                    put(geo, f, face, x + (1 if k % 3 == 2 else 0), y0 + k, glow if (glow and k == n // 2 and i % 2 == 0) else ramp[1 + (k % 2)])
    return fn


def make_rootmother(name="rootmother", seed=52):
    """Vorath, the Rootmother (Act 2 boss 11): a hag grown into a blighted tree at the heart of a dying grove. A
    wide skirt of roots instead of legs, a twisted trunk body split down the chest around a glowing amber heart, long
    branch arms ending in three thorn claws, a bark face with amber eyes under a crown of antler branches, moss and
    purple rot hanging off her. She leans and sways rather than walks.
    Refs: Twilight Forest's (unused) Druid/ents, Dark Souls' Curse-Rotted Greatwood (tree with a heart), Mowzie's Mobs
    foliaath for the plant motion; kept original."""
    g = S.Model(name, 256, 256, seed)
    bark = _cracked(Mat(BARK, seed=seed, scale=2.6, streak=True, lo=0.28, hi=0.72), BLIGHT, None, seed)
    bark_d = _cracked(Mat(BARK, mid=1, seed=seed + 1, scale=2.6, streak=True, lo=0.28, hi=0.72), BLIGHT, None, seed + 1)
    bark_glow = _cracked(Mat(BARK, seed=seed + 2, scale=2.6, streak=True, lo=0.28, hi=0.72), BLIGHT, AMBER[3], seed + 2, every=4)
    bark_l = Mat(BARK, mid=3, seed=seed + 3, scale=2.0, streak=True, lo=0.3, hi=0.7)
    moss = Mat(MOSS, seed=seed + 4, scale=1.6, lo=0.3, hi=0.7)
    thorn = Mat(BLIGHT, mid=1, seed=seed + 5, scale=1.2)
    hang = S.ragged_plane(Mat(MOSS, mid=1, seed=seed + 6, scale=1.2, streak=True, ao=False), var=5, holes=0.08, seed=seed)
    hang_s = S.ragged_plane(Mat(MOSS, seed=seed + 7, scale=1.2, streak=True, ao=False), var=3, holes=0.05, seed=seed + 2)

    def heart(geo, f):
        fx, fy, w, h = f["north"]
        for face in ("north", "south", "east", "west", "top", "bottom"):
            x0, y0, fw, fh = f[face]
            for y in range(fh):
                for x in range(fw):
                    edge = x in (0, fw - 1) or y in (0, fh - 1)
                    put(geo, f, face, x, y, AMBER[2] if edge else AMBER[4] if (x + y) % 3 == 0 else AMBER[3])

    def face_paint(geo, f):
        bark_l(geo, f)
        fx, fy, w, h = f["north"]                                  # 10 x 10
        rect(geo, f, "north", 0, 0, w, 2, BARK[1])                 # brow shadow
        for ex in (1, w - 4):                                      # slanted amber eyes
            rect(geo, f, "north", ex, 3, 3, 1, AMBER[3])
            put(geo, f, "north", ex + 1, 3, AMBER[4])
            put(geo, f, "north", ex + (0 if ex == 1 else 2), 2, AMBER[2])
            rect(geo, f, "north", ex, 4, 3, 1, BARK[0])
        rect(geo, f, "north", w // 2 - 1, 4, 2, 3, BARK[2])        # long nose knot
        rect(geo, f, "north", 2, 8, w - 4, 1, BARK[0])             # split mouth
        for x in range(2, w - 2, 2):
            put(geo, f, "north", x, 8, AMBER[1])                   # sap between the teeth
        put(geo, f, "north", 1, 7, BLIGHT[2]); put(geo, f, "north", w - 2, 6, BLIGHT[2])

    root = g.bone("root", (0, 0, 0))
    # skirt of roots: a wide mound plus four splayed root limbs
    skirt = g.bone("skirt", (0, 6, 0), root)
    g.cube(skirt, (-11, 0, -10), (22, 7, 20), bark_d)
    g.cube(skirt, (-9, 7, -8), (18, 6, 16), bark)
    g.cube(skirt, (-12, 6, -11), (24, 1, 22), moss)
    for i, (nm, px, pz, ry) in enumerate((("root_front_right", -9, -8, 35), ("root_front_left", 9, -8, -35),
                                          ("root_back_right", -9, 8, 145), ("root_back_left", 9, 8, -145))):
        rb = g.bone(nm, (px, 3, pz), skirt, rotation=(0, ry, 0))
        g.cube(rb, (px - 2, 0, pz - 12), (4, 4, 12), bark_d, rot=(-8, 0, 0), pivot=(px, 2, pz))
        g.cube(rb, (px - 1.5, 0, pz - 20), (3, 3, 9), bark, rot=(6, 0, 0), pivot=(px, 1, pz - 12))
        g.cube(rb, (px - 1, 0, pz - 25), (2, 2, 6), thorn)

    body = g.bone("body", (0, 13, 0), root)
    g.cube(body, (-7, 13, -6), (14, 12, 12), bark)                                           # lower trunk
    g.plane(body, (-7.5, 13, -6.2), 15, 9, hang)                                 # moss apron
    chest = g.bone("chest", (0, 25, 0), body, rotation=(10, 0, 0))
    g.cube(chest, (-10, 25, -7), (8, 14, 13), bark_glow)                                     # split chest, right half
    g.cube(chest, (2, 25, -7), (8, 14, 13), bark_glow)                                       # left half
    g.cube(chest, (-2, 25, -3), (4, 14, 9), bark_d)                                          # back of the split
    hb = g.bone("heart", (0, 32, -5), chest)
    g.cube(hb, (-2, 29, -7), (4, 6, 4), heart)                                               # amber heart in the split
    g.cube(chest, (-11, 38, -7.5), (22, 3, 14), moss)                                        # mossy shoulders
    g.plane(chest, (-11, 30, 6.2), 22, 12, hang)                                 # moss down the back
    head = g.bone("head", (0, 41, -2), chest, rotation=(-6, 0, 0))
    g.cube(head, (-5, 40, -8), (10, 10, 9), face_paint)
    g.plane(head, (-11, 36, 1.5), 11, 8, hang_s, rot=(0, 90, 0), pivot=(-5.5, 36, 1.5))                                 # hair of moss (right)
    g.plane(head, (0, 36, 1.5), 11, 8, hang_s, rot=(0, 90, 0), pivot=(5.5, 36, 1.5))                                  # (left)
    crown = g.bone("crown", (0, 50, -3), head)
    for dx, rz, hgt in ((-4, -30, 12), (-1.5, -9, 15), (1.5, 9, 14), (4, 30, 12)):
        g.cube(crown, (dx - 1, 49, -5), (2, hgt, 2), bark_d, rot=(-6, 0, rz), pivot=(dx, 49, -4))
        g.cube(crown, (dx - 0.5, 49 + hgt - 1, -4.5), (1, 6, 1), thorn, rot=(-6, 0, rz), pivot=(dx, 49, -4))

    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        arm = g.bone(f"{side}_arm", (11 * sx, 37, 0), chest, rotation=(0, 0, 12 * sx * -1))
        g.cube(arm, (xo(10, 5), 26, -2.5), (5, 13, 5), bark)                                 # upper branch
        g.plane(arm, (xo(10, 5), 20, 2.7), 5, 8, hang_s)
        fore = g.bone(f"{side}_forearm", (12.5 * sx, 26, 0), arm, rotation=(-28, 0, 0))
        g.cube(fore, (xo(10.5, 4), 11, -2), (4, 15, 4), bark_d)                              # long forearm
        claws = g.bone(f"{side}_claws", (12.5 * sx, 11, 0), fore)
        for k, (dz, rx) in enumerate(((-2, -14), (0, 0), (2, 14))):
            g.cube(claws, (xo(11.5, 2), 2, dz - 0.75), (2, 9, 1.5), thorn, rot=(rx, 0, 0), pivot=(12.5 * sx, 11, dz))

    # ---- animations (Rootmother.java: idle, walk, attack, erupt, lash, pull, bloom, dazed) ----
    I = 3.6
    idle = {
        "body": {"rotation": osc(I, (2, 0, 2))},
        "chest": {"rotation": osc(I, (2, 3, 0), (0, 0, 0), 0.3)},
        "head": {"rotation": osc(I, (3, 8, 2), (0, 0, 0), 0.9)},
        "heart": {"scale": osc(I / 3, (0.12, 0.12, 0.12), (1, 1, 1))},
        "right_arm": {"rotation": osc(I, (3, 0, 3), (0, 0, 0), 0.5)},
        "left_arm": {"rotation": osc(I, (3, 0, -3), (0, 0, 0), 1.1)},
        "right_claws": {"rotation": osc(I / 2, (6, 0, 0))}, "left_claws": {"rotation": osc(I / 2, (6, 0, 0), (0, 0, 0), 0.7)},
        "crown": {"rotation": osc(I, (0, 0, 2))},
    }
    W = 1.8
    walk = {  # drags herself on her roots: the skirt rocks, root limbs reach in pairs
        "root": {"position": osc(W, (0, 0.5, 0), (0, 0, 0), 0, 2)},
        "skirt": {"rotation": osc(W, (0, 0, 4))},
        "root_front_right": {"rotation": osc(W, (0, 18, 0))}, "root_back_left": {"rotation": osc(W, (0, 18, 0))},
        "root_front_left": {"rotation": osc(W, (0, -18, 0))}, "root_back_right": {"rotation": osc(W, (0, -18, 0))},
        "body": {"rotation": osc(W, (0, 0, -5), (6, 0, 0))},
        "right_arm": {"rotation": osc(W, (-10, 0, 0))}, "left_arm": {"rotation": osc(W, (10, 0, 0))},
        "head": {"rotation": osc(W, (0, 0, 4), (0, 0, 0), 0.5)},
    }
    attack = {  # raking claw swipe
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.3, [0, 28, 0]), (0.5, [10, -30, 0]), (0.9, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-70, 0, -40]), (0.5, [-60, 0, 40]), (0.9, [0, 0, 0]))},
        "right_forearm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-20, 0, 0]), (0.5, [20, 0, 0]), (0.9, [0, 0, 0]))},
    }
    erupt = {  # both arms up, then plunged into the ground (hit at 1.2 s)
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.7, [-16, 0, 0]), (1.05, [-16, 0, 0]), (1.2, [34, 0, 0]), (1.7, [34, 0, 0]), (2.0, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.7, [-165, 0, 25]), (1.05, [-165, 0, 25]), (1.2, [-40, 0, 0]), (1.7, [-40, 0, 0]), (2.0, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.7, [-165, 0, -25]), (1.05, [-165, 0, -25]), (1.2, [-40, 0, 0]), (1.7, [-40, 0, 0]), (2.0, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.7, [-20, 0, 0]), (1.2, [10, 0, 0]), (2.0, [0, 0, 0]))},
        "heart": {"scale": keys((0, [1, 1, 1]), (1.0, [1.5, 1.5, 1.5]), (1.3, [1, 1, 1]))},
    }
    lash = {  # wide thorn sweep from her right to her left (hit at 1.0 s)
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.8, [0, 55, 0]), (1.0, [0, 55, 0]), (1.2, [8, -60, 0]), (1.5, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.8, [-80, 0, -60]), (1.0, [-80, 0, -60]), (1.2, [-85, 0, 40]), (1.5, [0, 0, 0]))},
        "right_forearm": {"rotation": keys((0, [0, 0, 0]), (0.8, [28, 0, 0]), (1.2, [28, 0, 0]), (1.5, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.8, [-20, 0, 30]), (1.2, [-20, 0, 30]), (1.5, [0, 0, 0]))},
    }
    pull = {  # throws a vine with the left arm, then hauls it back
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.5, [-50, 0, 45]), (0.9, [-100, 0, 0]), (1.2, [-70, 0, 0]), (1.5, [0, 0, 0]))},
        "left_forearm": {"rotation": keys((0, [0, 0, 0]), (0.9, [28, 0, 0]), (1.2, [-10, 0, 0]), (1.5, [0, 0, 0]))},
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.5, [0, -20, 0]), (0.9, [0, 18, 0]), (1.5, [0, 0, 0]))},
    }
    bloom = {  # arms spread wide and raised, heart flares: the grove answers
        "chest": {"rotation": keys((0, [0, 0, 0]), (0.6, [-14, 0, 0]), (1.6, [-14, 0, 0]), (2.0, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-120, 0, 50]), (1.6, [-120, 0, 50]), (2.0, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-120, 0, -50]), (1.6, [-120, 0, -50]), (2.0, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.6, [-24, 0, 0]), (1.6, [-24, 0, 0]), (2.0, [0, 0, 0]))},
        "heart": {"scale": keys((0, [1, 1, 1]), (0.6, [1.6, 1.6, 1.6]), (1.6, [1.6, 1.6, 1.6]), (2.0, [1, 1, 1]))},
    }
    D = 1.4
    dazed = {  # roots torn: slumped forward, arms dragging, heart exposed and pulsing fast
        "body": {"rotation": osc(D, (2, 0, 3), (14, 0, 0))},
        "chest": {"rotation": osc(D, (2, 0, 4), (20, 0, 0))},
        "head": {"rotation": osc(D, (3, 0, 8), (22, 0, 0), 0.5)},
        "right_arm": {"rotation": osc(D, (3, 0, 2), (24, 0, 14), 0.3)},
        "left_arm": {"rotation": osc(D, (3, 0, -2), (24, 0, -14), 0.6)},
        "heart": {"scale": osc(D / 4, (0.25, 0.25, 0.25), (1.2, 1.2, 1.2))},
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "erupt": {"loop": False, "animation_length": 2.0, "bones": erupt},
        "lash": {"loop": False, "animation_length": 1.5, "bones": lash},
        "pull": {"loop": False, "animation_length": 1.5, "bones": pull},
        "bloom": {"loop": False, "animation_length": 2.0, "bones": bloom},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
    }, bounds=(6, 6))
    return g.img


# ---- boss 12: Sereth, the Storm Wyrm -----------------------------------------------------------------------------
SLATE = Ramp("141a26", "1e2838", "2c3a50", "40546e", "5a7090")          # storm-slate scales
BELLY = Ramp("2a2e3a", "464c5c", "6a7284", "9098a8")                    # pale underplates
STORM = Ramp("0e3a5a", "1a6a9a", "3aa6e0", "8ad8ff", "e6f8ff")          # lightning glow
HORN = Ramp("1a1612", "34302a", "585244", "807a68")
MEMBRANE = Ramp("101828", "1c2a40", "2a3e5c", "3c5678")


def _scales(mat, ramp, glow, seed, every=5):
    """Paint fn: base mat plus staggered scale rows; glow = a lightning seam colour every so often."""
    def fn(geo, faces):
        mat(geo, faces)
        for face, (fx, fy, w, h) in faces.items():
            if w == 0 or h == 0:
                continue
            for y in range(0, h, 2):
                off = (y // 2) % 2
                for x in range(off, w, 3):
                    put(geo, faces, face, x, y, ramp[1])
            if glow:
                for x in range((seed % every), w, every):
                    for y in range(h):
                        if (x * 7 + y * 3 + seed) % 5 == 0:
                            put(geo, faces, face, x, y, glow)
    return fn


def make_storm_wyrm(name="storm_wyrm", seed=54):
    """Sereth, the Storm Wyrm (Act 2 boss 12): a long four-legged storm dragon on a thunder peak. Slate scales with
    blue lightning seams, a pale ridged belly, a long neck and horned wedge head with a glowing throat, ragged
    membrane wings it mostly keeps folded, and a long tail ending in a forked lightning blade.
    Refs: Monster Hunter's Kirin and Rathalos (stance, wing fold), Skyrim dragons (neck and wedge head); kept
    original."""
    g = S.Model(name, 256, 256, seed)
    scale = _scales(Mat(SLATE, seed=seed, scale=2.2, lo=0.3, hi=0.7), SLATE, None, seed)
    scale_g = _scales(Mat(SLATE, seed=seed + 1, scale=2.2, lo=0.3, hi=0.7), SLATE, STORM[3], seed + 1, every=4)
    scale_d = _scales(Mat(SLATE, mid=1, seed=seed + 2, scale=2.2, lo=0.3, hi=0.7), SLATE, None, seed + 2)
    belly = Mat(BELLY, seed=seed + 3, scale=1.4, streak=True, lo=0.3, hi=0.7)
    horn = Mat(HORN, seed=seed + 4, scale=1.2, streak=True)
    claw = Mat(HORN, mid=1, seed=seed + 5, scale=1.0)
    wing = S.ragged_plane(Mat(MEMBRANE, seed=seed + 6, scale=1.6, streak=True, ao=False), var=4, holes=0.05, seed=seed)

    def bolt(geo, f):
        for face in ("north", "south", "east", "west", "top", "bottom"):
            x0, y0, fw, fh = f[face]
            for y in range(fh):
                for x in range(fw):
                    put(geo, f, face, x, y, STORM[4] if (x + y) % 3 == 0 else STORM[3])

    def head_paint(geo, f):
        scale(geo, f)
        fx, fy, w, h = f["north"]
        rect(geo, f, "north", 0, 0, w, 1, SLATE[0])
        for ex in (0, w - 2):                                       # eyes on the sides of the snout front
            rect(geo, f, "north", ex, 1, 2, 1, STORM[4])
        rect(geo, f, "north", 1, h - 2, w - 2, 1, STORM[2])         # glowing mouth line
        for face in ("east", "west"):
            x0, y0, fw, fh = f[face]
            if fw > 2:
                rect(geo, f, face, 1, 1, 2, 1, STORM[4])            # side eye
                rect(geo, f, face, 0, fh - 2, fw, 1, STORM[2])

    root = g.bone("root", (0, 0, 0))
    body = g.bone("body", (0, 16, 0), root)
    g.cube(body, (-7, 12, -12), (14, 11, 24), scale_g)                                     # barrel
    g.cube(body, (-6, 11, -11), (12, 2, 22), belly)                                        # belly plates
    for z in range(-10, 12, 4):
        g.cube(body, (-1, 23, z), (2, 3, 2), horn)                                         # back ridge spikes
    chest = g.bone("chest", (0, 18, -12), body)
    g.cube(chest, (-6, 13, -18), (12, 11, 7), scale)
    neck = g.bone("neck", (0, 21, -17), chest, rotation=(-35, 0, 0))
    g.cube(neck, (-3.5, 18, -27), (7, 7, 11), scale)
    g.cube(neck, (-3, 17.5, -27), (6, 1, 11), belly)
    neck2 = g.bone("neck2", (0, 21, -26), neck, rotation=(20, 0, 0))
    g.cube(neck2, (-3, 18.5, -34), (6, 6, 9), scale_g)
    head = g.bone("head", (0, 21, -34), neck2, rotation=(15, 0, 0))
    g.cube(head, (-4, 18, -41), (8, 7, 8), head_paint)                                     # skull
    g.cube(head, (-3, 18, -48), (6, 4, 7), head_paint)                                     # snout
    jaw = g.bone("jaw", (0, 18.5, -41), head)
    g.cube(jaw, (-2.5, 16, -47.5), (5, 2, 7), belly)
    for sx in (-1, 1):
        g.cube(head, (2.5 * sx - 1, 24, -38), (2, 2, 9), horn, rot=(-25, 12 * sx, 0), pivot=(2.5 * sx, 24, -38))   # swept horns
        g.cube(head, (2.5 * sx - 0.5, 26.5, -29), (1, 1, 5), claw, rot=(-45, 12 * sx, 0), pivot=(2.5 * sx, 24, -38))
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        for part, pz in (("front", -8), ("back", 8)):
            leg = g.bone(f"{part}_{side}_leg", (6 * sx, 16, pz), body)
            g.cube(leg, (xo(5, 4), 6, pz - 2.5), (4, 11, 5), scale_d)
            g.cube(leg, (xo(5.5, 3), 0, pz - 2), (3, 7, 4), scale)
            g.cube(leg, (xo(5, 4), 0, pz - 4), (4, 1, 2), claw)                              # toe claws
        w = g.bone(f"{side}_wing", (6 * sx, 23, -6), body, rotation=(-10, -70 * sx, -25 * sx))   # folded back along the flank
        g.cube(w, (xo(6, 16), 22, -7), (16, 2, 2), scale_d)                                  # wing arm
        g.cube(w, (xo(21, 2), 20, -7), (2, 2, 2), claw)
        tip = g.bone(f"{side}_wingtip", (22 * sx, 23, -6), w, rotation=(0, 40 * sx, 0))
        g.cube(tip, (xo(22, 14), 22.5, -6.5), (14, 1, 1), scale_d)
        g.plane(w, (xo(6, 16), 8, -6), 16, 14, wing)                                          # membrane under the arm
        g.plane(tip, (xo(22, 14), 11, -6), 14, 12, wing)
    tail = g.bone("tail", (0, 18, 12), body)
    g.cube(tail, (-4.5, 14, 12), (9, 7, 12), scale)
    tail2 = g.bone("tail2", (0, 17, 24), tail)
    g.cube(tail2, (-3, 14.5, 24), (6, 5, 12), scale_g)
    tail3 = g.bone("tail3", (0, 17, 36), tail2)
    g.cube(tail3, (-2, 15, 36), (4, 3, 10), scale)
    blade = g.bone("tail_blade", (0, 16.5, 46), tail3)
    g.cube(blade, (-4, 16, 46), (3, 1, 6), bolt, rot=(0, 25, 0), pivot=(0, 16.5, 46))
    g.cube(blade, (1, 16, 46), (3, 1, 6), bolt, rot=(0, -25, 0), pivot=(0, 16.5, 46))

    # ---- animations (StormWyrm.java: idle, walk, attack, breath, dive, call, storm, dazed) ----
    I = 3.0
    idle = {
        "body": {"position": osc(I, (0, 0.4, 0))},
        "neck": {"rotation": osc(I, (3, 4, 0), (0, 0, 0), 0.4)},
        "head": {"rotation": osc(I, (4, 6, 0), (0, 0, 0), 0.9)},
        "jaw": {"rotation": osc(I / 2, (4, 0, 0), (4, 0, 0))},
        "tail": {"rotation": osc(I, (0, 10, 0))}, "tail2": {"rotation": osc(I, (0, 14, 0), (0, 0, 0), 0.6)},
        "tail3": {"rotation": osc(I, (0, 18, 0), (0, 0, 0), 1.2)},
        "right_wing": {"rotation": osc(I, (0, 0, 3))}, "left_wing": {"rotation": osc(I, (0, 0, -3))},
    }
    W = 1.1
    walk = {
        "front_right_leg": {"rotation": osc(W, (30, 0, 0))}, "back_left_leg": {"rotation": osc(W, (30, 0, 0))},
        "front_left_leg": {"rotation": osc(W, (-30, 0, 0))}, "back_right_leg": {"rotation": osc(W, (-30, 0, 0))},
        "body": {"position": osc(W, (0, 0.6, 0), (0, 0, 0), 0, 2), "rotation": osc(W, (0, 4, 0))},
        "neck": {"rotation": osc(W, (4, -6, 0))}, "head": {"rotation": osc(W, (-4, 6, 0))},
        "tail": {"rotation": osc(W, (0, -12, 0))}, "tail2": {"rotation": osc(W, (0, -16, 0), (0, 0, 0), 0.6)},
        "tail3": {"rotation": osc(W, (0, -20, 0), (0, 0, 0), 1.2)},
    }
    attack = {  # snapping bite
        "neck": {"rotation": keys((0, [0, 0, 0]), (0.3, [-20, 0, 0]), (0.45, [30, 0, 0]), (0.8, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.3, [-15, 0, 0]), (0.45, [15, 0, 0]), (0.8, [0, 0, 0]))},
        "jaw": {"rotation": keys((0, [0, 0, 0]), (0.3, [40, 0, 0]), (0.45, [0, 0, 0]), (0.8, [0, 0, 0]))},
    }
    breath = {  # rears its head, then sweeps a crackling breath forward (fires at 0.9 s, lasts to 1.6 s)
        "neck": {"rotation": keys((0, [0, 0, 0]), (0.7, [-30, 0, 0]), (0.9, [20, 0, 0]), (1.6, [20, 0, 0]), (2.0, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.7, [-20, 0, 0]), (0.9, [10, 0, 0]), (1.6, [10, 0, 0]), (2.0, [0, 0, 0]))},
        "jaw": {"rotation": keys((0, [0, 0, 0]), (0.7, [10, 0, 0]), (0.9, [45, 0, 0]), (1.6, [45, 0, 0]), (2.0, [0, 0, 0]))},
        "right_wing": {"rotation": keys((0, [0, 0, 0]), (0.7, [0, 0, 25]), (1.6, [0, 0, 25]), (2.0, [0, 0, 0]))},
        "left_wing": {"rotation": keys((0, [0, 0, 0]), (0.7, [0, 0, -25]), (1.6, [0, 0, -25]), (2.0, [0, 0, 0]))},
    }
    dive = {  # crouch low, wings half open, then the lunge (Java moves it)
        "body": {"position": keys((0, [0, 0, 0]), (0.6, [0, -3, 0]), (0.8, [0, 1, 0]), (1.4, [0, 0, 0]))},
        "neck": {"rotation": keys((0, [0, 0, 0]), (0.6, [25, 0, 0]), (0.8, [10, 0, 0]), (1.4, [0, 0, 0]))},
        "right_wing": {"rotation": keys((0, [0, 0, 0]), (0.6, [0, 0, 50]), (1.2, [0, 0, 50]), (1.4, [0, 0, 0]))},
        "left_wing": {"rotation": keys((0, [0, 0, 0]), (0.6, [0, 0, -50]), (1.2, [0, 0, -50]), (1.4, [0, 0, 0]))},
        "front_right_leg": {"rotation": keys((0, [0, 0, 0]), (0.6, [30, 0, 0]), (0.8, [-50, 0, 0]), (1.4, [0, 0, 0]))},
        "front_left_leg": {"rotation": keys((0, [0, 0, 0]), (0.6, [30, 0, 0]), (0.8, [-50, 0, 0]), (1.4, [0, 0, 0]))},
    }
    call = {  # head up to the sky, roars the lightning down
        "neck": {"rotation": keys((0, [0, 0, 0]), (0.5, [-55, 0, 0]), (1.3, [-55, 0, 0]), (1.6, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.5, [-25, 0, 0]), (1.3, [-25, 0, 0]), (1.6, [0, 0, 0]))},
        "jaw": {"rotation": keys((0, [0, 0, 0]), (0.5, [40, 0, 0]), (1.3, [40, 0, 0]), (1.6, [0, 0, 0]))},
    }
    storm = {  # rears up on the back legs, wings spread wide
        "body": {"rotation": keys((0, [0, 0, 0]), (0.6, [-30, 0, 0]), (1.8, [-30, 0, 0]), (2.2, [0, 0, 0]))},
        "right_wing": {"rotation": keys((0, [0, 0, 0]), (0.6, [-60, 0, 70]), (1.8, [-60, 0, 70]), (2.2, [0, 0, 0]))},
        "left_wing": {"rotation": keys((0, [0, 0, 0]), (0.6, [-60, 0, -70]), (1.8, [-60, 0, -70]), (2.2, [0, 0, 0]))},
        "right_wingtip": {"rotation": keys((0, [0, 0, 0]), (0.6, [0, 0, 30]), (1.8, [0, 0, 30]), (2.2, [0, 0, 0]))},
        "left_wingtip": {"rotation": keys((0, [0, 0, 0]), (0.6, [0, 0, -30]), (1.8, [0, 0, -30]), (2.2, [0, 0, 0]))},
        "neck": {"rotation": keys((0, [0, 0, 0]), (0.6, [-20, 0, 0]), (1.8, [-20, 0, 0]), (2.2, [0, 0, 0]))},
        "jaw": {"rotation": keys((0, [0, 0, 0]), (0.6, [40, 0, 0]), (1.8, [40, 0, 0]), (2.2, [0, 0, 0]))},
    }
    D = 1.6
    dazed = {  # skidded into the ground: belly down, neck slumped, wings sprawled
        "body": {"position": osc(D, (0, 0.3, 0), (0, -4, 0))},
        "neck": {"rotation": osc(D, (3, 6, 0), (35, 0, 0))},
        "head": {"rotation": osc(D, (4, 0, 8), (10, 0, 0), 0.5)},
        "right_wing": {"rotation": osc(D, (0, 0, 3), (0, 0, 45))}, "left_wing": {"rotation": osc(D, (0, 0, -3), (0, 0, -45))},
        "front_right_leg": {"rotation": osc(D, (2, 0, 0), (-40, 0, 20))}, "front_left_leg": {"rotation": osc(D, (2, 0, 0), (-40, 0, -20))},
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.8, "bones": attack},
        "breath": {"loop": False, "animation_length": 2.0, "bones": breath},
        "dive": {"loop": False, "animation_length": 1.4, "bones": dive},
        "call": {"loop": False, "animation_length": 1.6, "bones": call},
        "storm": {"loop": False, "animation_length": 2.2, "bones": storm},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
    }, bounds=(7, 5))
    return g.img


# ---- boss 13: The Pale Choir -------------------------------------------------------------------------------------
SHROUD = Ramp("1c1a26", "2e2c3e", "4a4860", "6e6c88", "9896b0")         # grey-violet funeral shroud
PALE = Ramp("6a6c78", "9a9caa", "c8cad6", "e8eaf2")                    # pale porcelain masks
SILVER = Ramp("3a3c46", "62666e", "8e939c", "bcc2ca", "e6ecf2")         # echo silver trim
GHOST = Ramp("2a4a5a", "4a8aa0", "8ad0e0", "d0f6ff")                    # the song glow


def make_pale_choir(name="pale_choir", seed=56):
    """The Pale Choir (Act 2 boss 13): a towering hooded choirmaster that floats over the floor of a ruined hall of
    echoes, its shroud trailing into ghostly tails instead of legs. Inside the hood is one porcelain mask with an open
    singing mouth, and three smaller masks of the lost choir circle its head. Long sleeves with thin silver hands
    conduct the song; a silver chain of office hangs on its chest.
    Refs: Bloodborne's Choir (hooded, singing), Hollow Knight's choir ghosts, Dark Souls' Pontiff (masks); kept
    original."""
    g = S.Model(name, 256, 256, seed)
    shroud = Mat(SHROUD, seed=seed, scale=2.4, streak=True, lo=0.3, hi=0.7)
    shroud_d = Mat(SHROUD, mid=1, seed=seed + 1, scale=2.4, streak=True, lo=0.3, hi=0.7)
    silver = Mat(SILVER, seed=seed + 2, scale=1.2)
    hand = Mat(PALE, mid=1, seed=seed + 3, scale=1.0)
    tails = S.ragged_plane(Mat(SHROUD, mid=1, seed=seed + 4, scale=1.6, streak=True, ao=False), var=6, holes=0.1, seed=seed)
    tails_s = S.ragged_plane(Mat(SHROUD, seed=seed + 5, scale=1.6, streak=True, ao=False), var=4, holes=0.06, seed=seed + 1)

    def mask_paint(open_mouth):
        def fn(geo, f):
            for face in ("north", "south", "east", "west", "top", "bottom"):
                x0, y0, fw, fh = f[face]
                for y in range(fh):
                    for x in range(fw):
                        put(geo, f, face, x, y, PALE[2] if (x * 3 + y) % 7 else PALE[1])
            fx, fy, w, h = f["north"]
            for ex in ((1, w - 3) if w >= 8 else (0, w - 2)):          # hollow eyes with a ghost light
                rect(geo, f, "north", ex, 2, 2, 2, SHROUD[0])
                put(geo, f, "north", ex + (1 if ex < w // 2 else 0), 3, GHOST[2])
            if open_mouth:
                rect(geo, f, "north", w // 2 - 1, h - 4, 2, 3, SHROUD[0])     # singing O
                put(geo, f, "north", w // 2 - 1, h - 3, GHOST[1])
                put(geo, f, "north", w // 2, h - 2, GHOST[0])
            else:
                rect(geo, f, "north", w // 2 - 1, h - 2, 2, 1, SHROUD[1])
            put(geo, f, "north", 0, h - 1, PALE[0]); put(geo, f, "north", w - 1, h - 1, PALE[0])
        return fn

    def hood_paint(geo, f):
        shroud_d(geo, f)
        fx, fy, w, h = f["north"]
        rect(geo, f, "north", 1, 1, w - 2, h - 1, SHROUD[0])          # dark hood opening

    root = g.bone("root", (0, 0, 0))
    body = g.bone("body", (0, 14, 0), root)
    g.cube(body, (-7, 10, -5), (14, 16, 10), shroud)                                       # robe
    g.cube(body, (-8, 24, -5.5), (16, 4, 11), shroud_d)                                    # shoulders
    g.cube(body, (-6, 4, -4), (12, 6, 8), shroud_d)                                        # robe narrowing below
    for x, z, w2, rot in ((-6, -4.2, 12, None), (-6, 4.2, 12, None)):
        g.plane(body, (x, -6, z), w2, 12, tails)                                           # ghost tails front and back
    g.plane(body, (-5, -6, 0), 10, 12, tails_s, rot=(0, 90, 0), pivot=(-4.2, -6, 0))
    g.plane(body, (-5, -6, 0), 10, 12, tails_s, rot=(0, 90, 0), pivot=(4.2, -6, 0))
    chain = g.bone("chain", (0, 24, -5.5), body)
    g.cube(chain, (-5, 18, -5.8), (10, 1, 1), silver, rot=(0, 0, 0))
    g.cube(chain, (-1.5, 14, -6), (3, 4, 1), silver)                                      # pendant
    head = g.bone("head", (0, 28, 0), body)
    g.cube(head, (-5, 28, -5), (10, 12, 10), hood_paint)                                   # tall hood
    g.cube(head, (-2, 40, -2), (4, 3, 4), shroud_d)                                        # hood point
    face = g.bone("face", (0, 33, -4), head)
    g.cube(face, (-4, 29, -5.4), (8, 10, 1), mask_paint(True))                            # the choirmaster's mask
    for i in range(3):
        m = g.bone(f"mask_{i + 1}", (0, 34, 0), head)
        ang = 60 + i * 120
        import math as _m
        mx, mz = 9 * _m.sin(_m.radians(ang)), -9 * _m.cos(_m.radians(ang))
        g.cube(m, (mx - 3, 32, mz - 0.5), (6, 7, 1), mask_paint(i != 1), rot=(0, -ang, 0), pivot=(mx, 35, mz))
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        arm = g.bone(f"{side}_arm", (8 * sx, 26, 0), body, rotation=(0, 0, 8 * sx))
        g.cube(arm, (xo(7.5, 5), 13, -2.5), (5, 14, 5), shroud)                             # long sleeve
        g.plane(arm, (xo(7.5, 5), 7, -2.6), 5, 6, tails_s)                                  # sleeve hangs open
        hb = g.bone(f"{side}_hand", (10 * sx, 13, 0), arm)
        g.cube(hb, (xo(9, 2), 6, -1), (2, 7, 2), hand)                                      # thin pale fingers
        g.cube(hb, (xo(8.5, 1), 5, 0.5), (1, 6, 1), hand)

    # ---- animations (PaleChoir.java: idle, walk, attack, chord, echo, blink, crescendo, dazed) ----
    I = 4.0
    float_ = {"position": osc(I, (0, 1.2, 0), (0, 2, 0))}
    idle = {
        "root": float_,
        "body": {"rotation": osc(I, (2, 0, 2))},
        "head": {"rotation": osc(I, (4, 10, 0), (0, 0, 0), 0.8)},
        "mask_1": {"rotation": osc(I, (0, 0, 0), (0, 0, 0))},
        "right_arm": {"rotation": osc(I, (8, 0, 4), (-10, 0, 0), 0.3)}, "left_arm": {"rotation": osc(I, (8, 0, -4), (-10, 0, 0), 1.3)},
    }
    spin = {f"mask_{i + 1}": {"rotation": keys((0, [0, 0, 0]), (I, [0, 360, 0]))} for i in range(3)}
    idle.update(spin)
    W = 2.4
    walk = {  # glides: leans forward, sleeves trail
        "root": {"position": osc(W, (0, 0.8, 0), (0, 2, 0))},
        "body": {"rotation": osc(W, (2, 0, 0), (14, 0, 0))},
        "right_arm": {"rotation": osc(W, (6, 0, 0), (25, 0, 0))}, "left_arm": {"rotation": osc(W, (6, 0, 0), (25, 0, 0), 0.5)},
    }
    walk.update({f"mask_{i + 1}": {"rotation": keys((0, [0, 0, 0]), (W, [0, 360, 0]))} for i in range(3)})
    attack = {  # a raking backhand with the right sleeve
        "body": {"rotation": keys((0, [0, 0, 0]), (0.3, [0, 30, 0]), (0.5, [0, -30, 0]), (0.9, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.3, [-60, 0, -50]), (0.5, [-70, 0, 40]), (0.9, [0, 0, 0]))},
    }
    chord = {  # both hands raised, then brought down as the chord lands (1.3 s)
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.8, [-160, 0, 20]), (1.2, [-160, 0, 20]), (1.35, [-40, 0, 0]), (1.8, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.8, [-160, 0, -20]), (1.2, [-160, 0, -20]), (1.35, [-40, 0, 0]), (1.8, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.8, [-20, 0, 0]), (1.35, [10, 0, 0]), (1.8, [0, 0, 0]))},
        "root": {"position": keys((0, [0, 2, 0]), (0.8, [0, 5, 0]), (1.35, [0, 1, 0]), (1.8, [0, 2, 0]))},
    }
    echo = {  # one hand sweeps across: the song repeats where you stood
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.4, [-90, 0, -60]), (0.9, [-90, 0, 50]), (1.2, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.4, [0, -25, 0]), (0.9, [0, 25, 0]), (1.2, [0, 0, 0]))},
    }
    blink = {  # folds in on itself, vanishes, unfolds (Java moves it at 0.9 s)
        "body": {"scale": keys((0, [1, 1, 1]), (0.8, [0.3, 1.2, 0.3]), (0.95, [0.3, 1.2, 0.3]), (1.3, [1, 1, 1]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.8, [0, 180, 0]), (1.3, [0, 360, 0]))},
    }
    crescendo = {  # arms spread wide, hovering high, singing
        "root": {"position": keys((0, [0, 2, 0]), (0.6, [0, 7, 0]), (1.8, [0, 7, 0]), (2.4, [0, 2, 0]))},
        "right_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-90, 0, 70]), (1.8, [-90, 0, 70]), (2.4, [0, 0, 0]))},
        "left_arm": {"rotation": keys((0, [0, 0, 0]), (0.6, [-90, 0, -70]), (1.8, [-90, 0, -70]), (2.4, [0, 0, 0]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.6, [-30, 0, 0]), (1.8, [-30, 0, 0]), (2.4, [0, 0, 0]))},
        "face": {"scale": keys((0, [1, 1, 1]), (0.6, [1.3, 1.3, 1.3]), (1.8, [1.3, 1.3, 1.3]), (2.4, [1, 1, 1]))},
    }
    D = 1.8
    dazed = {  # sunk to the floor, hood bowed, the masks drop and drift slowly
        "root": {"position": osc(D, (0, 0.4, 0), (0, -2, 0))},
        "body": {"rotation": osc(D, (2, 0, 3), (18, 0, 0))},
        "head": {"rotation": osc(D, (3, 0, 6), (30, 0, 0), 0.5)},
        "right_arm": {"rotation": osc(D, (3, 0, 0), (10, 0, 10))}, "left_arm": {"rotation": osc(D, (3, 0, 0), (10, 0, -10), 0.6)},
    }
    dazed.update({f"mask_{i + 1}": {"position": osc(D, (0, 1, 0), (0, -6, 0), i)} for i in range(3)})
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "chord": {"loop": False, "animation_length": 1.8, "bones": chord},
        "echo": {"loop": False, "animation_length": 1.2, "bones": echo},
        "blink": {"loop": False, "animation_length": 1.3, "bones": blink},
        "crescendo": {"loop": False, "animation_length": 2.4, "bones": crescendo},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
    }, bounds=(5, 5))
    return g.img

# ---- boss 14: Sir Aldric the Oathbreaker ------------------------------------------------------------------------
BLACK_STEEL = Ramp("0c0c10", "18181e", "26262e", "383842", "50505c")    # blackened plate
CRIMSON = Ramp("240608", "420c10", "661418", "8c2024", "b03634")        # old royal red, faded
OATH_GLOW = Ramp("6a0e08", "b8200e", "ff4a1e", "ffa070")                # the burning visor / steed fire
NIGHT = Ramp("08080a", "121216", "1e1e24", "2c2c34", "3c3c46")          # the nightmare steed's hide
BONE = Ramp("4a4436", "746a54", "a09478", "c8bea0")


def make_oathbreaker(name="oathbreaker", seed=58):
    """Sir Aldric the Oathbreaker (Act 2 boss 14): the old king's champion in blackened full plate, a burning slit in
    his great helm under a snapped gold circlet, a faded royal-red tabard and torn cape. Greatsword in the right hand,
    a kite shield on the left arm with the royal crest scratched out. Below half health his nightmare steed comes:
    a black skeletal warhorse with a burning mane (the "steed" bones, hidden on foot, shown by the ride animations).
    Refs: Dark Souls' Artorias / Gael (tattered knight, duel boss), Elden Ring's Night's Cavalry (black horse rider),
    Bloodborne's Ludwig (champion turned); kept original."""
    g = S.Model(name, 256, 256, seed)
    steel = Mat(BLACK_STEEL, seed=seed, scale=1.6, lo=0.3, hi=0.7)
    steel_l = Mat(BLACK_STEEL, mid=3, seed=seed + 1, scale=1.6, lo=0.3, hi=0.7)
    gold = Mat(TRIM, seed=seed + 2, scale=1.2, lo=0.35, hi=0.62)
    red = Mat(CRIMSON, seed=seed + 3, scale=2.0, streak=True)
    cape = S.ragged_plane(Mat(CRIMSON, mid=1, seed=seed + 4, scale=2.0, streak=True, ao=False), var=5, holes=0.08, seed=seed)
    hide = Mat(NIGHT, seed=seed + 5, scale=2.2, lo=0.3, hi=0.7)
    hide_d = Mat(NIGHT, mid=1, seed=seed + 6, scale=2.2, lo=0.3, hi=0.7)
    mane = S.ragged_plane(Mat(OATH_GLOW, mid=1, seed=seed + 7, scale=1.2, streak=True, ao=False), var=5, holes=0.1, seed=seed + 2)
    blade_m = Mat(IRON, mid=3, seed=seed + 8, scale=1.0, lo=0.4, hi=0.6)
    leather = Mat(RUST, mid=1, seed=seed + 9, scale=1.4)

    def helm_paint(geo, f):
        steel(geo, f)
        fx, fy, w, h = f["north"]                                  # 8 x 9
        rect(geo, f, "north", 1, 3, w - 2, 1, OATH_GLOW[2])        # burning visor slit
        put(geo, f, "north", 2, 3, OATH_GLOW[3]); put(geo, f, "north", w - 3, 3, OATH_GLOW[3])
        rect(geo, f, "north", 1, 4, w - 2, 1, BLACK_STEEL[0])
        rect(geo, f, "north", w // 2 - 1, 4, 2, h - 5, BLACK_STEEL[3])   # nose ridge
        for y in range(6, h, 2):                                   # breathing holes
            put(geo, f, "north", 2, y, BLACK_STEEL[0]); put(geo, f, "north", w - 3, y, BLACK_STEEL[0])

    def tabard_paint(geo, f):
        red(geo, f)
        for face in ("north", "south"):
            fx, fy, w, h = f[face]
            rect(geo, f, face, 0, 0, w, 1, TRIM[2])
            rect(geo, f, face, w // 2 - 1, 2, 2, 4, TRIM[1])        # the crown crest...
            rect(geo, f, face, w // 2 - 2, 2, 4, 1, TRIM[2])
            for i in range(5):                                     # ...slashed through
                put(geo, f, face, 1 + i, 1 + i, CRIMSON[0])
            for x in range(w):                                     # frayed hem
                for y in range(h - 1 - int(S._h(x, seed) * 3), h):
                    put(geo, f, face, x, y, (0, 0, 0, 0))

    def shield_paint(geo, f):
        steel_l(geo, f)
        for face in ("east", "west"):
            fx, fy, w, h = f[face]                                 # 12 wide x 16 tall
            rect(geo, f, face, 0, 0, w, 1, TRIM[2]); rect(geo, f, face, 0, h - 1, w, 1, TRIM[1])
            rect(geo, f, face, 0, 0, 1, h, TRIM[1]); rect(geo, f, face, w - 1, 0, 1, h, TRIM[2])
            rect(geo, f, face, 3, 4, 6, 6, CRIMSON[2])             # royal field
            rect(geo, f, face, 5, 5, 2, 3, TRIM[3]); rect(geo, f, face, 4, 5, 4, 1, TRIM[3])
            for i in range(9):                                     # gouged across
                put(geo, f, face, 2 + i, 3 + i, BLACK_STEEL[0]); put(geo, f, face, 3 + i, 3 + i, BLACK_STEEL[1])
            for x in (0, 1, w - 2, w - 1):                         # kite taper at the bottom
                for y in range(h - 4, h):
                    if (x < 2 and y - (h - 4) > x) or (x >= w - 2 and y - (h - 4) > w - 1 - x):
                        put(geo, f, face, x, y, (0, 0, 0, 0))

    def blade_paint(geo, f):
        blade_m(geo, f)
        for face in ("east", "west"):
            fx, fy, w, h = f[face]                                 # 16 long x 3 tall
            rect(geo, f, face, 0, 1, w, 1, IRON[2])                # fuller
            put(geo, f, face, 0, 0, (0, 0, 0, 0)); put(geo, f, face, 0, h - 1, (0, 0, 0, 0))  # point
            put(geo, f, face, 5, 2, IRON[1]); put(geo, f, face, 11, 0, IRON[1])                # nicks

    def skull_paint(geo, f):
        hide(geo, f)
        fx, fy, w, h = f["east"]
        for face in ("east", "west"):
            fx, fy, w, h = f[face]                                 # 10 long x 5 tall
            rect(geo, f, face, 1, 0, w - 2, 1, BONE[2])            # bare skull ridge
            rect(geo, f, face, 2, 1, 2, 1, OATH_GLOW[2])           # burning eye
            rect(geo, f, face, w - 4, h - 2, 3, 1, BONE[1])        # teeth
        fx, fy, w, h = f["north"]
        rect(geo, f, "north", 0, 0, w, h, BONE[2])

    def ribs_paint(geo, f):
        hide(geo, f)
        for face in ("east", "west"):
            fx, fy, w, h = f[face]                                 # 22 long x 10 tall
            for x in range(6, 16, 3):
                rect(geo, f, face, x, 2, 1, 6, BONE[1])            # ribs showing through
                put(geo, f, face, x, 2, BONE[2])
            rect(geo, f, face, 5, 8, 12, 1, NIGHT[0])

    root = g.bone("root", (0, 0, 0))
    body = g.bone("body", (0, 12, 0), root)
    g.cube(body, (-5, 12, -3), (10, 12, 6), steel)                                          # breastplate
    g.cube(body, (-5.5, 12, -3.5), (11, 2, 7), gold)                                        # sword belt
    g.cube(body, (-4, 18, -3.6), (8, 5, 1), steel_l)                                        # chest plate ridge
    g.plane(body, (-3.5, 3, -3.7), 7, 11, tabard_paint)                                     # tabard front
    g.plane(body, (-3.5, 3, 3.7), 7, 11, tabard_paint)                                      # and back
    g.plane(body, (-5, 1, 3.9), 10, 23, cape)                                               # torn cape
    head = g.bone("head", (0, 24, 0), body)
    g.cube(head, (-4, 24, -4), (8, 9, 8), helm_paint)                                       # great helm
    g.cube(head, (-4.5, 31, -4.5), (9, 1, 9), gold)                                         # circlet
    for x, z, h2 in ((-4.5, -4.5, 3), (3.5, -4.5, 1), (-0.5, -4.5, 2), (-4.5, 3.5, 2), (3.5, 3.5, 3)):
        g.cube(head, (x, 32, z), (1, h2, 1), gold)                                          # its spikes, one snapped
    g.cube(head, (-1, 33, -1), (2, 2, 6), red, rot=(-20, 0, 0), pivot=(0, 33, 2))           # plume stub
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        arm = g.bone(f"{side}_arm", (6 * sx, 23, 0), body)
        g.cube(arm, (xo(4.5, 6), 20, -3.5), (6, 5, 7), steel_l)                             # pauldron
        g.cube(arm, (xo(5, 4), 11, -2), (4, 11, 4), steel)                                  # arm
        g.cube(arm, (xo(4.5, 5), 9, -2.5), (5, 4, 5), steel_l)                              # gauntlet
        leg = g.bone(f"{side}_leg", (2.5 * sx, 12, 0), root)
        g.cube(leg, (xo(0, 5), 0, -2.5), (5, 12, 5), steel)
        g.cube(leg, (xo(0, 5), 5, -3), (5, 3, 1), steel_l)                                  # knee cop
        g.cube(leg, (xo(0, 5), 0, -3.5), (5, 2, 6), steel_l)                                # sabaton
    sword = g.bone("sword", (-7, 10, -1), "right_arm")
    g.cube(sword, (-8, 9.5, -3), (2, 2, 4), leather)                                        # grip
    g.cube(sword, (-8.5, 9, 1), (3, 3, 2), gold)                                            # pommel
    g.cube(sword, (-10.5, 9.5, -4), (7, 2, 1), gold)                                        # crossguard
    g.cube(sword, (-7.5, 9, -20), (1, 3, 16), blade_paint)                                  # greatsword blade
    shield = g.bone("shield", (10, 16, 0), "left_arm")
    g.cube(shield, (9.5, 7, -6), (1, 16, 12), shield_paint)                                 # kite shield

    # The nightmare steed: its own top-level bone (not under root) so the rider can be lifted onto it.
    steed = g.bone("steed", (0, 0, 0))
    sb = g.bone("steed_body", (0, 17, 0), steed)
    g.cube(sb, (-5, 12, -11), (10, 10, 22), ribs_paint)                                     # barrel
    g.cube(sb, (-5.5, 21, -4), (11, 2, 8), red)                                             # caparison saddle cloth
    g.plane(sb, (-6, 13, -4), 8, 8, cape, rot=(0, 90, 0), pivot=(-5.6, 13, 0))
    g.plane(sb, (-6, 13, -4), 8, 8, cape, rot=(0, 90, 0), pivot=(5.6, 13, 0))
    neck = g.bone("steed_neck", (0, 20, -10), sb)
    g.cube(neck, (-3, 18, -15), (6, 12, 6), hide_d, rot=(30, 0, 0), pivot=(0, 20, -11))
    g.plane(neck, (0, 22, -16), 8, 12, mane, rot=(30, 90, 0), pivot=(0, 20, -11))           # burning mane
    hd = g.bone("steed_head", (0, 29, -17), neck)
    g.cube(hd, (-2.5, 26, -27), (5, 5, 10), skull_paint)                                    # long skull
    g.cube(hd, (-2, 31, -19), (1, 3, 1), hide_d); g.cube(hd, (1, 31, -19), (1, 3, 1), hide_d)   # ears
    for nm, x, z in (("steed_leg_fl", -3.5, -8), ("steed_leg_fr", 3.5, -8), ("steed_leg_bl", -3.5, 8), ("steed_leg_br", 3.5, 8)):
        lg = g.bone(nm, (x, 13, z), sb)
        g.cube(lg, (x - 1.5, 0, z - 1.5), (3, 13, 3), hide)
        g.cube(lg, (x - 2, 0, z - 2), (4, 2, 4), Mat(BONE, mid=1, seed=seed + 10, scale=1.0))   # hoof
    tail = g.bone("steed_tail", (0, 20, 11), sb)
    g.plane(tail, (0, 8, 11), 10, 13, mane, rot=(20, 90, 0), pivot=(0, 20, 11))

    # ---- animations (Oathbreaker.java: idle, walk, attack, combo, bash, lunge, summon, charge, ride, ride_idle, dazed)
    hidden = {"steed": {"scale": keys((0, [0, 0, 0]))}}
    shown = {"scale": keys((0, [1, 1, 1]))}
    I = 3.0
    idle = {
        "body": {"rotation": osc(I, (1.5, 0, 0), (4, 0, 0))},
        "head": {"rotation": osc(I, (2, 4, 0), (0, 0, 0), 0.7)},
        "right_arm": {"rotation": osc(I, (2, 0, 0), (-20, 0, 6))},                 # sword held low and ready
        "left_arm": {"rotation": osc(I, (2, 0, 0), (-35, 20, 0), 0.4)},            # shield up across the body
        **hidden,
    }
    W = 1.4
    walk = {
        "root": {"position": osc(W, (0, 0.5, 0), freq=2)},
        "body": {"rotation": osc(W, (0, 5, 0), (6, 0, 0))},
        "right_leg": {"rotation": osc(W, (28, 0, 0))}, "left_leg": {"rotation": osc(W, (28, 0, 0), phase=3.1416)},
        "right_arm": {"rotation": osc(W, (8, 0, 0), (-25, 0, 6), 3.1416)},
        "left_arm": {"rotation": osc(W, (4, 0, 0), (-35, 20, 0))},
        **hidden,
    }
    attack = {
        "right_arm": {"rotation": keys((0, [-20, 0, 6]), (0.3, [-150, 0, 10]), (0.5, [-40, 0, -10]), (0.9, [-20, 0, 6]))},
        "body": {"rotation": keys((0, [4, 0, 0]), (0.3, [-6, 15, 0]), (0.5, [14, -10, 0]), (0.9, [4, 0, 0]))},
    }
    # Combo (2.4 s): cut right to left at 0.6 s, back cut at 1.2 s, raise high 1.3-2.2 s, overhead lands at 2.3 s.
    combo = {
        "right_arm": {"rotation": keys((0, [-20, 0, 6]), (0.4, [-80, 50, 0]), (0.6, [-80, -60, 0]), (0.95, [-90, -60, 0]),
                                       (1.2, [-80, 50, 0]), (1.45, [-175, 0, 0]), (2.15, [-180, 0, 0]), (2.3, [-35, 0, 0]), (2.4, [-35, 0, 0]))},
        "left_arm": {"rotation": keys((0, [-35, 20, 0]), (1.45, [-175, -10, 0]), (2.15, [-180, -10, 0]), (2.3, [-40, 0, 0]), (2.4, [-35, 20, 0]))},
        "body": {"rotation": keys((0, [4, 0, 0]), (0.4, [0, 25, 0]), (0.6, [8, -25, 0]), (0.95, [6, -25, 0]), (1.2, [8, 25, 0]),
                                  (1.45, [-12, 0, 0]), (2.15, [-14, 0, 0]), (2.3, [26, 0, 0]), (2.4, [24, 0, 0]))},
        "right_leg": {"rotation": keys((0, [0, 0, 0]), (2.15, [-10, 0, 0]), (2.3, [-30, 0, 0]), (2.4, [-28, 0, 0]))},
        "left_leg": {"rotation": keys((0, [0, 0, 0]), (2.3, [20, 0, 0]), (2.4, [20, 0, 0]))},
    }
    bash = {  # shield raised for 0.5 s, then shoved forward
        "left_arm": {"rotation": keys((0, [-35, 20, 0]), (0.4, [-80, 40, 0]), (0.5, [-85, 0, 0]), (0.6, [-90, -10, 0]), (0.9, [-35, 20, 0]))},
        "body": {"rotation": keys((0, [4, 0, 0]), (0.4, [-4, -20, 0]), (0.55, [16, 10, 0]), (0.9, [4, 0, 0]))},
        "root": {"position": keys((0, [0, 0, 0]), (0.5, [0, 0, 0]), (0.6, [0, 0, -2]), (0.9, [0, 0, 0]))},
    }
    lunge = {  # draws the blade back low (0.8 s), then a full-length thrust
        "right_arm": {"rotation": keys((0, [-20, 0, 6]), (0.7, [10, -20, 20]), (0.8, [10, -20, 20]), (0.9, [-90, 0, 0]), (1.3, [-90, 0, 0]), (1.6, [-20, 0, 6]))},
        "body": {"rotation": keys((0, [4, 0, 0]), (0.7, [10, 30, 0]), (0.9, [24, -10, 0]), (1.3, [22, -10, 0]), (1.6, [4, 0, 0]))},
        "right_leg": {"rotation": keys((0, [0, 0, 0]), (0.7, [20, 0, 0]), (0.9, [-40, 0, 0]), (1.3, [-40, 0, 0]), (1.6, [0, 0, 0]))},
        "left_leg": {"rotation": keys((0, [0, 0, 0]), (0.7, [-20, 0, 0]), (0.9, [35, 0, 0]), (1.3, [35, 0, 0]), (1.6, [0, 0, 0]))},
    }
    seat = {"root": {"position": keys((0, [0, 10, 0]))},
            "right_leg": {"rotation": keys((0, [-50, 0, -38]))}, "left_leg": {"rotation": keys((0, [-50, 0, 38]))}}
    # Summon (1.8 s): sword raised to the sky, the steed rises out of the ground under him, he ends seated.
    summon = {
        "right_arm": {"rotation": keys((0, [-20, 0, 6]), (0.5, [-175, 0, 0]), (1.4, [-175, 0, 0]), (1.8, [-30, 0, 6]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.5, [-25, 0, 0]), (1.4, [-25, 0, 0]), (1.8, [0, 0, 0]))},
        "steed": {"scale": keys((0, [0, 0, 0]), (0.5, [0.01, 0.01, 0.01]), (1.4, [1, 1, 1]), (1.8, [1, 1, 1])),
                  "position": keys((0, [0, -12, 0]), (0.5, [0, -12, 0]), (1.4, [0, 0, 0]), (1.8, [0, 0, 0]))},
        "root": {"position": keys((0, [0, 0, 0]), (0.5, [0, 0, 0]), (1.4, [0, 10, 0]), (1.8, [0, 10, 0]))},
        "right_leg": {"rotation": keys((0, [0, 0, 0]), (0.9, [0, 0, 0]), (1.4, [-50, 0, -38]))},
        "left_leg": {"rotation": keys((0, [0, 0, 0]), (0.9, [0, 0, 0]), (1.4, [-50, 0, 38]))},
    }
    R = 0.7
    gallop = {
        "steed": shown,
        **seat,
        "root": {"position": osc(R, (0, 1.2, 0), (0, 11, 0), freq=1)},
        "steed_body": {"rotation": osc(R, (5, 0, 0)), "position": osc(R, (0, 1.2, 0), (0, 1, 0))},
        "steed_neck": {"rotation": osc(R, (8, 0, 0), (-5, 0, 0), 1.0)},
        "steed_leg_fl": {"rotation": osc(R, (45, 0, 0))}, "steed_leg_fr": {"rotation": osc(R, (45, 0, 0), phase=0.6)},
        "steed_leg_bl": {"rotation": osc(R, (40, 0, 0), phase=3.1416)}, "steed_leg_br": {"rotation": osc(R, (40, 0, 0), phase=3.7)},
        "steed_tail": {"rotation": osc(R, (10, 0, 0), (25, 0, 0), 0.5)},
        "body": {"rotation": osc(R, (3, 0, 0), (10, 0, 0))},
        "right_arm": {"rotation": keys((0, [-60, 0, 30]))},                          # sword out to the side
        "left_arm": {"rotation": keys((0, [-40, 20, 0]))},
    }
    RI = 2.4
    ride_idle = {
        "steed": shown,
        **seat,
        "steed_neck": {"rotation": osc(RI, (4, 6, 0), (-8, 0, 0))},
        "steed_head": {"rotation": osc(RI, (6, 0, 0), (0, 0, 0), 0.8)},
        "steed_tail": {"rotation": osc(RI, (0, 12, 0), (15, 0, 0))},
        "steed_leg_fl": {"rotation": keys((0, [0, 0, 0]), (1.0, [0, 0, 0]), (1.2, [-30, 0, 0]), (1.4, [0, 0, 0]), (RI, [0, 0, 0]))},   # paws the ground
        "body": {"rotation": osc(RI, (1.5, 0, 0), (2, 0, 0))},
        "right_arm": {"rotation": osc(RI, (2, 0, 0), (-30, 0, 15))},
        "left_arm": {"rotation": osc(RI, (2, 0, 0), (-35, 20, 0))},
    }
    charge = {  # rears, then leans into the charge with the blade levelled (1.2 s windup)
        "steed_body": {"rotation": keys((0, [0, 0, 0]), (0.4, [-30, 0, 0]), (0.8, [-30, 0, 0]), (1.1, [6, 0, 0]), (1.4, [0, 0, 0]))},
        "steed_leg_fl": {"rotation": keys((0, [0, 0, 0]), (0.4, [-70, 0, 0]), (0.8, [-50, 0, 0]), (1.1, [0, 0, 0]))},
        "steed_leg_fr": {"rotation": keys((0, [0, 0, 0]), (0.4, [-50, 0, 0]), (0.8, [-70, 0, 0]), (1.1, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [-30, 0, 15]), (0.4, [-170, 0, 0]), (1.0, [-170, 0, 0]), (1.2, [-80, 0, 10]), (1.4, [-80, 0, 10]))},
        "body": {"rotation": keys((0, [2, 0, 0]), (0.4, [-15, 0, 0]), (1.1, [22, 0, 0]), (1.4, [20, 0, 0]))},
    }
    D = 2.0
    dazed = {  # down on one knee, leaning on the sword
        "root": {"position": keys((0, [0, -4, 0]))},
        "body": {"rotation": osc(D, (2, 0, 2), (24, 0, 0))},
        "head": {"rotation": osc(D, (3, 0, 5), (20, 0, 0), 0.5)},
        "right_leg": {"rotation": keys((0, [-80, 0, 0]))}, "left_leg": {"rotation": keys((0, [20, 0, 0]))},
        "right_arm": {"rotation": osc(D, (2, 0, 0), (-60, 0, 0))},
        "left_arm": {"rotation": osc(D, (3, 0, 0), (-10, 0, -10), 0.6)},
        **hidden,
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": idle},
        "walk": {"loop": True, "animation_length": W, "bones": walk},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "combo": {"loop": False, "animation_length": 2.4, "bones": combo},
        "bash": {"loop": False, "animation_length": 0.9, "bones": bash},
        "lunge": {"loop": False, "animation_length": 1.6, "bones": lunge},
        "summon": {"loop": False, "animation_length": 1.8, "bones": summon},
        "charge": {"loop": False, "animation_length": 1.4, "bones": charge},
        "ride": {"loop": True, "animation_length": R, "bones": gallop},
        "ride_idle": {"loop": True, "animation_length": RI, "bones": ride_idle},
        "dazed": {"loop": True, "animation_length": D, "bones": dazed},
    }, bounds=(6, 6))
    return g.img


ASH = Ramp("1e1c1c", "353230", "4e4a46", "6c6762", "8e8882")              # ash-grey dead flesh and plate
MANTLE = Ramp("1a1022", "2c1a38", "422852", "5c3a6c", "7a5288")          # faded royal purple
EMBERS = Ramp("6a3a08", "c27a14", "ffc23a", "fff0a8")                    # the cold gold burning in the helm
SHARDS = (Ramp("1a6a5a", "3ac2a4", "7affd8", "e6fff6"),                  # tideglass (the Bishop)
          Ramp("7a2a06", "c8520e", "ff8a2a", "ffd08a"),                  # emberiron (the Titan)
          Ramp("7a4a06", "c88a14", "ffc23a", "ffeea0"),                  # heartwood (the Rootmother)
          Ramp("123a6a", "2a72c0", "5ab4ff", "d0ecff"),                  # stormscale (the Wyrm)
          Ramp("3a1a6a", "6e42b8", "b07aff", "ead8ff"),                  # echo silver (the Choir)
          Ramp("5a0a06", "a8180e", "ff3a2a", "ffb0a0"))                  # oathsteel (Aldric)


def make_hollow_king(name="hollow_king", seed=60):
    """The Hollow King (Act 2 final boss): the last king of the old realm, gone hollow. A tall, gaunt figure in ash-grey
    plate under a long faded-purple mantle, a hollow open-faced helm with two cold-gold eyes in the dark, and a cracked
    gold crown with six sockets, each holding a coloured Crown Shard (one per Act 2 boss). A long royal sword.
    The "crown" bone is hidden by the *_crownless animations and blown apart by "shatter" (phase 3).
    Refs: Dark Souls' Gwyn (burnt-out king, final duel), Elden Ring's Godfrey/Radagon (king who borrows powers),
    Hollow Knight's Pale King (hollow royal silhouette); kept original."""
    g = S.Model(name, 256, 256, seed)
    plate = Mat(ASH, seed=seed, scale=1.6, lo=0.3, hi=0.7)
    plate_l = Mat(ASH, mid=3, seed=seed + 1, scale=1.6, lo=0.3, hi=0.7)
    gold = Mat(TRIM, seed=seed + 2, scale=1.2, lo=0.35, hi=0.62)
    robe = Mat(MANTLE, seed=seed + 3, scale=2.0, streak=True)
    mantle = S.ragged_plane(Mat(MANTLE, mid=1, seed=seed + 4, scale=2.0, streak=True, ao=False), var=6, holes=0.1, seed=seed)
    fur = Mat(BONE, mid=2, seed=seed + 5, scale=2.4)
    blade_m = Mat(IRON, mid=3, seed=seed + 6, scale=1.0, lo=0.4, hi=0.6)
    leather = Mat(SOOT, mid=2, seed=seed + 7, scale=1.4)

    def helm_paint(geo, f):
        plate(geo, f)
        fx, fy, w, h = f["north"]                                  # 8 x 10
        rect(geo, f, "north", 2, 2, w - 4, h - 3, ASH[0])          # the hollow under the open face
        rect(geo, f, "north", 2, 4, 1, 1, EMBERS[2]); rect(geo, f, "north", w - 3, 4, 1, 1, EMBERS[2])   # cold gold eyes
        put(geo, f, "north", 2, 3, EMBERS[1]); put(geo, f, "north", w - 3, 3, EMBERS[1])
        rect(geo, f, "north", 3, h - 3, w - 6, 1, ASH[1])          # a jaw line in the dark
        rect(geo, f, "north", 0, 0, w, 1, TRIM[1])                 # brow band

    def crown_paint(geo, f):
        gold(geo, f)
        for face in ("north", "south", "east", "west"):
            fx, fy, w, h = f[face]
            rect(geo, f, face, 0, h - 1, w, 1, TRIM[1])
            for x in range(1, w, 3):                               # cracks
                put(geo, f, face, x, int(S._h(x, seed + len(face)) * h), TRIM[0])

    def robe_paint(geo, f):
        robe(geo, f)
        for face in ("north", "south"):
            fx, fy, w, h = f[face]
            rect(geo, f, face, w // 2 - 1, 0, 2, h, TRIM[1])       # gold seam down the front
            rect(geo, f, face, 0, 0, w, 1, TRIM[2])
            for x in range(w):                                     # burnt hem
                for y in range(h - 1 - int(S._h(x, seed + 3) * 3), h):
                    put(geo, f, face, x, y, (0, 0, 0, 0) if S._h(x, y) > 0.5 else ASH[0])

    def blade_paint(geo, f):
        blade_m(geo, f)
        for face in ("east", "west"):
            fx, fy, w, h = f[face]                                 # 20 long x 3 tall
            rect(geo, f, face, 0, 1, w, 1, EMBERS[0])              # a dim gold fuller
            put(geo, f, face, 0, 0, (0, 0, 0, 0)); put(geo, f, face, 0, h - 1, (0, 0, 0, 0))  # point
            for x in range(3, w, 5):
                put(geo, f, face, x, 2, IRON[1])                   # nicks

    root = g.bone("root", (0, 0, 0))
    body = g.bone("body", (0, 13, 0), root)
    g.cube(body, (-4.5, 13, -2.5), (9, 13, 5), plate)                                      # gaunt cuirass
    g.cube(body, (-3.5, 19, -3), (7, 6, 1), plate_l)                                       # sunken chest plate
    g.cube(body, (-5, 13, -3), (10, 2, 6), gold)                                           # royal belt
    g.cube(body, (-6.5, 24, -3.5), (13, 3, 7), fur)                                        # bone-grey fur collar
    g.cube(body, (-4.5, 3, -2.8), (9, 10, 5.6), robe_paint)                                # long robe skirt
    g.plane(body, (-6.5, -1, 3.9), 13, 26, mantle)                                         # mantle, down to the ground
    head = g.bone("head", (0, 26, 0), body)
    g.cube(head, (-4, 26, -4), (8, 10, 8), helm_paint)                                     # hollow helm
    crown = g.bone("crown", (0, 36, 0), head)
    for o, sz in (((-4.5, 36, -4.5), (9, 2, 1)), ((-4.5, 36, 3.5), (9, 2, 1)),
                  ((-4.5, 36, -3.5), (1, 2, 7)), ((3.5, 36, -3.5), (1, 2, 7))):
        g.cube(crown, o, sz, crown_paint)                                                  # cracked crown band (open ring)
    for i, (x, z) in enumerate(((-4.5, -4.5), (-0.5, -4.8), (3.5, -4.5), (3.5, 3.5), (-0.5, 3.8), (-4.5, 3.5))):
        g.cube(crown, (x, 38, z), (1, 3 if i % 3 == 1 else 2, 1), gold)                   # tines
        shard = Mat(SHARDS[i], seed=seed + 20 + i, scale=0.8, lo=0.4, hi=0.6)
        g.cube(crown, (x - 0.5, 36, z - 0.6 if z < 0 else z + 0.6), (2, 2, 1), shard)   # Crown Shard in its socket
    for side, sx in (("right", -1), ("left", 1)):
        xo = lambda a, w: (a if sx > 0 else -a - w)  # noqa: E731
        arm = g.bone(f"{side}_arm", (5.5 * sx, 25, 0), body)
        g.cube(arm, (xo(4, 5), 22, -3), (5, 5, 6), plate_l)                                # pauldron
        g.cube(arm, (xo(4.5, 3), 12, -1.5), (3, 12, 3), plate)                             # long thin arm
        g.cube(arm, (xo(4, 4), 9, -2), (4, 4, 4), plate_l)                                 # gauntlet
        leg = g.bone(f"{side}_leg", (2.2 * sx, 13, 0), root)
        g.cube(leg, (xo(0, 4), 0, -2), (4, 13, 4), plate)
        g.cube(leg, (xo(0, 4), 0, -3), (4, 2, 5), plate_l)                                 # sabaton
    sword = g.bone("sword", (-6.5, 10, -1), "right_arm")
    g.cube(sword, (-7.5, 9.5, -3), (2, 2, 4), leather)                                     # grip
    g.cube(sword, (-8, 9, 1), (3, 3, 2), gold)                                             # pommel
    g.cube(sword, (-10.5, 9.5, -4), (8, 2, 1), gold)                                       # crossguard
    g.cube(sword, (-7, 9, -24), (1, 3, 20), blade_paint)                                   # long royal blade

    # ---- animations (HollowKing.java) ----------------------------------------------------------------------------
    worn = {"crown": {"scale": keys((0, [1, 1, 1]))}}
    gone = {"crown": {"scale": keys((0, [0, 0, 0]))}}
    I = 3.2
    idle = {
        "body": {"rotation": osc(I, (1.5, 0, 0), (6, 0, 0))},                          # a tired stoop
        "head": {"rotation": osc(I, (2, 5, 0), (4, 0, 0), 0.7)},
        "right_arm": {"rotation": osc(I, (2, 0, 0), (-15, 0, 8))},                     # sword trailing low
        "left_arm": {"rotation": osc(I, (3, 0, 0), (-5, 0, -6), 0.4)},
    }
    W = 1.5
    walk = {
        "root": {"position": osc(W, (0, 0.4, 0), freq=2)},
        "body": {"rotation": osc(W, (0, 4, 0), (8, 0, 0))},
        "right_leg": {"rotation": osc(W, (24, 0, 0))}, "left_leg": {"rotation": osc(W, (24, 0, 0), phase=3.1416)},
        "right_arm": {"rotation": osc(W, (6, 0, 0), (-20, 0, 8), 3.1416)},
        "left_arm": {"rotation": osc(W, (14, 0, 0), (-5, 0, -6))},
    }
    D = 2.0
    dazed = {  # kneels, the sword planted, head bowed (the "spent" window)
        "root": {"position": keys((0, [0, -4.5, 0]))},
        "body": {"rotation": osc(D, (2, 0, 2), (26, 0, 0))},
        "head": {"rotation": osc(D, (3, 0, 5), (24, 0, 0), 0.5)},
        "right_leg": {"rotation": keys((0, [-80, 0, 0]))}, "left_leg": {"rotation": keys((0, [20, 0, 0]))},
        "right_arm": {"rotation": osc(D, (2, 0, 0), (-60, 0, 0))},
        "left_arm": {"rotation": osc(D, (3, 0, 0), (-60, 0, 0), 0.6)},
    }
    # crownless: same bones, quicker and more hunched
    idle_b = {**idle, "body": {"rotation": osc(2.0, (2.5, 0, 0), (12, 0, 0))}, "head": {"rotation": osc(2.0, (4, 8, 0), (8, 0, 0), 0.7)}}
    walk_b = {**walk, "body": {"rotation": osc(W, (0, 6, 0), (14, 0, 0))}}
    attack = {
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.3, [-150, 0, 10]), (0.5, [-40, 0, -10]), (0.9, [-15, 0, 8]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.3, [-6, 15, 0]), (0.5, [16, -10, 0]), (0.9, [6, 0, 0]))},
    }

    def combo_anim(hit3):
        """Cut at 0.6 s, back cut at 1.2 s, sword raised high, overhead lands at hit3 s (Java HIT3 / HIT3_CROWNLESS)."""
        up, top, end = 1.4, hit3 - 0.15, hit3 + 0.1
        return {
            "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.4, [-80, 50, 0]), (0.6, [-80, -60, 0]), (0.95, [-90, -60, 0]),
                                           (1.2, [-80, 50, 0]), (up, [-175, 0, 0]), (top, [-180, 0, 0]), (hit3, [-35, 0, 0]), (end, [-35, 0, 0]))},
            "left_arm": {"rotation": keys((0, [-5, 0, -6]), (up, [-175, -10, 0]), (top, [-180, -10, 0]), (hit3, [-40, 0, 0]), (end, [-5, 0, -6]))},
            "body": {"rotation": keys((0, [6, 0, 0]), (0.4, [0, 25, 0]), (0.6, [8, -25, 0]), (0.95, [6, -25, 0]), (1.2, [8, 25, 0]),
                                      (up, [-12, 0, 0]), (top, [-14, 0, 0]), (hit3, [28, 0, 0]), (end, [26, 0, 0]))},
            "right_leg": {"rotation": keys((0, [0, 0, 0]), (top, [-10, 0, 0]), (hit3, [-30, 0, 0]), (end, [-28, 0, 0]))},
            "left_leg": {"rotation": keys((0, [0, 0, 0]), (hit3, [20, 0, 0]), (end, [20, 0, 0]))},
        }
    # Ash step (0.9 s windup): sinks into ash, gone (scaled to nothing), back behind you and cleaves at 1.0 s.
    ash_step = {
        "root": {"scale": keys((0, [1, 1, 1]), (0.5, [1, 0.6, 1]), (0.8, [0.05, 0.05, 0.05]), (0.9, [0.05, 0.05, 0.05]), (1.0, [1, 1, 1])),
                 "position": keys((0, [0, 0, 0]), (0.8, [0, -6, 0]), (0.9, [0, -6, 0]), (1.0, [0, 0, 0]))},
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.9, [-100, 70, 0]), (1.1, [-90, -80, 0]), (1.5, [-15, 0, 8]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.9, [0, 40, 0]), (1.1, [10, -40, 0]), (1.5, [6, 0, 0]))},
    }
    # Rise (2.5 s, 66%): sword planted, arms out, head back; the shards flare (crown grows a little and pulses).
    rise = {
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.5, [-40, 0, 60]), (2.0, [-40, 0, 70]), (2.5, [-15, 0, 8]))},
        "left_arm": {"rotation": keys((0, [-5, 0, -6]), (0.5, [-40, 0, -60]), (2.0, [-40, 0, -70]), (2.5, [-5, 0, -6]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.5, [-30, 0, 0]), (2.0, [-35, 0, 0]), (2.5, [0, 0, 0]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.5, [-10, 0, 0]), (2.0, [-12, 0, 0]), (2.5, [6, 0, 0]))},
        "crown": {"scale": keys((0, [1, 1, 1]), (0.6, [1.25, 1.25, 1.25]), (0.9, [1.1, 1.1, 1.1]), (1.2, [1.25, 1.25, 1.25]),
                                (1.5, [1.1, 1.1, 1.1]), (1.8, [1.25, 1.25, 1.25]), (2.5, [1, 1, 1]))},
    }
    # Shatter (2.5 s, 25%): clutches his head, the crown swells and bursts (scale to 0 at 1.2 s), he roars.
    shatter = {
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.4, [-150, 0, 40]), (1.2, [-160, 0, 40]), (1.5, [-30, 0, 60]), (2.5, [-15, 0, 8]))},
        "left_arm": {"rotation": keys((0, [-5, 0, -6]), (0.4, [-150, 0, -40]), (1.2, [-160, 0, -40]), (1.5, [-30, 0, -60]), (2.5, [-5, 0, -6]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.4, [20, 0, 0]), (1.2, [25, 10, 0]), (1.5, [-40, 0, 0]), (2.2, [-35, 0, 0]), (2.5, [8, 0, 0]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.4, [24, 0, 0]), (1.2, [26, 0, 0]), (1.5, [-14, 0, 0]), (2.5, [12, 0, 0]))},
        "crown": {"scale": keys((0, [1, 1, 1]), (0.9, [1.2, 1.2, 1.2]), (1.15, [1.4, 1.4, 1.4]), (1.2, [0, 0, 0]), (2.5, [0, 0, 0]))},
    }
    E = 1.6  # echoes: 1.2 s telegraph (Java ECHO_WINDUP 24), the move lands at 1.2 s
    echo_toll = {  # raises the sword like a bell clapper and strikes the ground
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.6, [-170, 0, 0]), (1.1, [-175, 0, 0]), (1.2, [-60, 0, 0]), (E, [-15, 0, 8]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.6, [-10, 0, 0]), (1.2, [30, 0, 0]), (E, [6, 0, 0]))},
    }
    echo_slam = {  # both hands overhead, a whole-body slam
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.7, [-175, 0, 10]), (1.1, [-180, 0, 10]), (1.2, [-20, 0, 0]), (E, [-15, 0, 8]))},
        "left_arm": {"rotation": keys((0, [-5, 0, -6]), (0.7, [-175, 0, -10]), (1.1, [-180, 0, -10]), (1.2, [-20, 0, 0]), (E, [-5, 0, -6]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (0.7, [-16, 0, 0]), (1.2, [34, 0, 0]), (E, [6, 0, 0]))},
        "root": {"position": keys((0, [0, 0, 0]), (0.7, [0, 2, 0]), (1.2, [0, -2, 0]), (E, [0, 0, 0]))},
    }
    echo_roots = {  # plants the sword point down; roots answer
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.6, [-120, 0, 0]), (1.2, [-30, 0, 0]), (E, [-15, 0, 8]))},
        "left_arm": {"rotation": keys((0, [-5, 0, -6]), (0.6, [-120, 0, 0]), (1.2, [-30, 0, 0]), (E, [-5, 0, -6]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (1.2, [28, 0, 0]), (E, [6, 0, 0]))},
    }
    echo_lightning = {  # sword raised to the sky, then swept down
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.5, [-180, 0, 0]), (1.1, [-180, 0, 0]), (1.2, [-80, 0, 20]), (E, [-15, 0, 8]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.5, [-30, 0, 0]), (1.1, [-30, 0, 0]), (E, [0, 0, 0]))},
    }
    echo_chord = {  # arms wide, head back, a silent scream
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (0.6, [-80, 0, 80]), (1.2, [-90, 0, 90]), (E, [-15, 0, 8]))},
        "left_arm": {"rotation": keys((0, [-5, 0, -6]), (0.6, [-80, 0, -80]), (1.2, [-90, 0, -90]), (E, [-5, 0, -6]))},
        "head": {"rotation": keys((0, [0, 0, 0]), (0.6, [-40, 0, 0]), (1.2, [-45, 0, 0]), (E, [0, 0, 0]))},
    }
    L = 2.0  # lunge: draw back low (1.2 s), thrust for up to 0.7 s
    echo_lunge = {
        "right_arm": {"rotation": keys((0, [-15, 0, 8]), (1.0, [10, -20, 20]), (1.2, [-90, 0, 0]), (1.8, [-90, 0, 0]), (L, [-15, 0, 8]))},
        "body": {"rotation": keys((0, [6, 0, 0]), (1.0, [10, 30, 0]), (1.2, [26, -10, 0]), (1.8, [24, -10, 0]), (L, [6, 0, 0]))},
        "right_leg": {"rotation": keys((0, [0, 0, 0]), (1.0, [20, 0, 0]), (1.2, [-40, 0, 0]), (1.8, [-40, 0, 0]), (L, [0, 0, 0]))},
        "left_leg": {"rotation": keys((0, [0, 0, 0]), (1.0, [-20, 0, 0]), (1.2, [35, 0, 0]), (1.8, [35, 0, 0]), (L, [0, 0, 0]))},
    }
    g.write({
        "idle": {"loop": True, "animation_length": I, "bones": {**idle, **worn}},
        "walk": {"loop": True, "animation_length": W, "bones": {**walk, **worn}},
        "dazed": {"loop": True, "animation_length": D, "bones": {**dazed, **worn}},
        "idle_crownless": {"loop": True, "animation_length": 2.0, "bones": {**idle_b, **gone}},
        "walk_crownless": {"loop": True, "animation_length": W, "bones": {**walk_b, **gone}},
        "dazed_crownless": {"loop": True, "animation_length": D, "bones": {**dazed, **gone}},
        "attack": {"loop": False, "animation_length": 0.9, "bones": attack},
        "combo": {"loop": False, "animation_length": 2.4, "bones": combo_anim(2.3)},
        "combo_crownless": {"loop": False, "animation_length": 2.0, "bones": combo_anim(1.9)},
        "ash_step": {"loop": False, "animation_length": 1.5, "bones": ash_step},
        "rise": {"loop": False, "animation_length": 2.5, "bones": rise},
        "shatter": {"loop": False, "animation_length": 2.5, "bones": shatter},
        "echo_toll": {"loop": False, "animation_length": E, "bones": echo_toll},
        "echo_slam": {"loop": False, "animation_length": E, "bones": echo_slam},
        "echo_roots": {"loop": False, "animation_length": E, "bones": echo_roots},
        "echo_lightning": {"loop": False, "animation_length": E, "bones": echo_lightning},
        "echo_chord": {"loop": False, "animation_length": E, "bones": echo_chord},
        "echo_lunge": {"loop": False, "animation_length": L, "bones": echo_lunge},
    }, bounds=(6, 6))
    return g.img


ACT2 = ["drowned_bishop", "forge_titan", "rootmother", "storm_wyrm", "pale_choir", "oathbreaker", "hollow_king"]


if __name__ == "__main__":
    import sys
    for n in sys.argv[1:] or ACT2:
        globals()["make_" + n]()
        print("wrote", n)
