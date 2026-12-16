import unittest
from measure_flow import frames, starts, summary


class Measurements(unittest.TestCase):
    def test_percentiles(self):
        self.assertEqual(summary(range(101))["p95_ms"], 95)
        self.assertEqual(summary([]), {"count": 0})

    def test_multiple_windows(self):
        raw = """---PROFILEDATA---
Flags,IntendedVsync,FrameCompleted,FrameDeadline,
0,1,15000001,16000001,
1,1,90000001,16000001,
---PROFILEDATA---
---PROFILEDATA---
Flags,IntendedVsync,FrameCompleted,
0,1,18000001,
0,1,9223372036854775807,
---PROFILEDATA---"""
        self.assertEqual(frames(raw, 60)["late_percent"], 50)
        self.assertIsNone(frames("", 60)["late_percent"])

    def test_ignore_other_preferences(self):
        raw = '<map><string name="true-false">23,42</string><string name="other">0</string></map>'
        self.assertEqual(starts(raw), {"vpn_resolve":summary([23,42])})

    def test_release_detects_restart_and_does_not_read_preferences(self):
        import measure_flow
        from unittest.mock import patch
        with patch("sys.argv", ["measure_flow", "--variant", "release", "--hz", "120"]), \
             patch("measure_flow.time.sleep"), patch("builtins.print"), \
             patch("measure_flow.subprocess.check_output", side_effect=["11", "", "12", "Phone", "37"]) as adb:
            with self.assertRaises(SystemExit) as exit_result:
                measure_flow.main()
            self.assertEqual(exit_result.exception.code, 1)
            self.assertFalse(any("run-as" in call.args[0] for call in adb.call_args_list))
