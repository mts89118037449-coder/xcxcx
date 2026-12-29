import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "app/src/main"
JAVA = APP / "java/com/zagruzchik/app"


class GoalPhaseBAuditTest(unittest.TestCase):
    def test_stage3_fsm_fgs_and_playback_fixes(self):
        fsm = (JAVA / "PlaybackFsm.kt").read_text(encoding="utf-8")
        self.assertIn("object PlaybackFsm", fsm)
        self.assertIn("fun decideOnEnded", fsm)

        playback = (JAVA / "Playback.kt").read_text(encoding="utf-8")
        self.assertIn("PlaybackFsm.decideOnEnded", playback)
        self.assertIn("resetCrossfadeVolume(", playback)
        self.assertNotIn("private fun viaPreview(", playback)
        self.assertNotIn("private fun previewThenFull(", playback)
        idx = playback.index("c.seekToPreviousMediaItem()")
        self.assertIn("c.play()", playback[idx:idx + 120])

        svc = (JAVA / "PlaybackService.kt").read_text(encoding="utf-8")
        self.assertIn("object ForegroundPlaybackPolicy", svc)
        self.assertIn("ForegroundPlaybackPolicy.shouldKeepForeground", svc)

        focus = (JAVA / "AudioFocusGuard.kt").read_text(encoding="utf-8")
        self.assertIn("fun isBlockingAudioUsage", focus)

    def test_stage4_rational_resampler_and_10band_eq(self):
        resampler = (JAVA / "LavaResampler.kt").read_text(encoding="utf-8")
        self.assertIn("table48to441", resampler)
        self.assertIn("table441to48", resampler)
        self.assertIn("fun reflectIndex", resampler)

        fx = (JAVA / "AudioFx.kt").read_text(encoding="utf-8")
        self.assertIn("val FREQS_10", fx)
        self.assertIn("fun bandMode10", fx)
        self.assertIn("fun resampleGains", fx)

        dsp = (JAVA / "DspEqProcessor.kt").read_text(encoding="utf-8")
        self.assertIn("FREQS_10", dsp)
        self.assertIn("PEAKING_Q_10", dsp)

        eq_act = (JAVA / "EqualizerActivity.kt").read_text(encoding="utf-8")
        self.assertIn("10 полос", eq_act)
        self.assertIn("HorizontalScrollView", eq_act)
        self.assertIn("AudioFx.setBandMode10", eq_act)

        auto_eq = (JAVA / "AutoEqImport.kt").read_text(encoding="utf-8")
        self.assertIn("fun parse10", auto_eq)
