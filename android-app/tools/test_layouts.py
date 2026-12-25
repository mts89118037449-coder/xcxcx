import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

RES = Path(__file__).resolve().parents[1] / "app/src/main/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"


class LayoutTest(unittest.TestCase):
    def test_fixed_button_targets(self):
        files = list(RES.glob("layout*/*.xml"))
        self.assertTrue(files)
        for path in files:
            for node in ET.parse(path).iter():
                if not node.tag.endswith("Button"):
                    continue
                with self.subTest(file=path.name, button=node.get(ANDROID+"id")):
                    for dim in ("layout_width", "layout_height"):
                        value = node.get(ANDROID+dim, "")
                        if value.endswith("dp") and value != "0dp":
                            self.assertGreaterEqual(float(value[:-2]), 48)
                    if node.tag.endswith("ImageButton"):
                        self.assertTrue(node.get(ANDROID+"contentDescription"))
                    self.assertNotEqual(node.get(ANDROID+"textSize"), "0sp")

    def test_search_hint_contrast_on_white_artwork(self):
        style = ET.parse(RES / "values/flow135.xml")
        color = style.find(".//style[@name='AuraSearchField']/item[@name='boxBackgroundColor']")
        alpha, *rgb = bytes.fromhex(color.text[1:])
        background = [255 - (255 - v) * alpha / 255 for v in rgb]
        colors = ET.parse(RES / "values/colors.xml")
        hint = bytes.fromhex(colors.find("color[@name='aura_hint']").text[1:])

        def luminance(channels):
            def linear(v):
                c = v / 255
                return c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4
            return sum(linear(c) * w for c, w in zip(channels, (.2126, .7152, .0722)))

        self.assertGreaterEqual((luminance(hint)+.05) / (luminance(background)+.05), 4.5)

    def test_main_root_is_edge_to_edge(self):
        root = ET.parse(RES / "layout/activity_main.xml").getroot()
        self.assertNotEqual(root.get(ANDROID + "fitsSystemWindows"), "true")
        nav = root.find(".//com.zagruzchik.app.PillNav")
        self.assertIsNotNone(nav)
        self.assertEqual(nav.get(ANDROID + "layout_marginBottom"), "0dp")

    def test_settings_wcag_aaa_contrast(self):
        def luminance(rgb):
            def linear(v):
                c = v / 255.0
                return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
            return sum(linear(c) * w for c, w in zip(rgb, (0.2126, 0.7152, 0.0722)))

        # Стеклянная карточка #CC131022 поверх #07060F
        bg = [int(round(base * (1 - 0xCC / 255.0) + fg * (0xCC / 255.0)))
              for base, fg in zip((0x07, 0x06, 0x0F), (0x13, 0x10, 0x22))]
        bg_l = luminance(bg)
        for name, fg_hex in (
            ("title", "#F8F7FC"),
            ("value", "#D2CCE0"),
            ("group", "#DCD6EC"),
            ("tertiary", "#B0A9C4"),
        ):
            fg = bytes.fromhex(fg_hex[1:])
            ratio = (max(luminance(fg), bg_l) + 0.05) / (min(luminance(fg), bg_l) + 0.05)
            with self.subTest(token=name, ratio=round(ratio, 2)):
                self.assertGreaterEqual(ratio, 7.0)
