import unittest
from subprocess import CompletedProcess
from unittest.mock import patch

import catalog_smoke


class CatalogChecks(unittest.TestCase):
    def response(self, catalog, raw):
        with patch("catalog_smoke.subprocess.run", return_value=CompletedProcess([], 0, raw)):
            return catalog_smoke.check(catalog)

    def test_no_false_positive_on_challenge(self):
        report = self.response("Bandcamp", b"<title>Client Challenge</title>\n200")
        self.assertEqual(report["error"], "client-challenge")
        self.assertNotIn("rows", report)

    def test_busy_is_not_empty(self):
        report = self.response("Wikimedia Commons", b'{"error":{"code":"busy"}}\n200')
        self.assertEqual(report["error"], "busy")

    def test_no_false_positive_on_rate_limit(self):
        self.assertNotIn("rows", self.response("Audius", b'{"data":[1]}\n429'))

    def test_only_episodes_with_audio(self):
        report = self.response("KEXP", b'{"results":[{},{"episodeUrl":"url"}]}\n200')
        self.assertEqual(report["rows"], 1)
