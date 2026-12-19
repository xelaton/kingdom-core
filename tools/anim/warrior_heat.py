"""Build the original Warrior masks using uv run --with pillow python tools/anim/warrior_heat.py."""
import math
import random
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

rand = random.Random(810)
atlas = Image.new("L",(512,256))


def mask(index):
    img = Image.new("L",(128,128))
    draw = ImageDraw.Draw(img)
    for y in range(128):
        for x in range(128):
            u,v = (x-63.5)/63.5,(y-63.5)/63.5
            if index == 0:  # sharp line with penumbra
                a = max(0,1-abs(v))**2
            elif index == 1:  # striated molten steel
                q = v+.05*math.sin(u*math.pi*3)+.03*math.cos(5*math.pi*u)
                a = max(0,1-abs(q))**1.4*(.83+.17*math.cos(30*q+2*math.sin(math.pi*u)))
            elif index == 2:  # hot center
                a = max(0,1-math.hypot(u,v))**2.4
            elif index == 3:  # anamorphic spark
                a = max(0,1-abs(v)*1.8-abs(u)**.38,1-abs(u)-abs(v)**.45)
            else:
                break
            img.putpixel((x,y),int(255*min(1,a)))
    if index == 4:  # split flame with a hooked tip
        draw.polygon([(55,122),(23,76),(44,89),(31,34),(55,67),(83,5),(72,73),
                      (103,44),(91,97),(67,122),(78,88),(61,99),(54,75)],228)
        draw.polygon([(59,118),(57,90),(66,105),(72,97),(65,121)],255)
        img = img.filter(ImageFilter.GaussianBlur(1.3))
    if index == 5:  # jagged basalt shard
        draw.polygon([(8,103),(27,53),(83,7),(108,41),(85,117),(45,123)],142)
        draw.polygon([(8,103),(27,53),(83,7),(62,69),(45,123)],238)
        draw.line([(10,103),(28,53),(83,7),(108,41)],255,width=4)
        draw.line([(84,29),(71,70),(83,79),(63,107)],52,width=3)
    if index == 6:
        for _ in range(62):
            x,y=rand.gauss(64,19),rand.gauss(68,14)
            r=rand.uniform(7,19)
            draw.ellipse((x-r,y-r,x+r,y+r),rand.randrange(62,145))
        img=img.filter(ImageFilter.GaussianBlur(5))
    if index == 7:  # three fangs of the shout
        for i in (-1,0,1):
            x=64+34*i
            draw.polygon([(x-14,22),(x+4,4),(x+12,35),(x-3,120-abs(i)*32),(x-4,42)],246)
            draw.line([(x+16,33),(x+5,72)],172,width=2)
    atlas.paste(img,((index%4)*128,(index//4)*128))


for tile in range(8):
    mask(tile)
rgba=Image.new("RGBA",atlas.size,"white")
rgba.putalpha(atlas)
out=Path("src/main/resources/assets/kingdom_core/textures/fx/warrior_heat.png")
out.parent.mkdir(parents=True,exist_ok=True)
rgba.save(out)
