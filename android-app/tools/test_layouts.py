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

    def test_no_unbounded_font_in_resources(self):
        for path in RES.glob("values*/*.xml"):
            text = path.read_text(encoding="utf-8")
            with self.subTest(file=str(path.relative_to(RES))):
                self.assertNotIn("@font/unbounded", text)

    def test_no_low_contrast_grays_in_layouts(self):
        for path in RES.glob("layout*/*.xml"):
            text = path.read_text(encoding="utf-8").upper()
            with self.subTest(file=path.name):
                self.assertNotIn("#9895A8", text)
                self.assertNotIn("#6E6A80", text)

    def test_release_center_not_clipped(self):
        tree = ET.parse(RES / "layout/page_music.xml")
        btn = tree.find(f".//*[@{ANDROID}id='@+id/releaseCenter']")
        self.assertIsNotNone(btn)
        self.assertIsNone(btn.get(ANDROID + "layout_marginStart"))

    def test_m3_on_surface_aaa_contrast(self):
        def luminance(rgb):
            def linear(v):
                c = v / 255.0
                return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
            return sum(linear(c) * w for c, w in zip(rgb, (0.2126, 0.7152, 0.0722)))

        colors = ET.parse(RES / "values/colors_m3.xml")
        bg = bytes.fromhex(colors.find("color[@name='m3_background']").text[1:])
        fg = bytes.fromhex(colors.find("color[@name='m3_onSurface']").text[1:])
        bg_l, fg_l = luminance(bg), luminance(fg)
        ratio = (max(fg_l, bg_l) + 0.05) / (min(fg_l, bg_l) + 0.05)
        self.assertEqual(bg, bytes.fromhex("07060F"))
        self.assertGreaterEqual(ratio, 7.0)

    def test_min_height_48dp_on_download_and_jobs_buttons(self):
        for fname in ("page_download.xml", "page_jobs.xml"):
            tree = ET.parse(RES / "layout" / fname)
            for node in tree.iter():
                if not node.tag.endswith("Button"):
                    continue
                mh = node.get(ANDROID + "minHeight")
                lh = node.get(ANDROID + "layout_height")
                with self.subTest(file=fname, btn=node.get(ANDROID + "id")):
                    if mh and mh.endswith("dp"):
                        self.assertGreaterEqual(float(mh[:-2]), 48)
                    elif lh and lh.endswith("dp"):
                        self.assertGreaterEqual(float(lh[:-2]), 48)

    def test_no_legacy_list_selector_background(self):
        java_root = RES.parents[0] / "java"
        for path in java_root.rglob("*.kt"):
            text = path.read_text(encoding="utf-8")
            with self.subTest(file=path.name):
                self.assertNotIn("list_selector_background", text)

    def test_home_is_borderless_and_wakelock_present(self):
        manifest = (RES.parents[0] / "AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertIn("android.permission.WAKE_LOCK", manifest)

        home_views = (RES.parents[0] / "java/com/zagruzchik/app/HomeViews.kt").read_text(encoding="utf-8")
        pill_start = home_views.index("private fun buildCompactQuickPill")
        pill_block = home_views[pill_start:pill_start + 800]
        self.assertIn("AuraDesign.rowRipple", pill_block)
        self.assertNotIn("SURFACE_GLASS", pill_block)

        main_act = (RES.parents[0] / "java/com/zagruzchik/app/MainActivity.kt").read_text(encoding="utf-8")
        mix_start = main_act.index('sectionHeader("Подборки дня"')
        mix_block = main_act[mix_start:mix_start + 600]
        self.assertNotIn("AuraDesign.groupContainer", mix_block)
        self.assertNotIn("AuraDesign.divider", mix_block)
