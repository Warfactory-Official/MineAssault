"""Session restoration and cast control must preserve real players and user settings."""
import json
import math
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import ma_mcp
import warforge_stage
import warforge_camera


class HarnessTest(unittest.TestCase):
    def test_medical_proof_requires_consumption_cover_and_native_revive(self):
        from warforge_squad_check import check_medical
        soldier = {'medical_hands': True, 'medical_downed': False, 'position': [0, -60, 0],
                   'treatments': 2, 'bleeding': 0, 'blood_fraction': 1, 'shots': 8,
                   'revives': 1, 'revive_attempts': 1, 'state': 'treating-ally'}
        cases = {'arms-mobile': [{'wf_a1': soldier}, {'wf_a1': {**soldier, 'position': [3, -60, 0]}}],
                 'self-care': [{'wf_a1': soldier}],
                 'buddy-revive': [{'wf_a1': {**soldier, 'medical_downed': True, 'effective_posture': 'prone'},
                                   'wf_a2': soldier, 'wf_a4': soldier},
                                  {'wf_a1': soldier, 'wf_a2': soldier, 'wf_a4': soldier}]}
        self.assertEqual(check_medical(cases)['revives'], 1)
        for case, actor, key, value, message in (
                ('self-care', 'wf_a1', 'treatments', 0, 'consume supplies'),
                ('buddy-revive', 'wf_a1', 'effective_posture', 'stand', 'downed/prone'),
                ('buddy-revive', 'wf_a2', 'revives', 0, 'resuscitation'),
                ('buddy-revive', 'wf_a4', 'shots', 0, 'cover the treatment')):
            invalid = json.loads(json.dumps(cases))
            for frame in invalid[case]:
                frame[actor][key] = value
            with self.assertRaisesRegex(RuntimeError, message):
                check_medical(invalid)

    def test_field_proof_rejects_blind_detection_smoke_and_doorway_failures(self):
        from warforge_squad_check import check_field
        soldier = {'threats': 0, 'target': '', 'heard_shots': 0, 'reports': 0,
                   'grenade_escapes': 0, 'position': [8.5, -60, .5]}
        cases = {'rear-silent': [{'wf_a1': soldier}],
                 'rear-gunfire': [{'wf_a1': {**soldier, 'heard_shots': 1, 'target': 'enemy'}}],
                 'shared-contact': [{'wf_a2': {**soldier, 'reports': 1}}],
                 'before-smoke': [{'wf_a1': {**soldier, 'target': 'enemy'}}],
                 'smoke-screen': [{'wf_a1': soldier}],
                 'doorway': [{'wf_a1': soldier, 'wf_a2': {**soldier, 'position': [-8.5, -60, .5]}}]}
        self.assertTrue(check_field(cases)['doorway_cleared'])
        for case, actor, key, value, message in (
                ('rear-silent', 'wf_a1', 'threats', 1, 'field of view'),
                ('smoke-screen', 'wf_a1', 'target', 'enemy', 'smoke did not hide'),
                ('doorway', 'wf_a2', 'position', [0, -60, 0], 'clear the doorway')):
            invalid = json.loads(json.dumps(cases))
            invalid[case][0][actor][key] = value
            with self.assertRaisesRegex(RuntimeError, message):
                check_field(invalid)

    def test_grenade_check_requires_escape_then_resumption_and_rejects_impossible_detection(self):
        import warforge_grenades as g
        sample = {'state': 'stand', 'position': g.START, 'known_grenades': 0,
                  'grenade_escapes': 0, 'grenade_danger': []}
        self.assertFalse(g.check([sample], False)['escaped'])
        with self.assertRaisesRegex(RuntimeError, 'no meaningful escape'):
            g.check([sample], True)
        running = {**sample, 'state': 'grenade-escape', 'position': [-7, -60, .5],
                   'known_grenades': 1, 'grenade_escapes': 1}
        with self.assertRaisesRegex(RuntimeError, 'did not resume'):
            g.check([running], True)
        resumed = {**sample, 'state': 'move', 'grenade_escapes': 1}
        self.assertTrue(g.check([running, resumed], True)['escaped'])
        with self.assertRaisesRegex(RuntimeError, 'unseen, silent'):
            g.check([running], False)

    def test_peek_check_rejects_wall_stalls_and_unstuck_hops(self):
        import warforge_peek
        grounded = {"shots": 9, "lean_amount": 1, "position": [-71.5, -60, 1.7], "peek_cycles": 2}
        self.assertEqual(warforge_peek.check([grounded])["shots"], 9)
        with self.assertRaisesRegex(RuntimeError, "shots=0"):
            warforge_peek.check([{**grounded, "shots": 0}])
        with self.assertRaisesRegex(RuntimeError, "vertical drift=1"):
            warforge_peek.check([grounded, {**grounded, "position": [-71.5, -59, 1.7]}])

    def test_expanded_city_stays_inside_command_and_chunk_limits(self):
        import warforge_city
        x1, z1, x2, z2 = warforge_city.BOUNDS
        self.assertGreater((x2 - x1 + 1) * (z2 - z1 + 1), 176 * 128 * 1.8)
        self.assertLessEqual((x2 // 16 - x1 // 16 + 1) * (z2 // 16 - z1 // 16 + 1), 256)
        for command in warforge_city.City().build():
            parts = command.split()
            if parts[0] == "fill":
                a, b, c, d, e, f = map(int, parts[1:7])
                self.assertLessEqual((d - a + 1) * (e - b + 1) * (f - c + 1), warforge_city.LIMIT, command)

    def test_city_spawns_objectives_and_flank_doors_have_clearance(self):
        import warforge_city
        import warforge_battle
        boxes = []
        for command in warforge_city.City().build():
            parts = command.split()
            if parts[0] == "fill":
                boxes.append((*map(int, parts[1:7]), parts[7]))
            elif parts[0] == "setblock":
                xyz = tuple(map(int, parts[1:4]))
                boxes.append((*xyz, *xyz, parts[4]))

        def block(x, y, z):
            for x1, y1, z1, x2, y2, z2, name in reversed(boxes):
                if x1 <= x <= x2 and y1 <= y <= y2 and z1 <= z <= z2:
                    return name
            return "air"

        scene = warforge_stage.scene(warforge_battle.SCENE)
        positions = [a["position"] for f in scene["factions"] for a in f["actors"]]
        positions += [f["spawn"][:3] for f in scene["factions"]]
        positions += [o["anchor"] for _, _, orders in warforge_battle.BEATS for o in orders if "anchor" in o]
        positions += [point for _, _, orders in warforge_battle.BEATS for o in orders for point in o.get("path", [])]
        positions += [[-24, -60, -38], [-37, -60, -32], [-16, -60, -22], [-16, -60, -8],
                      [40, -60, 24], [40, -60, 19]]
        positions += [[55, -60 + floor * 4, z] for floor in range(3) for z in (9, 19)]
        for position in positions:
            x, y, z = map(math.floor, position)
            self.assertEqual(block(x, y, z), "air", f"feet blocked: {position}")
            self.assertEqual(block(x, y + 1, z), "air", f"head blocked: {position}")
            self.assertNotEqual(block(x, y - 1, z), "air", f"no floor: {position}")

    def test_filming_disables_both_minimaps_and_restores_them(self):
        with tempfile.TemporaryDirectory() as directory:
            game = Path(directory)
            config = game / "journeymap/config/6.0"
            config.mkdir(parents=True)
            original = '// comment\n{"enabled": "true", "sizePercent": "30"}'
            for name in ("journeymap.minimap.config", "journeymap.minimap2.config"):
                (config / name).write_text(original)
            ma_mcp.enable_session(game, 25581, filming=True)
            for path in config.iterdir():
                self.assertIn('"enabled": "false"', path.read_text())
                self.assertIn('"sizePercent": "30"', path.read_text())
            ma_mcp.restore_session(game)
            for path in config.iterdir():
                self.assertEqual(path.read_text(), original)

    def test_filming_enables_replay_hud_and_drops_siege_grace_then_restores(self):
        with tempfile.TemporaryDirectory() as directory:
            game = Path(directory)
            (game / "config").mkdir()
            client = '"Show yield timers" = true\n'
            common = ('[Claims]\n\t"Citadel Minimum Y" = 63\n[Sieges]\n\t"Enable New Faction Siege Grace" = true\n'
                      '\t"Cooldown between sieges after failure" = 30\n')
            (game / "config/warforge-client.toml").write_text(client)
            (game / "config/warforge-common.toml").write_text(common)
            ma_mcp.enable_session(game, 25581, filming=True)
            self.assertIn('"Show HUD in replays" = true', (game / "config/warforge-client.toml").read_text())
            self.assertIn('"Enable New Faction Siege Grace" = false', (game / "config/warforge-common.toml").read_text())
            self.assertIn('"Citadel Minimum Y" = -64', (game / "config/warforge-common.toml").read_text())
            ma_mcp.restore_session(game)
            self.assertEqual((game / "config/warforge-client.toml").read_text(), client)
            self.assertEqual((game / "config/warforge-common.toml").read_text(), common)

    def test_pacing_rubber_band_and_release(self):
        import warforge_battle
        self.assertEqual(warforge_battle.aim_factors(0, 10, 90), {"A": 1.0, "D": 1.0})
        ahead = warforge_battle.aim_factors(6, 10, 90)
        self.assertGreater(ahead["A"], 1)
        self.assertLess(ahead["D"], 1)
        self.assertEqual(warforge_battle.aim_factors(-30, 10, 90), {"A": 0.7, "D": 2.2})
        self.assertEqual(warforge_battle.aim_factors(6, 70, 90), {"A": 1.0, "D": 1.0})

    def test_shot_ticks_come_from_the_take_log(self):
        import warforge_shots
        log = {"siege/start": 100}
        self.assertEqual(warforge_shots.ticks_for(log, "siege/start", 2.0, 1000), 140)
        self.assertEqual(warforge_shots.ticks_for(log, "siege/start", 100.0, 1000), 1000)
        with self.assertRaises(KeyError):
            warforge_shots.ticks_for(log, "S62/end", 0, 1000)

    def test_shots_end_at_the_real_outcome_when_the_siege_finishes_early(self):
        import warforge_shots
        log = {"A/flank+D/fall-back": 600, "S62/end": 800}
        self.assertEqual(warforge_shots.shot_ticks(log, ("A/flank+D/fall-back", 0),
                         ("A/frag-courtyard", 0), 900), (600, 800))
        self.assertIsNone(warforge_shots.shot_ticks(log, ("A/breach+D/upstairs", 0), ("S62/end", 0), 900))
        self.assertIsNone(warforge_shots.shot_ticks(log, ("S62/end", 0), ("S62/end", 0), 900))

    def test_diagonal_camera_points_at_target_with_eye_height(self):
        pose = warforge_camera.camera((10, 82, -5), 20, -45, 35)
        x, y, z = pose["position"]
        self.assertLess(x, 10)
        self.assertLess(z, -5)
        self.assertAlmostEqual(math.dist((x, y + 1.62, z), (10, 82, -5)), 20)
        self.assertAlmostEqual(math.degrees(math.atan2(10 - x, -5 - z)), 45)
        self.assertAlmostEqual(math.degrees(math.asin((y + 1.62 - 82) / 20)), 35)
        with self.assertRaises(ValueError):
            warforge_camera.camera((float("nan"), 0, 0), 20, -45, 35)

    def test_framing_clears_old_keys_and_covers_both_endpoints(self):
        state = {"sceneIndex": 0, "scenes": [{"keyframeTracks": [
            {"keyframeType": "FOV", "enabled": True, "keyframesByTick": {"0": {}, "40": {}}}]}]}
        response = {"content": [{"text": json.dumps(state)}]}
        with patch.object(warforge_camera, "status", return_value={"flashback": {"inReplay": True, "totalTicks": 88}}), \
             patch.object(warforge_camera, "tool", return_value=response) as rpc:
            warforge_camera.frame(25581, (0, 82, 0), 20, -45, 35, 3, 87)
        calls = [(c.args[1], c.args[2]) for c in rpc.call_args_list if len(c.args) == 3]
        self.assertEqual(calls[0], ("remove_keyframes", {"track": 0, "ticks": [0, 40]}))
        for name, args in calls:
            if name == "set_keyframes":
                self.assertEqual(set(args["keyframes"]), {"3", "87"})
                if args["type"] == "FOV":
                    self.assertEqual([key["fov"] for key in args["keyframes"].values()], [50, 50])

    def test_session_restores_existing_files_and_preserves_audio(self):
        with tempfile.TemporaryDirectory() as directory:
            game = Path(directory)
            config = game / "config/mineassault/systems.toml"
            config.parent.mkdir(parents=True)
            original = "# custom\n[systems]\nharness = false # diagnostic\nstance = true\n[other]\nharness = false\n"
            config.write_text(original)
            trigger = game / "mineassault/harness.json"
            trigger.parent.mkdir()
            trigger.write_text('{"mcp":25582}')
            ma_mcp.enable_session(game, 25581)
            self.assertTrue(ma_mcp.tomllib.loads(config.read_text())["systems"]["harness"])
            self.assertFalse(ma_mcp.tomllib.loads(config.read_text())["other"]["harness"])
            self.assertFalse(json.loads(trigger.read_text())["quiet"])
            ma_mcp.restore_session(game)
            self.assertEqual(config.read_text(), original)
            self.assertEqual(trigger.read_text(), '{"mcp":25582}')

    def test_session_does_not_clobber_later_edits(self):
        with tempfile.TemporaryDirectory() as directory:
            game = Path(directory)
            ma_mcp.enable_session(game, 25581)
            config = game / "config/mineassault/systems.toml"
            config.write_text(config.read_text() + "stance = false\n")
            edited = config.read_text()
            ma_mcp.restore_session(game)
            self.assertEqual(config.read_text(), edited)
            self.assertTrue((game / "mineassault/harness-session.json").exists())
            self.assertFalse((game / "mineassault/harness.json").exists())

    def test_cast_refuses_real_player_before_any_mutation(self):
        actors = warforge_stage.selected(warforge_stage.cast(2), "A")
        with patch.object(warforge_stage, "call", return_value=[{"name": "WF_A1", "scripted": False}]):
            with self.assertRaisesRegex(RuntimeError, "real player"):
                warforge_stage.checked_players(25581, actors)

    def test_player_lookup_uses_case_insensitive_server_names(self):
        actors = warforge_stage.selected(warforge_stage.cast(2), "WF_A1")
        with patch.object(warforge_stage, "call", return_value=[{"name": "wf_a1", "scripted": True}]):
            self.assertIn("wf_a1", warforge_stage.checked_players(25581, actors))

    def test_failed_command_is_not_successful_staging(self):
        with patch.object(warforge_stage, "call", return_value={"success": False, "messages": ["unknown player"]}):
            with self.assertRaisesRegex(RuntimeError, "unknown player"):
                warforge_stage.command(25581, "player WF_A1 stop")

    def test_two_and_four_member_casts_keep_stable_identities(self):
        small = warforge_stage.cast(2)
        full = warforge_stage.cast(4)
        self.assertEqual(len(warforge_stage.selected(small, "all")), 4)
        self.assertEqual(len(warforge_stage.selected(full, "all")), 8)
        for a, b in zip(small, full):
            self.assertEqual(a["actors"], b["actors"][:2])

    def test_upper_floors_have_rooms_with_doorways_and_open_stairwells(self):
        import warforge_city
        import warforge_interiors as wi
        plan = wi.Plan(-40, 6, -9, 23)                       # the 5-storey office block west of the camp
        rooms, walls = wi.rooms(plan)
        self.assertGreaterEqual(len(rooms), 3)
        for ua, ub, va, vb, row, wall_v in rooms:
            self.assertGreaterEqual(ub - ua + 1, 3)
            self.assertGreaterEqual(vb - va + 1, 3)
        self.assertEqual(plan.stairs_possible(), True)
        # no ceiling lamp is ever placed in a stairwell hole (it would block the flight)
        city = warforge_city.City()
        city.building(-40, 6, -9, 23, 5, street="east")
        hole_y = [wc for wc in city.cmds if wc.startswith("fill") and wc.endswith(" air")]
        self.assertTrue(hole_y)
        lamps = {tuple(map(int, c.split()[1:4])) for c in city.cmds if c.startswith("setblock") and c.endswith("sea_lantern")}
        self.assertTrue(lamps)
        for c in hole_y:
            x1, y1, z1, x2, y2, z2 = map(int, c.split()[1:7])
            if y1 == y2 and (x2 - x1 + 1) * (z2 - z1 + 1) == 8 and min(x2 - x1, z2 - z1) == 1:   # a 4 x 2 hole
                for lamp in lamps:
                    inside = x1 <= lamp[0] <= x2 and lamp[1] == y1 and z1 <= lamp[2] <= z2
                    self.assertFalse(inside, f"lamp {lamp} in stair hole {c}")

    def test_roads_cross_cleanly_and_are_marked(self):
        import warforge_city
        city = warforge_city.City()
        city.roads()
        self.assertGreaterEqual(len(city.crossings), 8)
        zebra = [c for c in city.cmds if c.endswith("white_concrete")]
        self.assertGreater(len(zebra), 40)
        self.assertEqual(warforge_city.City.segments(0, 100, [(20, 30), (60, 70)]), [(0, 19), (31, 59), (71, 100)])

    def test_every_interior_staircase_leads_up_and_rooms_are_not_sealed(self):
        """Furniture and walls must never wall off a stair, a doorway or the HQ: checked on the generated blocks."""
        import warforge_city
        import warforge_nav
        from collections import deque
        recorded = []
        original = warforge_city.City.building

        def spy(self, x1, z1, x2, z2, floors, *args, **kwargs):
            result = original(self, x1, z1, x2, z2, floors, *args, **kwargs)
            recorded.append((x1, z1, x2, z2, floors, kwargs.get("interior", True)))
            return result

        warforge_city.City.building = spy
        try:
            commands = warforge_city.City(11).build()
        finally:
            warforge_city.City.building = original
        grid = warforge_nav.Grid.from_commands(commands, warforge_city.BOUNDS, warforge_city.G)
        Y = warforge_city.Y

        def flood(start, box):
            x1, z1, x2, z2 = box
            seen, todo = {start}, deque([start])
            while todo:
                x, y, z = todo.popleft()
                for dx in (-1, 0, 1):
                    for dz in (-1, 0, 1):
                        for dy in (0, 1, -1):
                            n = (x + dx, y + dy, z + dz)
                            if (dx or dz) and n not in seen and x1 <= n[0] <= x2 and z1 <= n[2] <= z2 and grid.standable(*n) \
                                    and not (dx and dz and (dy or not (grid.standable(x + dx, y, z) and grid.standable(x, y, z + dz)))) \
                                    and not (dy == 1 and grid.kind(x, y + 2, z) != "pass") \
                                    and not (dy == -1 and grid.kind(n[0], n[1] + 2, n[2]) != "pass"):
                                seen.add(n)
                                todo.append(n)
                                break
            return seen

        checked = 0
        for x1, z1, x2, z2, floors, interior in recorded:
            if not interior or floors < 2:
                continue
            start = next((x, Y, z) for x in range((x1 + x2) // 2 - 3, (x1 + x2) // 2 + 4)
                         for z in range((z1 + z2) // 2 - 3, (z1 + z2) // 2 + 4) if grid.standable(x, Y, z))
            reached = flood(start, (x1, z1, x2, z2))
            top = Y + 4 * (floors - 1)
            self.assertIn(top, {c[1] for c in reached}, f"stairs of {(x1, z1, x2, z2)} do not reach floor {floors}")
            # at least 80% of the standable cells of each upper floor are reachable (no sealed rooms)
            for f in range(1, floors):
                y = Y + 4 * f
                cells = [(x, y, z) for x in range(x1 + 1, x2) for z in range(z1 + 1, z2) if grid.standable(x, y, z)]
                got = sum(1 for c in cells if c in reached)
                self.assertGreaterEqual(got, 0.8 * len(cells), f"floor {f} of {(x1, z1, x2, z2)}: {got}/{len(cells)} reachable")
            checked += 1
        self.assertGreaterEqual(checked, 10)
        # the HQ: from the camp to its courtyard, both upper floors and the staged positions inside
        import math
        goals = {(math.floor(x), math.floor(y), math.floor(z)) for x, y, z in
                 [(39.4, -56, 6.0), (38.5, -60, 11.5), (39.4, -52, 21.5), (45.5, -56, 7.5), (45.5, -52, 7.5)]}
        found = grid.reachable((20, Y, 11), goals)
        self.assertEqual(goals - found, set(), "HQ positions cut off from the camp")


if __name__ == "__main__":
    unittest.main()
