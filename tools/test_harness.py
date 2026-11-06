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
            config = game / "config/mineassault-systems.toml"
            config.parent.mkdir()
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
            config = game / "config/mineassault-systems.toml"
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


if __name__ == "__main__":
    unittest.main()
