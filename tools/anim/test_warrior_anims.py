"""Run from the mod root with python -B tools/anim/test_warrior_anims.py."""
import hashlib
import json
import math
import unittest
from pathlib import Path

import make_warrior_anims as warrior
import rig

ROOT = Path("src/main/resources")
ASSETS = ROOT/"assets/kingdom_core/player_animations"


class WarriorTests(unittest.TestCase):
    def test_coverage(self):
        data = json.loads((ROOT/"data/kingdom_core/kingdom_classes/warrior.json").read_text())
        self.assertEqual(set(warrior.SKILLS), {s["id"] for s in data["skills"] if s["type"] == "active"})
        for skill in warrior.SKILLS:
            self.assertEqual(json.loads((ASSETS/f"warrior_{skill}.json").read_text()),warrior.to_json(skill))

    def test_charge(self):
        # Freeze the dash, plant, and recovery from 0bccfed1, including every item key.
        clip = warrior.to_json("charge")["emote"]
        self.assertEqual((clip["beginTick"],clip["endTick"],clip["stopTick"]),(0,21,27))
        tail = [k for k in clip["moves"] if k["tick"]>=3]
        digest = hashlib.sha256(json.dumps(tail,sort_keys=True).encode()).hexdigest()
        self.assertEqual(digest,"cd47ef76698fc60be7292c2cc35a92d039d91331832f89e6d423a25acf787704")

    def test_balance_and_handoff(self):
        for skill in warrior.SKILLS[1:]:
            clip = warrior.to_json(skill)["emote"]
            tracks = rig.tracks_of(clip)
            last = None
            for q in range(clip["stopTick"]*4+1):
                pose = rig.sample_emote(clip,q/4,tracks)
                foot = rig.foot_low(pose,pose["body"])
                self.assertTrue(-.04 < foot < .14,(skill,q/4,foot))
                for bone,axes in pose.items():
                    for axis,value in axes.items():
                        self.assertTrue(math.isfinite(value))
                        if last and axis in ("pitch","roll","yaw"):
                            self.assertLess(abs(value-last[bone][axis]),.37,(skill,q/4,bone,axis))
                        if q==clip["stopTick"]*4:
                            self.assertAlmostEqual(value,rig.default(bone,axis))
                last = pose

    def test_spin(self):
        clip = warrior.to_json("whirlwind")["emote"]
        yaw = [m["body"]["yaw"] for m in clip["moves"] if "body" in m]
        self.assertAlmostEqual(yaw[-1],0)
        for i in range(5):
            self.assertAlmostEqual(yaw[i*10+10]-yaw[i*10],math.tau,places=3)


if __name__ == "__main__":
    unittest.main()
