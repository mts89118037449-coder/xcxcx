/// Platform-independent draw command list produced by `Render::frame`.
/// Identical command stream drives Android GLES2/3 GPU rendering, software fallback,
/// and headless PNG/contact-sheet rendering.
#[derive(Clone, Debug)]
pub enum DrawCmd {
    Rect {
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        color: u32,
    },
    RoundRect {
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        radius: f32,
        color: u32,
    },
    RoundRectStroke {
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        radius: f32,
        color: u32,
        stroke: f32,
    },
    Circle {
        cx: f32,
        cy: f32,
        rx: f32,
        ry: f32,
        color: u32,
    },
    Poly {
        pts: Vec<(f32, f32)>,
        color: u32,
    },
    Image {
        name: &'static str,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        flip: bool,
        alpha: u8,
        tint: u32,
        rot_deg: f32,
        piv_x: f32,
        piv_y: f32,
    },
    Line {
        x0: f32,
        y0: f32,
        x1: f32,
        y1: f32,
        color: u32,
        width: f32,
    },
    Text {
        text: String,
        x: f32,
        y: f32,
        size: f32,
        color: u32,
        bold: bool,
        center: bool,
        serif: bool,
    },
    ClipPush {
        x: f32,
        y: f32,
        w: f32,
        h: f32,
    },
    ClipPop,
}

impl DrawCmd {
    pub fn rect(x: f32, y: f32, w: f32, h: f32, color: u32) -> Self {
        Self::Rect { x, y, w, h, color }
    }
    pub fn round_rect(x: f32, y: f32, w: f32, h: f32, radius: f32, color: u32) -> Self {
        Self::RoundRect { x, y, w, h, radius, color }
    }
    pub fn round_rect_stroke(x: f32, y: f32, w: f32, h: f32, radius: f32, color: u32, stroke: f32) -> Self {
        Self::RoundRectStroke { x, y, w, h, radius, color, stroke }
    }
    pub fn circle(cx: f32, cy: f32, r: f32, color: u32) -> Self {
        Self::Circle { cx, cy, rx: r, ry: r, color }
    }
    pub fn oval(cx: f32, cy: f32, rx: f32, ry: f32, color: u32) -> Self {
        Self::Circle { cx, cy, rx, ry, color }
    }
    pub fn line(x0: f32, y0: f32, x1: f32, y1: f32, color: u32, width: f32) -> Self {
        Self::Line { x0, y0, x1, y1, color, width }
    }
    pub fn image(name: &'static str, x: f32, y: f32, w: f32, h: f32, flip: bool, alpha: u8) -> Self {
        Self::Image {
            name,
            x,
            y,
            w,
            h,
            flip,
            alpha,
            tint: 0xFFFFFF,
            rot_deg: 0.0,
            piv_x: x + w * 0.5,
            piv_y: y + h * 0.5,
        }
    }
    pub fn image_tint(name: &'static str, x: f32, y: f32, w: f32, h: f32, flip: bool, alpha: u8, tint: u32) -> Self {
        Self::Image {
            name,
            x,
            y,
            w,
            h,
            flip,
            alpha,
            tint: tint & 0xFFFFFF,
            rot_deg: 0.0,
            piv_x: x + w * 0.5,
            piv_y: y + h * 0.5,
        }
    }
    #[allow(clippy::too_many_arguments)]
    pub fn image_rot(
        name: &'static str,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        flip: bool,
        alpha: u8,
        rot_deg: f32,
        piv_x: f32,
        piv_y: f32,
    ) -> Self {
        Self::Image { name, x, y, w, h, flip, alpha, tint: 0xFFFFFF, rot_deg, piv_x, piv_y }
    }
    #[allow(clippy::too_many_arguments)]
    pub fn image_rot_tint(
        name: &'static str,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        flip: bool,
        alpha: u8,
        tint: u32,
        rot_deg: f32,
        piv_x: f32,
        piv_y: f32,
    ) -> Self {
        Self::Image { name, x, y, w, h, flip, alpha, tint: tint & 0xFFFFFF, rot_deg, piv_x, piv_y }
    }
    pub fn text(text: impl Into<String>, x: f32, y: f32, size: f32, color: u32, bold: bool, center: bool) -> Self {
        Self::Text { text: text.into(), x, y, size, color, bold, center, serif: false }
    }
    pub fn text_serif(text: impl Into<String>, x: f32, y: f32, size: f32, color: u32, bold: bool, center: bool) -> Self {
        Self::Text { text: text.into(), x, y, size, color, bold, center, serif: true }
    }
}
