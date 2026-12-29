import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[1] / "app/src/main"
RES = APP / "res"
JAVA = APP / "java/com/zagruzchik/app"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class GoalPhaseAAuditTest(unittest.TestCase):
    def test_single_stage_player_host_and_shared_aurora_camera(self):
        main_xml = ET.parse(RES / "layout/activity_main.xml").getroot()
        stage_host = main_xml.find(f".//*[@{ANDROID}id='@+id/playerStageHost']")
        self.assertIsNotNone(stage_host)
        self.assertEqual(stage_host.get(ANDROID + "visibility"), "gone")
        content_col = main_xml.find(f".//*[@{ANDROID}id='@+id/mainContentColumn']")
        self.assertIsNotNone(content_col)

        main_kt = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("PlayerStageController", main_kt)
        self.assertIn("openPlayerStage", main_kt)
        self.assertIn("closePlayerStage", main_kt)
        self.assertIn("homeStructureStamp", main_kt)
        self.assertIn("refreshHomeInPlace", main_kt)

        aurora = (JAVA / "CosmicAuroraHeaderView.kt").read_text(encoding="utf-8")
        self.assertIn("fun setPlayerProgress", aurora)
        self.assertIn("fun setLivePaletteBlend", aurora)
        self.assertIn("object CameraFlowMath", aurora)
        self.assertIn("object HomeStructureStamp", aurora)

        stage = (JAVA / "PlayerStageController.kt").read_text(encoding="utf-8")
        self.assertIn("onSwipePalette", stage)
        self.assertIn("setLivePaletteBlend", stage)
        self.assertIn("updateCurrentArtworkIfMissing", stage)

    def test_hardcoded_purples_removed_from_stage2_ui_files(self):
        forbidden = ("7C3AED", "8B5CF6", "E879F9", "C026D3")
        targets = [
            JAVA / "QrSync.kt",
            JAVA / "MusicRecognizer.kt",
            JAVA / "RingtoneMaker.kt",
            JAVA / "AuraJam.kt",
            JAVA / "AuraAlarm.kt",
            JAVA / "CustomStations.kt",
            JAVA / "StorageCleaner.kt",
            JAVA / "DuplicateCleaner.kt",
            JAVA / "TagEditor.kt",
            JAVA / "TrackActions.kt",
            JAVA / "LibraryPage.kt",
            RES / "drawable/bg_tile_aura.xml",
            RES / "layout/page_download.xml",
        ]
        for path in targets:
            text = path.read_text(encoding="utf-8")
            for hx in forbidden:
                self.assertNotIn(hx, text, f"Found hardcoded #{hx} in {path.name}")

    def test_covers_and_toast_cleanup_in_stage2_files(self):
        for name in ("TrackActions.kt", "SongShareSheet.kt", "ReleaseRadar.kt"):
            src = (JAVA / name).read_text(encoding="utf-8")
            self.assertNotIn("Images.into(", src, f"Unexpected Images.into( in {name}")
            self.assertIn("Images.intoTrack(", src, f"Missing Images.intoTrack( in {name}")

        images = (JAVA / "Images.kt").read_text(encoding="utf-8")
        self.assertIn("fun loadLocalEmbeddedCover", images)
        self.assertIn("loadLocalEmbeddedCover(", images)
        rows = (JAVA / "Rows.kt").read_text(encoding="utf-8")
        self.assertIn("localUri = local?.uri", rows)

        vk = (JAVA / "VkLoginActivity.kt").read_text(encoding="utf-8")
        self.assertNotIn("Toast.makeText", vk)
        self.assertIn("auraSnack(", vk)
