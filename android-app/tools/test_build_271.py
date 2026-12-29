import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[1] / "app/src/main"
RES = APP / "res"
JAVA = APP / "java/com/zagruzchik/app"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class Build271AuditTest(unittest.TestCase):
    def test_player_scrollview_clips_children_and_hides_empty_source_gap(self):
        for fname in ("activity_now_playing_wave.xml", "activity_now_playing.xml"):
            root = ET.parse(RES / "layout" / fname).getroot()
            content = root.find(f".//*[@{ANDROID}id='@+id/npRootContent']")
            self.assertIsNotNone(content, fname)
            self.assertEqual(content.get(ANDROID + "clipChildren"), "true", fname)
            scroll = root.find(".//ScrollView")
            self.assertIsNotNone(scroll, fname)
            self.assertEqual(scroll.get(ANDROID + "clipChildren"), "true", fname)
            self.assertEqual(scroll.get(ANDROID + "clipToPadding"), "true", fname)
            src = root.find(f".//*[@{ANDROID}id='@+id/npSource']")
            self.assertEqual(src.get(ANDROID + "visibility"), "gone", fname)

    def test_main_camera_hides_home_and_dock_without_squeezing_player(self):
        main_kt = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
        self.assertNotIn("syncPlayerStageBottomMargin", main_kt)
        self.assertIn("bottomDockView.visibility = if (p >= 0.98f) View.INVISIBLE else View.VISIBLE", main_kt)
        self.assertIn("pagesContainer.visibility = if (p >= 0.99f) View.INVISIBLE else View.VISIBLE", main_kt)
        self.assertIn("if (!isPlayerStageOpen()) ensurePlayerStage().onStageShown()", main_kt)

    def test_playback_uses_single_stage_and_probe_pool_avoids_deadlock(self):
        playback = (JAVA / "Playback.kt").read_text(encoding="utf-8")
        self.assertIn("if (ctx is MainActivity) ctx.openPlayerStage(animated = true)", playback)
        self.assertIn("PlaybackQueuePolicy.connectRetryDelayMs", playback)

        search = (JAVA / "MusicSearch.kt").read_text(encoding="utf-8")
        self.assertIn("private val probePool = AppExecutors.probe", search)
        self.assertIn("ExecutorCompletionService<Pair<Int, Int>>(probePool)", search)
        self.assertIn("ExecutorCompletionService<StreamInfo?>(probePool)", search)
        self.assertIn("base to submitProbe {", search)

    def test_settings_badges_apply_color_override_and_steady_volume_defaults(self):
        ctrl = (JAVA / "MainSettingsController.kt").read_text(encoding="utf-8")
        self.assertIn("colorOverride = badgeColor", ctrl)

        settings = (JAVA / "Settings.kt").read_text(encoding="utf-8")
        self.assertIn('getBoolean("duckOnFocus", false)', settings)
        self.assertIn('getBoolean("fx_system_effects", false)', settings)

        head = (JAVA / "HeadCache.kt").read_text(encoding="utf-8")
        init_block = head[head.index("fun init("):head.index("val count")]
        self.assertNotIn("pool.execute", init_block)
