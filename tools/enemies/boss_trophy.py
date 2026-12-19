#!/usr/bin/env python3
"""Boss trophy blocks for our own gate bosses (Act 2), to match the Twilight Forest boss trophies: the boss's head as
a block you can place, and as the 3D icon on the Bosses path screen.

Takes the head cubes straight from the boss's GeckoLib model and its entity texture, so the trophy always looks like
the boss: packs the head's faces into textures/block/<boss>_trophy.png and writes models/block/<boss>_trophy.json.
Run from the repo root: python3 tools/enemies/boss_trophy.py
"""
import json
from pathlib import Path
from PIL import Image

ASSETS = Path("src/main/resources/assets/kingdom_core")
SIZE = 64  # trophy texture, square

# boss id -> (bone(s) with the head, y of the neck in the model, z of the head's middle)
BOSSES = {"drowned_bishop": ("head", 30.0, -3.0), "forge_titan": ("head", 38.0, -4.0),
          "rootmother": (("head", "crown"), 36.0, -3.0),
          "storm_wyrm": (("head", "jaw"), 16.0, -38.0),
          "pale_choir": (("head", "face"), 28.0, 0.0), "oathbreaker": ("head", 24.0, 0.0),
          "hollow_king": (("head", "crown"), 26.0, 0.0)}


def snap(angle):
    """Block models only turn an element by -45, -22.5, 0, 22.5 or 45 degrees: the nearest of those."""
    return max(-45.0, min(45.0, round(angle / 22.5) * 22.5))


def faces(cube):
    """Bedrock box UV: name -> (x, y, w, h) in the entity texture."""
    (w, h, d), (u, v) = cube["size"], cube["uv"]
    if d == 0:  # a flat sheet (hair, cloth): front then back
        return {"north": (u, v, w, h), "south": (u + w, v, w, h)}
    return {"up": (u + d, v, w, d), "down": (u + d + w, v, w, d),
            "east": (u, v + d, d, h), "north": (u + d, v + d, w, h),
            "west": (u + d + w, v + d, d, h), "south": (u + 2 * d + w, v + d, w, h)}


def build(boss, bone, neck, mid):
    geo = json.loads((ASSETS / f"geo/entity/{boss}.geo.json").read_text())["minecraft:geometry"][0]
    bones = (bone,) if isinstance(bone, str) else bone
    cubes = [c for b in geo["bones"] if b["name"] in bones for c in b.get("cubes", [])]
    src = Image.open(ASSETS / f"textures/entity/{boss}.png").convert("RGBA")
    out = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    x = y = shelf = 0
    lift = max(c.get("inflate", 0) for c in cubes)
    elements = []
    for c in cubes:
        inf = c.get("inflate", 0)
        ox, oy, oz = c["origin"]
        w, h, d = c["size"]
        thin = 0.02 if d == 0 else 0
        el = {"from": [round(8 + ox - inf, 3), round(oy - neck + lift - inf, 3), round(8 + oz - mid - inf, 3)],
              "to": [round(8 + ox + w + inf, 3), round(oy - neck + lift + h + inf, 3), round(8 + oz - mid + d + inf + thin, 3)],
              "faces": {}}
        rot = c.get("rotation", [0, 0, 0])
        px, py, pz = c.get("pivot", c["origin"])
        names = {}
        if abs(rot[1]) == 90 and d == 0:
            # a flat sheet turned side-on (hair at the sides of the head): bake the turn, it shows on east and west
            el["from"] = [round(8 + px, 3), el["from"][1], round(8 + pz - w / 2 - mid, 3)]
            el["to"] = [round(8 + px + 0.02, 3), el["to"][1], round(8 + pz + w / 2 - mid, 3)]
            names = {"north": "west", "south": "east"}
        elif rot[0] or rot[2]:
            # a block model turns an element on one axis only: the bigger of the two turns. GeckoLib mirrors the
            # model's x, so a z turn shows the other way round; an x turn tilts as drawn (the wyrm's horns rise back)
            axis, a = ("z", snap(-rot[2])) if abs(rot[2]) >= abs(rot[0]) else ("x", snap(rot[0]))
            if a:
                el["rotation"] = {"origin": [round(8 + px, 3), round(py - neck + lift, 3), round(8 + pz - mid, 3)], "axis": axis, "angle": a}
        for name, (fx, fy, fw, fh) in faces(c).items():
            name = names.get(name, name)
            if x + fw > SIZE:
                x, y, shelf = 0, y + shelf, 0
            if y + fh > SIZE:
                raise SystemExit(f"{boss}: head faces don't fit a {SIZE}px texture")
            out.paste(src.crop((fx, fy, fx + fw, fy + fh)), (x, y))
            k = 16 / SIZE
            el["faces"][name] = {"uv": [x * k, y * k, (x + fw) * k, (y + fh) * k], "texture": "#all"}
            x, shelf = x + fw, max(shelf, fh)
        elements.append(el)
    out.save(ASSETS / f"textures/block/{boss}_trophy.png")
    # block model elements must stay within -16..32: shrink a tall head (the Rootmother's thorn crown) to fit
    top = max(e["to"][1] for e in elements)
    if top > 31:
        k = 31 / top
        for e in elements:
            for key in ("from", "to"):
                e[key] = [round(8 + (e[key][0] - 8) * k, 3), round(e[key][1] * k, 3), round(8 + (e[key][2] - 8) * k, 3)]
            if "rotation" in e:
                o = e["rotation"]["origin"]
                e["rotation"]["origin"] = [round(8 + (o[0] - 8) * k, 3), round(o[1] * k, 3), round(8 + (o[2] - 8) * k, 3)]
        top = max(e["to"][1] for e in elements)
    for e in elements:
        for key in ("from", "to"):
            if not all(-16 <= v <= 32 for v in e[key]):
                raise SystemExit(f"{boss}: element {e[key]} is outside -16..32")
    hand = {
        "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.3, 0.3, 0.3]},
        "fixed": {"rotation": [0, 180, 0], "translation": [0, round(-(top / 2 - 8) * 0.5, 2), 0], "scale": [0.5, 0.5, 0.5]},
        "head": {"rotation": [0, 180, 0], "translation": [0, 8, 0], "scale": [1, 1, 1]},
        "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375, 0.375, 0.375]},
        "firstperson_righthand": {"rotation": [0, 225, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
        "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]}}
    tex = {"all": f"kingdom_core:block/{boss}_trophy", "particle": f"kingdom_core:block/{boss}_trophy"}
    model = {
        "_comment": "Made by tools/enemies/boss_trophy.py from the boss's own model and texture.",
        "parent": "minecraft:block/block", "render_type": "minecraft:cutout", "textures": tex,
        "elements": elements, "display": hand}
    (ASSETS / f"models/block/{boss}_trophy.json").write_text(json.dumps(model, indent=1) + "\n")

    # The icon in a slot, like the Twilight Forest trophies: the head turned 45 degrees in front of a gold ring.
    # The ring is a sheet behind the head, turned to face the screen (the slot view turns the model by 225 degrees).
    # the hat may poke a little past the ring, as the Twilight Forest heads do; a wide, flat head is sized by its width
    wide = max(max(e["to"][0] for e in elements) - min(e["from"][0] for e in elements),
               0.75 * (max(e["to"][2] for e in elements) - min(e["from"][2] for e in elements)))  # a long snout, seen at 45 degrees
    s = round(min(17 / top, 10 / wide), 3)
    r = round(7.75 / s, 2)
    mid_y = round(top / 2, 2)
    ring = {"from": [8 - r, mid_y - r, 17], "to": [8 + r, mid_y + r, 17.02], "shade": False,
            "rotation": {"origin": [8, 8, 8], "axis": "y", "angle": -45},
            "faces": {"north": {"uv": [0, 0, 16, 16], "texture": "#ring"}, "south": {"uv": [16, 0, 0, 16], "texture": "#ring"}}}
    icon = {
        "_comment": "Made by tools/enemies/boss_trophy.py: the slot icon (head in front of a gold ring).",
        "parent": "minecraft:block/block", "render_type": "minecraft:cutout", "gui_light": "front",
        "textures": dict(tex, ring="kingdom_core:item/trophy_ring"),
        "elements": [ring] + elements,
        "display": {"gui": {"rotation": [0, 225, 0], "translation": [0, round(-(mid_y - 8) * s, 2), 0], "scale": [s, s, s]}}}
    (ASSETS / f"models/item/{boss}_trophy_icon.json").write_text(json.dumps(icon, indent=1) + "\n")
    # gui_light is read from this top model: "front" lights the ring and head fully, like a flat item icon
    item = {"loader": "neoforge:separate_transforms", "gui_light": "front",
            "base": {"parent": f"kingdom_core:block/{boss}_trophy"},
            "perspectives": {"gui": {"parent": f"kingdom_core:item/{boss}_trophy_icon"}}}
    (ASSETS / f"models/item/{boss}_trophy.json").write_text(json.dumps(item, indent=2) + "\n")
    turns = {"north": 0, "east": 90, "south": 180, "west": 270}
    state = {"variants": {f"facing={f}": ({"model": f"kingdom_core:block/{boss}_trophy", "y": t} if t else {"model": f"kingdom_core:block/{boss}_trophy"})
                          for f, t in turns.items()}}
    (ASSETS / f"blockstates/{boss}_trophy.json").write_text(json.dumps(state, indent=2) + "\n")
    print(f"{boss}: {len(elements)} cubes, {top} px tall, icon scale {s}")


def ring():
    """The gold ring behind every trophy icon (textures/item/trophy_ring.png), in the crest art's golds."""
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    # bright golds, close to the Twilight Forest trophy rings it sits beside
    edge, gold, light, dark = (120, 80, 10, 255), (255, 216, 48, 255), (255, 244, 150, 255), (236, 170, 24, 255)
    for y in range(16):
        for x in range(16):
            d = ((x - 7.5) ** 2 + (y - 7.5) ** 2) ** 0.5
            if 3.9 <= d <= 8.1:
                c = edge if d > 7.4 or d < 4.5 else light if (x + y) < 12 else dark if (x + y) > 19 else gold
                im.putpixel((x, y), c)
    im.save(ASSETS / "textures/item/trophy_ring.png")


ring()
for boss, (bone, neck, mid) in BOSSES.items():
    build(boss, bone, neck, mid)
