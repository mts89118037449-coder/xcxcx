//! Pure-Rust 1280x720 RGBA8888 software rasterizer executing `DrawCmd`.
//! Used BOTH for headless PNG / animation contact-sheet rendering (`vagon0-cli`)
//! AND as an automatic fallback on Android if EGL initialization fails.

use std::collections::HashMap;
use std::io::Cursor;

use fontdue::{Font, FontSettings};
use vagon0_core::DrawCmd;

#[derive(Clone)]
pub struct ImageRgba {
    pub w: u32,
    pub h: u32,
    pub data: Vec<u8>, // straight RGBA8888
}

impl ImageRgba {
    pub fn decode_png(bytes: &[u8]) -> Option<Self> {
        let mut dec = png::Decoder::new(Cursor::new(bytes));
        dec.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
        let mut reader = dec.read_info().ok()?;
        let mut buf = vec![0u8; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buf).ok()?;
        let raw = &buf[..info.buffer_size()];
        let (w, h) = (info.width, info.height);
        let data = match info.color_type {
            png::ColorType::Rgba => raw.to_vec(),
            png::ColorType::Rgb => {
                let mut out = Vec::with_capacity((w * h * 4) as usize);
                for ch in raw.chunks_exact(3) {
                    out.extend_from_slice(&[ch[0], ch[1], ch[2], 255]);
                }
                out
            }
            png::ColorType::GrayscaleAlpha => {
                let mut out = Vec::with_capacity((w * h * 4) as usize);
                for ch in raw.chunks_exact(2) {
                    out.extend_from_slice(&[ch[0], ch[0], ch[0], ch[1]]);
                }
                out
            }
            png::ColorType::Grayscale => {
                let mut out = Vec::with_capacity((w * h * 4) as usize);
                for &g in raw {
                    out.extend_from_slice(&[g, g, g, 255]);
                }
                out
            }
            _ => return None,
        };
        Some(Self { w, h, data })
    }

    pub fn encode_png(w: u32, h: u32, rgba: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        {
            let mut enc = png::Encoder::new(&mut out, w, h);
            enc.set_color(png::ColorType::Rgba);
            enc.set_depth(png::BitDepth::Eight);
            enc.set_compression(png::Compression::Fast);
            let mut writer = enc.write_header().expect("png header");
            writer.write_image_data(rgba).expect("png data");
        }
        out
    }
}

pub struct SoftwareRenderer {
    pub w: usize,
    pub h: usize,
    pub fb: Vec<u8>,
    pub images: HashMap<String, ImageRgba>,
    pub font_sans: Option<Font>,
    pub font_serif: Option<Font>,
    pub font_serif_bold: Option<Font>,
    clips: Vec<(i32, i32, i32, i32)>,
}

impl SoftwareRenderer {
    pub fn new(w: usize, h: usize) -> Self {
        Self {
            w,
            h,
            fb: vec![0u8; w * h * 4],
            images: HashMap::new(),
            font_sans: None,
            font_serif: None,
            font_serif_bold: None,
            clips: Vec::new(),
        }
    }

    pub fn load_font_sans(&mut self, bytes: &[u8]) {
        self.font_sans = Font::from_bytes(bytes, FontSettings::default()).ok();
    }
    pub fn load_font_serif(&mut self, bytes: &[u8]) {
        self.font_serif = Font::from_bytes(bytes, FontSettings::default()).ok();
    }
    pub fn load_font_serif_bold(&mut self, bytes: &[u8]) {
        self.font_serif_bold = Font::from_bytes(bytes, FontSettings::default()).ok();
    }

    pub fn clear(&mut self, argb: u32) {
        let a = ((argb >> 24) & 0xFF) as u8;
        let r = ((argb >> 16) & 0xFF) as u8;
        let g = ((argb >> 8) & 0xFF) as u8;
        let b = (argb & 0xFF) as u8;
        for px in self.fb.chunks_exact_mut(4) {
            px[0] = r; px[1] = g; px[2] = b; px[3] = a;
        }
    }

    fn clip(&self) -> (i32, i32, i32, i32) {
        self.clips.last().copied().unwrap_or((0, 0, self.w as i32, self.h as i32))
    }

    #[inline]
    fn blend_px(&mut self, x: i32, y: i32, r: u8, g: u8, b: u8, a: u8) {
        if a == 0 { return; }
        let (cx0, cy0, cx1, cy1) = self.clip();
        if x < cx0 || x >= cx1 || y < cy0 || y >= cy1 { return; }
        let i = (y as usize * self.w + x as usize) * 4;
        if a == 255 {
            self.fb[i] = r; self.fb[i + 1] = g; self.fb[i + 2] = b; self.fb[i + 3] = 255;
            return;
        }
        let af = a as u32;
        let ia = 255 - af;
        self.fb[i] = ((r as u32 * af + self.fb[i] as u32 * ia) / 255) as u8;
        self.fb[i + 1] = ((g as u32 * af + self.fb[i + 1] as u32 * ia) / 255) as u8;
        self.fb[i + 2] = ((b as u32 * af + self.fb[i + 2] as u32 * ia) / 255) as u8;
        self.fb[i + 3] = 255;
    }

    pub fn render_cmds(&mut self, cmds: &[DrawCmd]) {
        self.clips.clear();
        self.clear(0xFF05070A);
        for cmd in cmds {
            match cmd {
                DrawCmd::ClipPush { x, y, w, h } => {
                    let (px0, py0, px1, py1) = self.clip();
                    let nx0 = (*x as i32).max(px0);
                    let ny0 = (*y as i32).max(py0);
                    let nx1 = ((*x + *w) as i32).min(px1);
                    let ny1 = ((*y + *h) as i32).min(py1);
                    self.clips.push((nx0, ny0, nx1, ny1));
                }
                DrawCmd::ClipPop => { self.clips.pop(); }
                DrawCmd::Rect { x, y, w, h, color } => self.draw_rect(*x, *y, *w, *h, *color),
                DrawCmd::RoundRect { x, y, w, h, radius, color } => self.draw_round_rect(*x, *y, *w, *h, *radius, *color),
                DrawCmd::RoundRectStroke { x, y, w, h, radius, color, stroke } => self.draw_round_rect_stroke(*x, *y, *w, *h, *radius, *color, *stroke),
                DrawCmd::Circle { cx, cy, rx, ry, color } => self.draw_oval(*cx, *cy, *rx, *ry, *color),
                DrawCmd::Poly { pts, color } => self.draw_poly(pts, *color),
                DrawCmd::Line { x0, y0, x1, y1, color, width } => self.draw_line(*x0, *y0, *x1, *y1, *color, *width),
                DrawCmd::Image { name, x, y, w, h, flip, alpha, tint, rot_deg, piv_x, piv_y } => {
                    self.draw_image(name, *x, *y, *w, *h, *flip, *alpha, *tint, *rot_deg, *piv_x, *piv_y);
                }
                DrawCmd::Text { text, x, y, size, color, bold, center, serif } => {
                    self.draw_text(text, *x, *y, *size, *color, *bold, *center, *serif);
                }
            }
        }
    }

    fn draw_rect(&mut self, x: f32, y: f32, w: f32, h: f32, color: u32) {
        let a = ((color >> 24) & 0xFF) as u8;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;
        let (cx0, cy0, cx1, cy1) = self.clip();
        let x0 = (x.floor() as i32).max(cx0);
        let y0 = (y.floor() as i32).max(cy0);
        let x1 = ((x + w).ceil() as i32).min(cx1);
        let y1 = ((y + h).ceil() as i32).min(cy1);
        for py in y0..y1 {
            for px in x0..x1 {
                self.blend_px(px, py, r, g, b, a);
            }
        }
    }

    fn draw_round_rect(&mut self, x: f32, y: f32, w: f32, h: f32, rad: f32, color: u32) {
        let a = ((color >> 24) & 0xFF) as u8;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;
        let rad = rad.min(w * 0.5).min(h * 0.5).max(0.0);
        let (cx0, cy0, cx1, cy1) = self.clip();
        let x0 = (x.floor() as i32).max(cx0);
        let y0 = (y.floor() as i32).max(cy0);
        let x1 = ((x + w).ceil() as i32).min(cx1);
        let y1 = ((y + h).ceil() as i32).min(cy1);
        let r2 = rad * rad;
        for py in y0..y1 {
            let fy = py as f32 + 0.5;
            for px in x0..x1 {
                let fx = px as f32 + 0.5;
                let dx = if fx < x + rad { x + rad - fx } else if fx > x + w - rad { fx - (x + w - rad) } else { 0.0 };
                let dy = if fy < y + rad { y + rad - fy } else if fy > y + h - rad { fy - (y + h - rad) } else { 0.0 };
                if dx * dx + dy * dy <= r2 {
                    self.blend_px(px, py, r, g, b, a);
                }
            }
        }
    }

    fn draw_round_rect_stroke(&mut self, x: f32, y: f32, w: f32, h: f32, rad: f32, color: u32, sw: f32) {
        let a = ((color >> 24) & 0xFF) as u8;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;
        let rad = rad.min(w * 0.5).min(h * 0.5).max(0.0);
        let hs = sw.max(1.0) * 0.5;
        let (cx0, cy0, cx1, cy1) = self.clip();
        let x0 = ((x - hs).floor() as i32).max(cx0);
        let y0 = ((y - hs).floor() as i32).max(cy0);
        let x1 = ((x + w + hs).ceil() as i32).min(cx1);
        let y1 = ((y + h + hs).ceil() as i32).min(cy1);
        let hw = w * 0.5 - rad;
        let hh = h * 0.5 - rad;
        let mx = x + w * 0.5;
        let my = y + h * 0.5;
        for py in y0..y1 {
            let fy = py as f32 + 0.5;
            for px in x0..x1 {
                let fx = px as f32 + 0.5;
                let qx = (fx - mx).abs() - hw;
                let qy = (fy - my).abs() - hh;
                let ox = qx.max(0.0);
                let oy = qy.max(0.0);
                let dist = (ox * ox + oy * oy).sqrt() + qx.max(qy).min(0.0) - rad;
                if dist.abs() <= hs {
                    self.blend_px(px, py, r, g, b, a);
                }
            }
        }
    }

    fn draw_oval(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, color: u32) {
        if rx <= 0.0 || ry <= 0.0 { return; }
        let a = ((color >> 24) & 0xFF) as u8;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;
        let (cx0, cy0, cx1, cy1) = self.clip();
        let x0 = ((cx - rx).floor() as i32).max(cx0);
        let y0 = ((cy - ry).floor() as i32).max(cy0);
        let x1 = ((cx + rx).ceil() as i32).min(cx1);
        let y1 = ((cy + ry).ceil() as i32).min(cy1);
        for py in y0..y1 {
            let dy = (py as f32 + 0.5 - cy) / ry;
            let dy2 = dy * dy;
            if dy2 > 1.0 { continue; }
            for px in x0..x1 {
                let dx = (px as f32 + 0.5 - cx) / rx;
                if dx * dx + dy2 <= 1.0 {
                    self.blend_px(px, py, r, g, b, a);
                }
            }
        }
    }

    fn draw_poly(&mut self, pts: &[(f32, f32)], color: u32) {
        if pts.len() < 3 { return; }
        let a = ((color >> 24) & 0xFF) as u8;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;
        let (cx0, cy0, cx1, cy1) = self.clip();
        let min_y = (pts.iter().map(|p| p.1).fold(f32::MAX, f32::min).floor() as i32).max(cy0);
        let max_y = (pts.iter().map(|p| p.1).fold(f32::MIN, f32::max).ceil() as i32).min(cy1);
        let mut nodes = Vec::with_capacity(pts.len());
        for py in min_y..max_y {
            let fy = py as f32 + 0.5;
            nodes.clear();
            let mut j = pts.len() - 1;
            for i in 0..pts.len() {
                let (xi, yi) = pts[i];
                let (xj, yj) = pts[j];
                if (yi < fy && yj >= fy) || (yj < fy && yi >= fy) {
                    nodes.push(xi + (fy - yi) / (yj - yi) * (xj - xi));
                }
                j = i;
            }
            nodes.sort_by(|u, v| u.partial_cmp(v).unwrap_or(std::cmp::Ordering::Equal));
            for pair in nodes.chunks_exact(2) {
                let x0 = (pair[0].floor() as i32).max(cx0);
                let x1 = (pair[1].ceil() as i32).min(cx1);
                for px in x0..x1 {
                    self.blend_px(px, py, r, g, b, a);
                }
            }
        }
    }

    fn draw_line(&mut self, x0: f32, y0: f32, x1: f32, y1: f32, color: u32, width: f32) {
        let dx = x1 - x0;
        let dy = y1 - y0;
        let steps = dx.abs().max(dy.abs()).ceil().max(1.0) as i32;
        let rad = (width * 0.5).max(0.8);
        for s in 0..=steps {
            let t = s as f32 / steps as f32;
            self.draw_oval(x0 + dx * t, y0 + dy * t, rad, rad, color);
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn draw_image(&mut self, name: &str, x: f32, y: f32, w: f32, h: f32, flip: bool, alpha: u8, tint: u32, rot_deg: f32, piv_x: f32, piv_y: f32) {
        if w <= 0.0 || h <= 0.0 || alpha == 0 { return; }
        let Some(img) = self.images.get(name) else { return };
        let img_ptr = img as *const ImageRgba;
        // Safety: we only read `img`, while mutating `self.fb` exclusively.
        let src = unsafe { &*img_ptr };
        let use_tint = (tint & 0xFFFFFF) != 0xFFFFFF;
        let tr = ((tint >> 16) & 0xFF) as u32;
        let tg = ((tint >> 8) & 0xFF) as u32;
        let tb = (tint & 0xFF) as u32;
        let (cx0, cy0, cx1, cy1) = self.clip();
        if rot_deg.abs() < 0.05 {
            let dx0 = (x.floor() as i32).max(cx0);
            let dy0 = (y.floor() as i32).max(cy0);
            let dx1 = ((x + w).ceil() as i32).min(cx1);
            let dy1 = ((y + h).ceil() as i32).min(cy1);
            if src.w == 0 || src.h == 0 { return; }
            for py in dy0..dy1 {
                let v = ((py as f32 + 0.5 - y) / h).clamp(0.0, 0.9999);
                let sy = ((v * src.h as f32) as usize).min(src.h as usize - 1);
                for px in dx0..dx1 {
                    let mut u = ((px as f32 + 0.5 - x) / w).clamp(0.0, 0.9999);
                    if flip { u = 1.0 - u; }
                    let sx = ((u * src.w as f32) as usize).min(src.w as usize - 1);
                    let si = (sy * src.w as usize + sx) * 4;
                    let sa = ((src.data[si + 3] as u32 * alpha as u32) / 255) as u8;
                    if sa > 0 {
                        if use_tint {
                            let r = (src.data[si] as u32 * tr / 255) as u8;
                            let g = (src.data[si + 1] as u32 * tg / 255) as u8;
                            let b = (src.data[si + 2] as u32 * tb / 255) as u8;
                            self.blend_px(px, py, r, g, b, sa);
                        } else {
                            self.blend_px(px, py, src.data[si], src.data[si + 1], src.data[si + 2], sa);
                        }
                    }
                }
            }
        } else {
            let rad = -rot_deg.to_radians();
            let (sn, cs) = rad.sin_cos();
            let diag = (w * w + h * h).sqrt();
            let dx0 = ((piv_x - diag).floor() as i32).max(cx0);
            let dy0 = ((piv_y - diag).floor() as i32).max(cy0);
            let dx1 = ((piv_x + diag).ceil() as i32).min(cx1);
            let dy1 = ((piv_y + diag).ceil() as i32).min(cy1);
            if src.w == 0 || src.h == 0 { return; }
            for py in dy0..dy1 {
                let ty = py as f32 + 0.5 - piv_y;
                for px in dx0..dx1 {
                    let tx = px as f32 + 0.5 - piv_x;
                    let lx = tx * cs - ty * sn + piv_x;
                    let ly = tx * sn + ty * cs + piv_y;
                    if lx < x || lx >= x + w || ly < y || ly >= y + h { continue; }
                    let mut u = ((lx - x) / w).clamp(0.0, 0.9999);
                    if flip { u = 1.0 - u; }
                    let v = ((ly - y) / h).clamp(0.0, 0.9999);
                    let sx = ((u * src.w as f32) as usize).min(src.w as usize - 1);
                    let sy = ((v * src.h as f32) as usize).min(src.h as usize - 1);
                    let si = (sy * src.w as usize + sx) * 4;
                    let sa = ((src.data[si + 3] as u32 * alpha as u32) / 255) as u8;
                    if sa > 0 {
                        if use_tint {
                            let r = (src.data[si] as u32 * tr / 255) as u8;
                            let g = (src.data[si + 1] as u32 * tg / 255) as u8;
                            let b = (src.data[si + 2] as u32 * tb / 255) as u8;
                            self.blend_px(px, py, r, g, b, sa);
                        } else {
                            self.blend_px(px, py, src.data[si], src.data[si + 1], src.data[si + 2], sa);
                        }
                    }
                }
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn draw_text(&mut self, text: &str, x: f32, y: f32, size: f32, color: u32, bold: bool, center: bool, serif: bool) {
        if text.is_empty() { return; }
        let font_opt = if serif && bold {
            self.font_serif_bold.as_ref().or(self.font_serif.as_ref()).or(self.font_sans.as_ref())
        } else if serif {
            self.font_serif.as_ref().or(self.font_sans.as_ref())
        } else if bold {
            self.font_serif_bold.as_ref().or(self.font_sans.as_ref())
        } else {
            self.font_sans.as_ref().or(self.font_serif.as_ref())
        };
        let Some(font) = font_opt else { return };
        let font_ptr = font as *const Font;
        let f = unsafe { &*font_ptr };

        let mut total_w = 0.0f32;
        for ch in text.chars() {
            total_w += f.metrics(ch, size).advance_width;
        }
        let mut cursor_x = if center { x - total_w * 0.5 } else { x };
        let a_base = ((color >> 24) & 0xFF) as u32;
        let r = ((color >> 16) & 0xFF) as u8;
        let g = ((color >> 8) & 0xFF) as u8;
        let b = (color & 0xFF) as u8;

        for ch in text.chars() {
            let (metrics, bitmap) = f.rasterize(ch, size);
            let gx0 = (cursor_x + metrics.xmin as f32).round() as i32;
            let gy0 = (y - metrics.height as f32 - metrics.ymin as f32).round() as i32;
            for row in 0..metrics.height {
                for col in 0..metrics.width {
                    let cov = bitmap[row * metrics.width + col] as u32;
                    if cov > 0 {
                        let a = ((cov * a_base) / 255) as u8;
                        self.blend_px(gx0 + col as i32, gy0 + row as i32, r, g, b, a);
                    }
                }
            }
            cursor_x += metrics.advance_width;
        }
    }
}
