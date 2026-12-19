"""Warrior skill animations for Player Animator (the library Better Combat ships with).

Run from the repo root:  python tools/anim/make_warrior_anims.py
Writes src/main/resources/assets/kingdom_core/player_animations/warrior_<skill>.json

How it works: each skill is a few hand-posed keys (tick, easing, pose). The generator plays them
through a small rig (rig.py) and writes one keyframe per tick, so it can add what hand keys can't:
  - planted feet: hips turn and lean while the legs keep their place on the ground, so a twist or a
    bend happens at the waist instead of tilting the whole player like a plank (Better Combat's
    animations do the same by counter-turning the legs)
  - ground contact: the hips drop so the lowest foot stays on the ground in lunges and wide stances,
    and "lift" makes real hops
  - springs: the head and the free arm chase their posed angle on a spring, so they lag, overshoot
    and settle by themselves (overlapping action)
  - shake: a tremor for roars, impacts and grinding the blade into the ground
Skill damage lands on the cast tick, so every strike lands within ~4 ticks.

Pose channels (radians, pixels, blocks):
  hips      pitch (negative = lean forward), yaw (twist; feet stay planted), roll, x/z (blocks, z
            negative = forward), lift (blocks off the ground), plant (1 = feet keep facing forward,
            0 = legs turn with the hips, for the Whirlwind spin)
  rightArm/leftArm  pitch (negative = forward/up, -3.1 = overhead), yaw, roll (out to the side:
            right +, left -), dx/dy/dz shoulder offset in pixels (dy negative = up, dz negative = forward)
  rightLeg/leftLeg  pitch (negative = foot forward), yaw, roll (out: right +, left -), in the ground's
            frame (the hips' lean and twist are taken out); dy (negative = lift the foot), dz
  head      pitch (positive = look down), yaw, roll; head_follow says how much the head turns with the
            hips (0 = eyes stay on the target)
  shake     tremor strength 0..1
  sword     pitch/yaw/roll of the held sword, turned about the grip so the hilt stays in the fist
            (pitch 1.4 = the blade runs straight on out of the fist along the arm, for one-handed thrusts)
A sword in the right hand points forward from the hand (~10 degrees down when the arm hangs), so
the blade tilts up by however far the arm swings forward in the world: forward swing = -armPitch + hipsPitch.
"""
import json
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rig  # noqa: E402

TAU = rig.TAU
RETURN = 6        # ticks to blend back to the vanilla pose
SUB = 10          # spring sub-steps per tick

L = "LINEAR"
IN, OUT, INOUT = "EASEINQUAD", "EASEOUTQUAD", "EASEINOUTQUAD"
IN3, OUT3 = "EASEINCUBIC", "EASEOUTCUBIC"
IN4, OUT4 = "EASEINQUART", "EASEOUTQUART"
SNAP = "EASEOUTEXPO"
SINE = "EASEINOUTSINE"


def hips(pitch=0.0, yaw=0.0, roll=0.0, x=0.0, z=0.0, lift=0.0, plant=1.0):
    return {"hips": dict(pitch=pitch, yaw=yaw, roll=roll, x=x, z=z, lift=lift, plant=plant)}


def R(pitch=0.0, yaw=0.0, roll=0.0, dx=0.0, dy=0.0, dz=0.0):
    return {"rightArm": dict(pitch=pitch, yaw=yaw, roll=roll, dx=dx, dy=dy, dz=dz)}


def Lf(pitch=0.0, yaw=0.0, roll=0.0, dx=0.0, dy=0.0, dz=0.0):
    return {"leftArm": dict(pitch=pitch, yaw=yaw, roll=roll, dx=dx, dy=dy, dz=dz)}


def legs(r=0.0, l=0.0, rr=0.0, lr=0.0, rdy=0.0, ldy=0.0, rdz=0.0, ldz=0.0, ry=0.0, ly=0.0):
    return {"rightLeg": dict(pitch=r, roll=rr, yaw=ry, dy=rdy, dz=rdz),
            "leftLeg": dict(pitch=l, roll=lr, yaw=ly, dy=ldy, dz=ldz)}


def head(pitch=0.0, yaw=0.0, roll=0.0):
    return {"head": dict(pitch=pitch, yaw=yaw, roll=roll)}


def shake(s):
    return {"fx": dict(shake=s)}


def sword(pitch=0.0, yaw=0.0, roll=0.0):
    return {"sword": dict(pitch=pitch, yaw=yaw, roll=roll)}


def P(*parts):
    out = {}
    for p in parts:
        for k, v in p.items():
            out.setdefault(k, {}).update(v)
    return out


class Anim:
    def __init__(self, desc, keys, springs=None, head_follow=(0.6, 0.4), shake_parts=None):
        self.desc, self.keys = desc, keys
        self.springs = springs if springs is not None else {"head": (4.5, 0.42), "leftArm": (5.5, 0.45)}
        self.head_follow = head_follow   # (yaw, pitch): how much the head turns/leans with the hips
        self.shake_parts = shake_parts


ANIMS = {}

# --- Charge: a 10-tick dash with hits along the way --------------------------------------------
# A one-handed dash: coil with the blade drawn back, then burst forward low in a long stride, sword arm
# straight out ahead with the blade turned to run on from the fist (sword pitch ~1.4) so the point
# leads, the free arm flung back for balance. The front foot plants for a final reaching thrust,
# the body rocks on past it, and the arm comes down with the blade still held level, point forward.
def _dash_arm(lean, reach=1.45, dz=-2.0):
    """Sword arm held out in front: reach = how far it swings forward in the world (pi/2 = level)."""
    return P(R(pitch=lean - reach, yaw=-0.04, roll=0.04, dz=dz, dy=-0.5), sword(pitch=1.4))


ANIMS["charge"] = Anim("Coil, then a low one-handed dash with the sword thrust out ahead, plant and reach", [
    (0, L, P()),
    (1, OUT, P(hips(pitch=-0.3, yaw=-0.25, z=0.04), R(pitch=0.65, yaw=0.25, roll=0.1, dz=2), sword(pitch=0.6),
               Lf(pitch=-0.85, yaw=-0.25, roll=-0.1), legs(0.4, -0.4, 0.06, -0.06), head(pitch=0.15))),
    # the dash: three scissoring strides, body bobbing and rolling with them, free arm pumping
    # against the legs, the sword arm held dead steady out in front
    *[(t, OUT4 if t == 3 else L, P(
        hips(pitch=-0.78 - 0.03 * (i % 2), yaw=0.12, roll=0.05 * (1 if i % 2 == 0 else -1),
             z=-0.12 - 0.02 * i, lift=0.06 if i % 2 == 0 else 0.015),
        _dash_arm(-0.78 - 0.03 * (i % 2), dz=-2.0 - 0.15 * i),
        Lf(pitch=1.3 if i % 2 == 0 else 0.35, yaw=0.1, roll=-0.4),
        legs(1.0, -1.0, 0.04, -0.06, ldy=-1.8) if i % 2 == 0 else legs(-0.85, 0.95, 0.04, -0.06, rdy=-1.8),
        head(pitch=-0.5))) for i, t in enumerate((3, 6, 9))],
    # plant: the front foot lands, the hips drive on and the arm reaches to full length
    (11, OUT4, P(hips(pitch=-0.6, yaw=0.18, roll=-0.03, z=-0.32), _dash_arm(-0.6, reach=1.5, dz=-4.5),
                 Lf(pitch=1.0, yaw=0.15, roll=-0.55, dz=1.5), legs(0.85, -0.9, 0.05, -0.08, ldz=-1.5),
                 head(pitch=-0.35), shake(0.3))),
    (13, OUT, P(hips(pitch=-0.66, yaw=0.2, roll=-0.03, z=-0.37), _dash_arm(-0.66, reach=1.52, dz=-5),
                Lf(pitch=1.05, yaw=0.15, roll=-0.6, dz=1.5), legs(0.85, -0.9, 0.05, -0.08, ldz=-1.5),
                head(pitch=-0.38))),
    (17, SINE, P(hips(pitch=-0.18, yaw=0.05, z=-0.1), R(pitch=-0.9, yaw=-0.1, dz=-1), sword(pitch=0.68),
                 Lf(pitch=0.3, roll=-0.25), legs(0.3, -0.35, 0.03, -0.04), head(pitch=-0.05))),
    (21, SINE, P(hips(pitch=-0.03), R(pitch=-0.3), sword(pitch=0.22), Lf(pitch=0.05, roll=-0.08), legs(0.08, -0.08))),
], head_follow=(0.6, 0.15))

# Hip and wrist arcs lead into a crossing cut, then a low outside recovery.
def _pose(t, trunk, arm, free, stance, blade, gaze=0, lift=0, drive=0, shoulder=0):
    bend, turn, bank = trunk
    split, spread = stance
    return (t, L, P(hips(bend, turn, bank, x=-.06*turn, z=-drive, lift=lift),
                    R(*arm, dz=-shoulder, dy=-.25*shoulder), Lf(*free),
                    legs(split, -split, spread, -spread, ldz=-2*drive, ry=.5*spread, ly=-.5*spread),
                    sword(*blade), head(gaze, turn*.18, -bank*.45)))


def rest(t):
    return _pose(t,(0,0,0),(-.21,0,.06),(-.1,0,-.06),(0,0),(0,))


ANIMS["cleave"] = Anim("Right shoulder leads a descending draw cut, elbow checks the return", [
    _pose(0,(-.12,-.57,.07),(-1.44,.69,.26),(-.89,.55,-.2),(.26,.14),(.53,),.08),
    _pose(1,(-.09,-.86,.11),(-1.93,.83,.08),(-1.22,.31,-.19),(.38,.18),(.52,.22),.09),
    _pose(3,(-.31,.23,-.09),(-1.87,-.16,.06),(-.55,-.34,-.53),(.61,.16),(1.06,.12),-.08,drive=.2,shoulder=2),
    _pose(5,(-.41,1.02,-.17),(-1.59,-.88,.14),(.67,-.17,-.49),(.68,.2),(1.13,-.27),-.12,drive=.23,shoulder=2.1),
    _pose(7,(-.29,1.13,-.09),(-1.43,-.97,.18),(.74,0,-.55),(.61,.18),(1.29,-.4),-.11,drive=.18),
    _pose(11,(-.15,.38,.04),(-.86,-.38,.19),(-.39,.08,-.3),(.39,.1),(.47,-.2),.03,drive=.05),
    _pose(15,(-.07,-.18,.04),(-.39,.16,.26),(-.52,.17,-.15),(.19,.07),(.19,),.04),
    rest(20)],head_follow=(.24,.46))

ANIMS["war_cry"] = Anim("Strike the chest, salute overhead, punch the order forward", [
    rest(0),
    _pose(4,(-.36,.47,-.1),(-.84,-.32,.24),(-1.48,.77,-.16),(.44,.22),(.44,),.28,drive=.06),
    _pose(6,(-.44,.42,-.12),(-.61,.21,.48),(-1.23,.79,-.09),(.5,.24),(.28,),.28,drive=.1),
    _pose(11,(.18,-.3,.09),(-2.81,.32,-.44),(-1.81,-.73,-.21),(.34,.23),(.74,.24),-.52,shoulder=1.1),
    _pose(14,(.26,-.41,.12),(-2.94,.35,-.49),(-1.63,-.84,-.39),(.32,.22),(.84,.22),-.58),
    _pose(20,(.04,.21,-.02),(-2.55,.48,-.19),(-1.59,.17,-.21,0,0,-2),(.49,.17),(.49,.13),-.22,drive=.14),
    _pose(24,(-.12,.23,-.08),(-1.89,.88,.17),(-1.5,.09,-.14),(.46,.14),(.2,.19),-.12,drive=.12),
    _pose(30,(-.11,-.14,.02),(-.45,.16,.44),(-.49,.14,-.32),(.22,.1),(.14,),.07),
    rest(37)],head_follow=(.65,.62))

ANIMS["ground_slam"] = Anim("Drop the right shoulder into a wide low slam, kick back and rise", [
    _pose(0,(.12,-.52,.13),(-2.31,.41,-.23),(-1.45,.31,-.13),(.32,.12),(.47,),-.21),
    _pose(1,(.17,-.61,.11),(-2.73,.43,-.32),(-1.52,.38,-.1),(.51,.19),(.72,),-.14,lift=.09),
    _pose(3,(-.77,.2,-.14),(-1.51,-.06,.21),(.16,.21,-.62),(.75,.19),(.99,),.21,drive=.21,shoulder=1.7),
    _pose(5,(-.85,.42,-.22),(-1.22,-.16,.24),(.76,0,-.82),(.82,.2),(.88,),.32,drive=.24,shoulder=1),
    _pose(8,(-.63,.34,-.11),(-1.52,-.21,.24),(.31,0,-.61),(.69,.22),(.84,),.17,drive=.21),
    _pose(11,(-.68,.29,-.14),(-1.45,-.12,.26),(.22,0,-.54),(.71,.21),(.88,),.18,drive=.2),
    _pose(17,(-.24,-.22,.08),(-1.16,.43,.38),(-.92,.26,-.19),(.41,.15),(.43,),.02,drive=.08),
    rest(25)],head_follow=(.45,.44))

ANIMS["rage"] = Anim("Draw the blade to the chest, wrench it free and take a low hunting guard", [
    rest(0),
    _pose(5,(-.21,-.51,.12),(-1.22,.34,.36),(-1.44,.52,-.17),(.42,.21),(.48,),.18),
    _pose(10,(-.49,.12,-.13),(-1.52,-.58,.19),(-1.07,.33,-.23),(.58,.24),(.06,-.36),.37,drive=.11),
    _pose(13,(-.52,.17,-.17),(-1.63,-.62,.19),(-1.08,.35,-.29),(.61,.22),(.09,-.36),.31,drive=.14),
    _pose(17,(.18,-.45,.18),(-.93,1.07,1.06),(-.35,-.37,-1.13),(.37,.23),(.44,.42),-.39),
    _pose(20,(.11,-.61,.22),(-.51,.84,1.21),(.28,-.21,-1.08),(.43,.22),(.35,.41),-.27),
    _pose(26,(-.31,-.56,.13),(.64,.39,.59),(-1.51,.24,-.21),(.61,.19),(-.07,.36),.02,drive=.17),
    _pose(31,(-.22,-.43,.1),(.48,.25,.48),(-1.28,.29,-.25),(.52,.17),(.16,.28),.01,drive=.09),
    rest(41)],head_follow=(.38,.5))

# Six cuts with alternating foot plants. Accelerate through the front and
# draw the point in on the back of each revolution. No unspooling at rest.
def _turn(t):
    cycle = min(t//10, 5)
    phase = TAU*t/10
    yaw = phase - 6*TAU + .33*math.sin(phase) + 1.06
    reach = (.5+.5*math.cos(phase))
    step = math.sin(phase-.68)
    level = [.12,-.26,.23,-.34,.34,-.12][cycle]
    level *= .5+.5*math.cos(phase-math.pi)
    bank = .16*math.sin(phase+.5)
    finish = max(0,(t-50)/10)
    return (t,L,P(hips(-.18-.16*reach-.19*finish,yaw,bank,lift=.042*step**2,plant=0),
                  R(-1.53+level-.29*reach,.85+.34*reach,.16, dz=-1.7*reach),
                  Lf(-1.06+.94*reach,.62-.78*reach,-.37-.54*reach),
                  legs(.51*step,-.51*step,.15,-.15,rdy=-2*max(step,0),ldy=2*min(step,0)),
                  head(.04+.12*finish,-.21*math.cos(phase),-.6*bank),
                  sword(.84+.18*reach,.18*math.sin(phase),.09)))


ANIMS["whirlwind"] = Anim("Six passing cuts, alternating high and low with a final braking step",
    [_turn(t) for t in range(54)] + [
        (56,L,P(hips(-.32,-.9,.14,plant=0),R(-1.77,.75,.28),Lf(-.83,.5,-.49),
                legs(-.47,.51,.16,-.17),sword(.85,.24),head(.04,-.41))),
        _pose(59,(-.59,.32,-.15),(-1.69,-.54,.23),(.65,-.31,-.62),(.71,.19),(1.05,-.12),.12,drive=.23),
        _pose(62,(-.51,.68,-.17),(-1.44,-.82,.16),(.73,-.23,-.65),(.68,.16),(1.16,-.24),.12,drive=.16),
        _pose(67,(-.2,.22,.02),(-.71,-.24,.28),(-.37,.12,-.25),(.37,.12),(.37,),.06),
        rest(73)], springs={},head_follow=(1,.4))

# Earthshatter begins on the first path segment. Hold the point in the seam,
# wrench upward on the final segment and finish with the blade over the shoulder.
ANIMS["earthshatter"] = Anim("Pierce the seam, ride the fracture and rip the point skyward", [
    _pose(0,(-.14,-.61,.18),(-1.44,.26,.31),(-1.48,.56,-.18),(.42,.17),(.88,),.13),
    _pose(2,(-.67,.09,-.08),(-1.74,-.26,.07),(-1.49,.44,-.14),(.83,.14),(1.32,),.17,drive=.28,shoulder=2.1),
    _pose(4,(-.87,.16,-.14),(-1.55,-.34,.09),(-1.48,.52,-.14),(.91,.16),(1.17,),.29,drive=.32,shoulder=1.9),
    _pose(8,(-.61,.09,-.08),(-1.53,-.31,.07),(-1.31,.47,-.11),(.82,.14),(1.29,),.18,drive=.27),
    _pose(10,(-.68,.04,-.12),(-1.46,-.32,.08),(-1.32,.46,-.16),(.87,.16),(1.25,),.08,drive=.25),
    _pose(13,(.06,-.72,.21),(-2.48,.5,-.37),(.41,-.34,-.83),(.47,.2),(.96,.15),-.36,lift=.09),
    _pose(16,(.21,-.97,.23),(-2.94,.46,-.53),(.78,-.34,-.87),(.38,.2),(.76,.13),-.52,lift=.03),
    _pose(20,(.06,-.79,.12),(-2.71,.41,-.49),(.56,-.21,-.57),(.42,.16),(.44,.18),-.27),
    _pose(27,(-.18,.44,-.07),(-1.53,-.67,.12),(-.67,-.25,-.41),(.41,.19),(.54,-.23),.09,drive=.11),
    _pose(31,(-.14,.49,-.09),(-1.21,-.77,.18),(-.46,-.18,-.37),(.34,.14),(.47,-.29),.08),
    rest(41)],springs={"head": (4.2,.58)},head_follow=(.24,.42))


SKILLS = ["charge", "cleave", "war_cry", "ground_slam", "rage", "whirlwind", "earthshatter"]
assert sorted(ANIMS) == sorted(SKILLS)

EASINGS = {"LINEAR", "INSINE", "OUTSINE", "INOUTSINE", "INQUAD", "OUTQUAD", "INOUTQUAD", "INCUBIC",
           "OUTCUBIC", "INOUTCUBIC", "INQUART", "OUTQUART", "INOUTQUART", "INEXPO", "OUTEXPO", "INOUTEXPO"}


# --- baking ---------------------------------------------------------------------------------

def channels(anim):
    ch = set()
    for _, _, p in anim.keys:
        for part, ax in p.items():
            ch.update((part, a) for a in ax)
    ch.add(("hips", "plant"))
    return sorted(ch)


# Segments that keep their own easing instead of the spline: impacts that arrive at full speed
# (EASEIN*) and explosive releases (EASEOUTEXPO). Everything else flows through its keys on a
# monotone cubic spline, so motion carries through a pose instead of stopping at every key.
KEEP_EASING = {"EASEINQUAD", "EASEINCUBIC", "EASEINQUART", "EASEOUTEXPO"}
LEAD = {"hips": 0.4}   # the hips move this many ticks ahead of the rest of the body


def _tangents(ts, vs):
    """Fritsch-Carlson slopes: C1-smooth, never overshoots between keys, 0 at the ends."""
    n = len(ts)
    d = [(vs[k + 1] - vs[k]) / (ts[k + 1] - ts[k]) for k in range(n - 1)]
    m = [0.0] * n
    for k in range(1, n - 1):
        if d[k - 1] * d[k] > 0:
            h0, h1 = ts[k] - ts[k - 1], ts[k + 1] - ts[k]
            w1, w2 = 2 * h1 + h0, h1 + 2 * h0
            m[k] = (w1 + w2) / (w1 / d[k - 1] + w2 / d[k])
    return m


def _curves(anim):
    if getattr(anim, "_curves", None) is None:
        ts = [k[0] for k in anim.keys]
        curves = {}
        for part, a in channels(anim):
            dflt = 1.0 if a == "plant" else 0.0
            vs = [k[2].get(part, {}).get(a, dflt) for k in anim.keys]
            slopes = _tangents(ts, vs)
            # Enter a rolling cut at full angular velocity, matching the following revolutions.
            if anim is ANIMS["whirlwind"] and (part, a) == ("hips","yaw"):
                slopes[0] = slopes[10]
            curves[(part, a)] = (vs, slopes)
        anim._curves = (ts, curves)
    return anim._curves


def authored(anim, t):
    """Posed channel values at a fractional tick. A channel a key leaves out is 0 in that key
    (plant: 1), so every key is a whole pose."""
    ts, curves = _curves(anim)
    keys = anim.keys
    out = {}
    for (part, a), (vs, ms) in curves.items():
        tt = min(max(t + LEAD.get(part, 0.0), ts[0]), ts[-1])
        val = vs[-1]
        for i in range(len(ts) - 1):
            if ts[i] <= tt < ts[i + 1]:
                h, u = ts[i + 1] - ts[i], (tt - ts[i]) / (ts[i + 1] - ts[i])
                e = keys[i + 1][1]
                if e in KEEP_EASING:
                    val = vs[i] + (vs[i + 1] - vs[i]) * rig.ease(e, u)
                else:
                    u2, u3 = u * u, u * u * u
                    val = ((2 * u3 - 3 * u2 + 1) * vs[i] + (u3 - 2 * u2 + u) * h * ms[i]
                           + (-2 * u3 + 3 * u2) * vs[i + 1] + (u3 - u2) * h * ms[i + 1])
                break
        out.setdefault(part, {})[a] = val
    return out


def _noise(t, k):
    return math.sin(t * 2.9 + k * 1.7) * 0.6 + math.sin(t * 5.3 + k * 2.3) * 0.4


def bake(anim):
    """One solved pose per tick: {part: {pitch, yaw, roll, x, y, z}}."""
    for _, e, _ in anim.keys:
        assert e.upper().replace("EASE", "", 1) in EASINGS, e
    end = anim.keys[-1][0]
    springs = {}  # (part, axis) -> [value, velocity]
    dt = 1 / 20 / SUB
    poses = []
    for step in range(end * SUB + 1):
        t = step / SUB
        a = authored(anim, t)
        for part, (hz, zeta) in anim.springs.items():
            w = TAU * hz
            for ax in ("pitch", "yaw", "roll"):
                target = a.get(part, {}).get(ax, 0.0)
                s = springs.setdefault((part, ax), [target, 0.0])
                s[1] += (w * w * (target - s[0]) - 2 * zeta * w * s[1]) * dt
                s[0] += s[1] * dt
                a.setdefault(part, {})[ax] = s[0]
        if step % SUB == 0:
            poses.append(solve(anim, a, t))
    return poses


def solve(anim, a, t):
    def g(part, ax):
        return a.get(part, {}).get(ax, 0.0)

    h = {k: g("hips", k) for k in ("pitch", "yaw", "roll", "x", "z", "lift")}
    plant = a["hips"]["plant"]
    sh = g("fx", "shake")
    if sh:
        h["roll"] += 0.035 * sh * _noise(t, 0)
        h["pitch"] += 0.025 * sh * _noise(t, 5)
    body = dict(pitch=h["pitch"], yaw=h["yaw"], roll=h["roll"], x=h["x"], y=0.0, z=h["z"])
    bmT = rig.tr(rig.body_in_model(body))
    out = {}
    for side in ("rightArm", "leftArm"):
        d = rig.DEFAULT_POS[side]
        out[side] = dict(pitch=g(side, "pitch"), yaw=g(side, "yaw"), roll=g(side, "roll"),
                         x=d[0] + g(side, "dx"), y=d[1] + g(side, "dy"), z=d[2] + g(side, "dz"))
    for side in ("rightLeg", "leftLeg"):
        d = rig.DEFAULT_POS[side]
        # the leg's pose in the ground's frame: facing forward when planted, turning with the hips when not
        world = rig.mm(rig.ry(-h["yaw"] * (1 - plant)), rig.rot(g(side, "pitch"), g(side, "yaw"), g(side, "roll")))
        p, y, r = rig.euler(rig.mm(bmT, world))
        out[side] = dict(pitch=p, yaw=y, roll=r, x=d[0], y=d[1] + g(side, "dy"), z=d[2] + g(side, "dz"))
    fy, fp = anim.head_follow
    hw = rig.mm(rig.mm(rig.ry(-h["yaw"] * fy), rig.rx(-h["pitch"] * fp)),
                rig.rot(g("head", "pitch"), g("head", "yaw"), g("head", "roll")))
    p, y, r = rig.euler(rig.mm(bmT, hw))
    out["head"] = dict(pitch=p, yaw=y, roll=r, x=0.0, y=0.0, z=0.0)
    if sh:
        for i, part in enumerate(anim.shake_parts or ("head", "rightArm", "leftArm")):
            out[part]["pitch"] += 0.07 * sh * _noise(t, 11 + i)
            out[part]["roll"] += 0.05 * sh * _noise(t, 17 + i)
            if part == "head":
                out[part]["yaw"] += 0.08 * sh * _noise(t, 23)
    body["y"] = h["lift"] - rig.foot_low(out, body)
    out["body"] = body
    if "sword" in a:
        sp, sy, sr = g("sword", "pitch"), g("sword", "yaw"), g("sword", "roll")
        ip, iy, ir = rig.item_turn(sp, sy, sr)
        out["rightItem"] = dict(pitch=ip, yaw=iy, roll=ir, x=0.0, y=0.0, z=0.0)
    return out


def unwrap(values):
    out = [values[0]]
    for v in values[1:]:
        v += TAU * round((out[-1] - v) / TAU)
        out.append(v)
    return out


def to_json(skill):
    anim = ANIMS[skill]
    poses = bake(anim)
    if skill == "charge":
        # Only ease the handoff between coil and extension. Do not feed this
        # adjustment into the springs or change anything from tick 3 onward.
        poses[1]["rightArm"].update(pitch=.49, yaw=.21, z=1.7)
        poses[2]["rightArm"].update(pitch=-.87, yaw=.085, z=-.15)
        poses[1]["rightItem"]["pitch"] = -.48
        poses[2]["rightItem"]["pitch"] = -1.01
    return serialize('warrior_' + skill, anim, poses)


def serialize(skill, anim, poses):
    end = len(poses) - 1
    series = {}
    parts = [part for part in rig.PARTS if part in poses[0]]
    for part in parts:
        for ax in rig.AXES:
            vals = [p[part][ax] for p in poses]
            if ax in ("pitch", "yaw", "roll") and not (part == "body" and ax == "yaw"):
                vals = unwrap(vals)
            series[(part, ax)] = vals
    # the Whirlwind spin must end on 0 turns, or the blend back to vanilla would unwind it
    assert abs(series[("body", "yaw")][-1]) < 0.2, skill
    moves = []
    for t in range(end + 1):
        for part in parts:
            moves.append({"tick": t, "easing": L, "turn": 0,
                          part: {ax: round(series[(part, ax)][t], 4) for ax in rig.AXES}})
    return {
        "name": skill,
        "author": "Kingdom Core",
        "description": anim.desc,
        "emote": {
            "isLoop": "false", "returnTick": 0, "beginTick": 0, "endTick": end, "stopTick": end + RETURN,
            "degrees": False, "easeBeforeKeyframe": True, "moves": moves,
        },
    }


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else "."
    out = os.path.join(os.path.abspath(root), "src", "main", "resources", "assets", "kingdom_core", "player_animations")
    if os.name == "nt":
        out = "\\\\?\\" + out  # long Windows paths
    os.makedirs(out, exist_ok=True)
    for skill in SKILLS:
        path = os.path.join(out, "warrior_" + skill + ".json")
        with open(path, "w", newline="\n") as f:
            json.dump(to_json(skill), f, separators=(",", ":"))
            f.write("\n")
        print("wrote", os.path.basename(path), os.path.getsize(path) // 1024, "KB")


if __name__ == "__main__":
    main()
