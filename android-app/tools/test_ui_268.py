import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[1] / "app/src/main"
RES = APP / "res"
JAVA = APP / "java/com/zagruzchik/app"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class Ui268AuditTest(unittest.TestCase):
    def test_library_tabs_no_horizontal_clipping(self):
        src = (JAVA / "LibraryPage.kt").read_text(encoding="utf-8")
        start = src.index("private fun buildTabs()")
        end = src.index("private fun actionLine(", start)
        block = src[start:end]
        self.assertNotIn("HorizontalScrollView", block)
        self.assertIn("chunked(3)", block)

    def test_borderless_mini_player_and_bottom_dock(self):
        mini_bg = (RES / "drawable/bg_mini_player.xml").read_text(encoding="utf-8")
        self.assertNotIn("<stroke", mini_bg)

        main_xml = ET.parse(RES / "layout/activity_main.xml").getroot()
        dock = main_xml.find(f".//*[@{ANDROID}id='@+id/bottomDock']")
        self.assertIsNotNone(dock)
        self.assertEqual(dock.get(ANDROID + "background"), "@drawable/bg_bottom_dock")
        self.assertIsNotNone(dock.find(".//com.zagruzchik.app.PillNav"))
        self.assertIsNotNone(dock.find(f".//*[@{ANDROID}id='@+id/miniPlayer']"))

        aura_views = (JAVA / "AuraViews.kt").read_text(encoding="utf-8")
        self.assertNotIn("hairlinePaint", aura_views)
        fill_start = aura_views.index("class AuraMiniFillView")
        fill_block = aura_views[fill_start:]
        self.assertIn("if (scrubbing)", fill_block)

    def test_now_playing_uses_single_seamless_background(self):
        for fname in ("activity_now_playing_wave.xml", "activity_now_playing.xml"):
            root = ET.parse(RES / "layout" / fname).getroot()
            bg = root.find(f".//*[@{ANDROID}id='@+id/npBackground']")
            aura = root.find(f".//*[@{ANDROID}id='@+id/npAura']")
            box = root.find(f".//*[@{ANDROID}id='@+id/npCoverBox']")
            self.assertEqual(bg.get(ANDROID + "visibility"), "gone", fname)
            self.assertEqual(aura.get(ANDROID + "visibility"), "invisible", fname)
            self.assertEqual(box.get(ANDROID + "minHeight"), "240dp", fname)

    def test_taste_map_and_releases_use_unified_design_system(self):
        taste = (JAVA / "TasteMapSheet.kt").read_text(encoding="utf-8")
        self.assertNotIn("0xFF7DD3FC", taste)
        self.assertNotIn("Ui.TEXT", taste)
        self.assertNotIn("Ui.MUTED", taste)
        self.assertNotIn("Сбросить вкус", taste)
        self.assertNotIn("Сбросить алгоритм", taste)

        radar = (JAVA / "ReleaseRadar.kt").read_text(encoding="utf-8")
        self.assertIn("AuraDesign.coverTone", radar)
        self.assertIn("немного артистов", radar)

    def test_settings_and_download_cleanup(self):
        dl = (RES / "layout/page_download.xml").read_text(encoding="utf-8")
        self.assertNotIn("Быстрее — через «Поделиться»", dl)
        self.assertNotIn("#E879F9", dl)

        settings = ET.parse(RES / "layout/page_settings.xml").getroot()
        self.assertNotEqual(settings.get(ANDROID + "fitsSystemWindows"), "true")
        cards = [el for el in settings.iter() if el.tag.endswith("MaterialCardView")]
        self.assertEqual(len(cards), 3)
        for card in cards:
            self.assertEqual(card.get("{http://schemas.android.com/apk/res-auto}cardCornerRadius"), "22dp")
