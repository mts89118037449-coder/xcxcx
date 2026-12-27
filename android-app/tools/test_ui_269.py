import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[1] / "app/src/main"
RES = APP / "res"
JAVA = APP / "java/com/zagruzchik/app"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class Ui269AuditTest(unittest.TestCase):
    def test_cover_style_not_hardcoded_to_cd_and_player_defaults_to_wave(self):
        cover_style = (JAVA / "CoverStyleView.kt").read_text(encoding="utf-8")
        self.assertNotIn("fun current(ctx: Context): CoverStyle = CD", cover_style)
        self.assertIn("return fromKey(saved)", cover_style)

        settings = (JAVA / "Settings.kt").read_text(encoding="utf-8")
        self.assertIn("getOrDefault(PlayerStyle.WAVE)", settings)

    def test_ring_progress_has_no_radial_dashes(self):
        aura_views = (JAVA / "AuraViews.kt").read_text(encoding="utf-8")
        start = aura_views.index("class RingProgressView")
        end = aura_views.index("class WaveSeekView", start)
        block = aura_views[start:end]
        self.assertNotIn("wavePaint", block)
        self.assertNotIn("canvas.drawLine", block)

    def test_now_playing_has_carousel_no_segments_and_queue_button(self):
        np = (JAVA / "NowPlayingActivity.kt").read_text(encoding="utf-8")
        self.assertNotIn("installPlayerSegments", np)
        self.assertIn("CoverCarouselView", np)
        self.assertIn("npQueue", np)

        top_bar = ET.parse(RES / "layout/np_top_bar.xml").getroot()
        q_btn = top_bar.find(f".//*[@{ANDROID}id='@+id/npQueue']")
        self.assertIsNotNone(q_btn)
        self.assertEqual(q_btn.get(ANDROID + "layout_width"), "@dimen/player_control_size")
        self.assertEqual(q_btn.get(ANDROID + "layout_height"), "@dimen/player_control_size")
        self.assertTrue(q_btn.get(ANDROID + "contentDescription"))

        ring_xml = ET.parse(RES / "layout/activity_now_playing.xml").getroot()
        hole = ring_xml.find(f".//*[@{ANDROID}id='@+id/npDiscHole']")
        self.assertIsNotNone(hole)
        self.assertEqual(hole.get(ANDROID + "visibility"), "gone")

    def test_now_playing_translucent_overlay_theme_and_no_orientation_lock(self):
        styles = ET.parse(RES / "values/styles.xml").getroot()
        overlay = styles.find("./style[@name='PlayerOverlayTheme']")
        self.assertIsNotNone(overlay)
        items = {el.get("name"): (el.text or "").strip() for el in overlay.findall("item")}
        self.assertEqual(items.get("android:windowIsTranslucent"), "true")
        self.assertEqual(items.get("android:windowBackground"), "@android:color/transparent")

        manifest = ET.parse(APP / "AndroidManifest.xml").getroot()
        np_act = manifest.find(f".//activity[@{ANDROID}name='.NowPlayingActivity']")
        self.assertIsNotNone(np_act)
        self.assertEqual(np_act.get(ANDROID + "theme"), "@style/PlayerOverlayTheme")
        self.assertIsNone(np_act.get(ANDROID + "screenOrientation"))

    def test_mosaic_covers_adaptive_rows_and_mini_swipe_up(self):
        rows = (JAVA / "Rows.kt").read_text(encoding="utf-8")
        self.assertNotIn("0x287C3AED", rows)
        self.assertIn("AuraDesign.accent(act)", rows)

        home = (JAVA / "HomeViews.kt").read_text(encoding="utf-8")
        self.assertIn("intoMosaic", home)

        lib = (JAVA / "LibraryPage.kt").read_text(encoding="utf-8")
        self.assertIn("intoMosaic", lib)
        self.assertIn("resolveArtistPhoto", lib)

        mini = (JAVA / "MiniBar.kt").read_text(encoding="utf-8")
        self.assertIn("onSwipeUp", mini)
        main = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("onSwipeUp = { MiniBar.openPlayer", main)
