import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[1] / "app/src/main"
JAVA = APP / "java/com/zagruzchik/app"
RES = APP / "res"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class GoalPhaseCAuditTest(unittest.TestCase):
    def test_stage5_executors_lazy_startup_dns_cache_lfu_and_recyclerview(self):
        execs = (JAVA / "AppExecutors.kt").read_text(encoding="utf-8")
        for pool in ("val io:", "val network:", "val compute:", "val scheduled:"):
            self.assertIn(pool, execs)

        for name in ("Cast.kt", "Diagnostics.kt", "Downloader.kt", "HeadCache.kt", "Lyrics.kt", "MusicSearch.kt"):
            src = (JAVA / name).read_text(encoding="utf-8")
            self.assertNotIn("newCachedThreadPool()", src, f"Leftover newCachedThreadPool in {name}")
            self.assertIn("AppExecutors.network", src, f"Missing AppExecutors.network in {name}")

        app_kt = (JAVA / "App.kt").read_text(encoding="utf-8")
        self.assertIn("History.initAsync", app_kt)
        self.assertIn("Taste.initAsync", app_kt)
        self.assertIn("fun ensureEngineStarted", app_kt)
        self.assertIn("StrictMode.setThreadPolicy", app_kt)
        self.assertNotIn("penaltyDeath", app_kt)

        http_kt = (JAVA / "Http.kt").read_text(encoding="utf-8")
        self.assertIn("class CachingDns", http_kt)
        self.assertIn("Protocol.HTTP_2", http_kt)

        mc_kt = (JAVA / "MediaCache.kt").read_text(encoding="utf-8")
        self.assertIn("object CacheEvictionPolicy", mc_kt)
        self.assertIn("evictionScore(", mc_kt)

        eq_kt = (JAVA / "EqualizerActivity.kt").read_text(encoding="utf-8")
        self.assertIn("curvePath", eq_kt)
        self.assertIn("areaPath", eq_kt)
        self.assertIn("cachedShaderW", eq_kt)

        lib_xml = ET.parse(RES / "layout/page_library.xml").getroot()
        rv = lib_xml.find(f".//*[@{ANDROID}id='@+id/libRecycler']")
        self.assertIsNotNone(rv)
        self.assertTrue((JAVA / "TrackListAdapter.kt").is_file())
        lib_kt = (JAVA / "LibraryPage.kt").read_text(encoding="utf-8")
        self.assertIn("TrackListAdapter", lib_kt)

    def test_stage6_smart_algorithms_and_no_reset_buttons(self):
        reco = (JAVA / "RecoAdapt.kt").read_text(encoding="utf-8")
        self.assertIn("enum class TimeSlot", reco)
        self.assertIn("fun ucbScore", reco)

        session = (JAVA / "AuraSession.kt").read_text(encoding="utf-8")
        self.assertIn("object FlowSequencer", session)
        self.assertIn("FlowSequencer.transitionBonus", session)

        taste = (JAVA / "Taste.kt").read_text(encoding="utf-8")
        self.assertIn("object CoListeningGraph", taste)
        self.assertIn("fatigueFactor", taste)

        vpn_mem = (JAVA / "VpnSourceMemory.kt").read_text(encoding="utf-8")
        self.assertIn("object AdaptiveSourceRouter", vpn_mem)

        head = (JAVA / "HeadCache.kt").read_text(encoding="utf-8")
        self.assertIn("object PredictiveCachePolicy", head)

        sr = (JAVA / "SoundRestore.kt").read_text(encoding="utf-8")
        self.assertIn("isLossless: Boolean = false", sr)

        # Правило проекта: кнопок сброса алгоритма/рекомендаций нет нигде в UI.
        for kt in JAVA.glob("*.kt"):
            text = kt.read_text(encoding="utf-8").lower()
            self.assertNotIn("сбросить алгоритм", text, kt.name)
            self.assertNotIn("сбросить рекомендации", text, kt.name)
