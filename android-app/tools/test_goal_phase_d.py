import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "app/src/main"
JAVA = APP / "java/com/zagruzchik/app"


class GoalPhaseDAuditTest(unittest.TestCase):
    def test_stage8_secure_store_and_manifest_backup_disabled(self):
        settings = (JAVA / "Settings.kt").read_text(encoding="utf-8")
        for key in ("europeanaApiKey", "pixabayApiKey", "audiomackKey", "mirloKey", "subsonicPass"):
            self.assertIn(f'SecureStore.get(ctx, "app", "{key}")', settings)
            self.assertIn(f'SecureStore.put(ctx, "app", "{key}"', settings)
            self.assertNotIn(f'putString("{key}"', settings)

        manifest = (APP / "AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertIn('android:allowBackup="false"', manifest)

    def test_stage7_monoliths_decomposed_and_dead_banner_removed(self):
        expected_modules = (
            "AuraDay.kt",
            "AuroraCompanionViews.kt",
            "AuroraShaderSource.kt",
            "MusicCatalogSearch.kt",
            "StreamScoring.kt",
            "PlaybackQueuePolicy.kt",
            "MainSettingsController.kt",
        )
        for name in expected_modules:
            self.assertTrue((JAVA / name).is_file(), f"Missing extracted module {name}")

        home_views = (JAVA / "HomeViews.kt").read_text(encoding="utf-8")
        self.assertNotIn("AuraRingBannerView", home_views)

        budgets = {
            "HomeViews.kt": 1400,
            "CosmicAuroraHeaderView.kt": 1750,
            "MusicSearch.kt": 2100,
            "Playback.kt": 2200,
            "MainActivity.kt": 2350,
        }
        for name, limit in budgets.items():
            lines = len((JAVA / name).read_text(encoding="utf-8").splitlines())
            self.assertLess(lines, limit, f"{name} has {lines} lines (budget < {limit})")

        settings_ctrl = (JAVA / "MainSettingsController.kt").read_text(encoding="utf-8")
        self.assertNotIn("7C3AED", settings_ctrl)
