//! Native Android EGL + OpenGL ES 2.0 GPU renderer executing `DrawCmd` at 60 fps.
//! Uses `GL_NEAREST` for pixel-art sprites/rigs/weapons and `GL_LINEAR` for BGs/paper/logo/fonts.
//! Dynamic glyph atlas caches `fontdue` Cyrillic glyphs on demand.

use std::collections::HashMap;
use std::ffi::{c_char, c_int, c_uint, c_void, CString};
use std::ptr;

use fontdue::{Font, FontSettings};
use vagon0_core::DrawCmd;

use crate::software::ImageRgba;

const EGL_DEFAULT_DISPLAY: *mut c_void = ptr::null_mut();
const EGL_NO_DISPLAY: *mut c_void = ptr::null_mut();
const EGL_NO_CONTEXT: *mut c_void = ptr::null_mut();
const EGL_NO_SURFACE: *mut c_void = ptr::null_mut();
const EGL_RENDERABLE_TYPE: c_int = 0x3040;
const EGL_OPENGL_ES2_BIT: c_int = 0x0004;
const EGL_SURFACE_TYPE: c_int = 0x3033;
const EGL_WINDOW_BIT: c_int = 0x0004;
const EGL_RED_SIZE: c_int = 0x3024;
const EGL_GREEN_SIZE: c_int = 0x3023;
const EGL_BLUE_SIZE: c_int = 0x3022;
const EGL_ALPHA_SIZE: c_int = 0x3021;
const EGL_CONTEXT_CLIENT_VERSION: c_int = 0x3098;
const EGL_NONE: c_int = 0x3038;

const GL_TRIANGLES: c_uint = 0x0004;
const GL_FLOAT: c_uint = 0x1406;
const GL_UNSIGNED_BYTE: c_uint = 0x1401;
const GL_RGBA: c_uint = 0x1908;
const GL_ALPHA: c_uint = 0x1906;
const GL_TEXTURE_2D: c_uint = 0x0DE1;
const GL_TEXTURE_MIN_FILTER: c_uint = 0x2801;
const GL_TEXTURE_MAG_FILTER: c_uint = 0x2800;
const GL_TEXTURE_WRAP_S: c_uint = 0x2802;
const GL_TEXTURE_WRAP_T: c_uint = 0x2803;
const GL_NEAREST: c_int = 0x2600;
const GL_LINEAR: c_int = 0x2601;
const GL_CLAMP_TO_EDGE: c_int = 0x812F;
const GL_BLEND: c_uint = 0x0BE2;
const GL_SCISSOR_TEST: c_uint = 0x0C11;
const GL_SRC_ALPHA: c_uint = 0x0302;
const GL_ONE_MINUS_SRC_ALPHA: c_uint = 0x0303;
const GL_COLOR_BUFFER_BIT: c_uint = 0x4000;
const GL_VERTEX_SHADER: c_uint = 0x8B31;
const GL_FRAGMENT_SHADER: c_uint = 0x8B30;
const GL_UNPACK_ALIGNMENT: c_uint = 0x0CF5;
const GL_TEXTURE0: c_uint = 0x84C0;

#[link(name = "EGL")]
extern "C" {
    fn eglGetDisplay(display_id: *mut c_void) -> *mut c_void;
    fn eglInitialize(dpy: *mut c_void, major: *mut c_int, minor: *mut c_int) -> u32;
    fn eglChooseConfig(dpy: *mut c_void, attrib: *const c_int, configs: *mut *mut c_void, size: c_int, num: *mut c_int) -> u32;
    fn eglCreateContext(dpy: *mut c_void, cfg: *mut c_void, share: *mut c_void, attrib: *const c_int) -> *mut c_void;
    fn eglCreateWindowSurface(dpy: *mut c_void, cfg: *mut c_void, win: *mut c_void, attrib: *const c_int) -> *mut c_void;
    fn eglMakeCurrent(dpy: *mut c_void, draw: *mut c_void, read: *mut c_void, ctx: *mut c_void) -> u32;
    fn eglSwapBuffers(dpy: *mut c_void, surf: *mut c_void) -> u32;
    fn eglDestroySurface(dpy: *mut c_void, surf: *mut c_void) -> u32;
    fn eglDestroyContext(dpy: *mut c_void, ctx: *mut c_void) -> u32;
    fn eglTerminate(dpy: *mut c_void) -> u32;
}

#[link(name = "GLESv2")]
extern "C" {
    fn glViewport(x: c_int, y: c_int, w: c_int, h: c_int);
    fn glClearColor(r: f32, g: f32, b: f32, a: f32);
    fn glClear(mask: c_uint);
    fn glEnable(cap: c_uint);
    fn glDisable(cap: c_uint);
    fn glBlendFunc(src: c_uint, dst: c_uint);
    fn glScissor(x: c_int, y: c_int, w: c_int, h: c_int);
    fn glCreateShader(kind: c_uint) -> c_uint;
    fn glShaderSource(sh: c_uint, count: c_int, src: *const *const c_char, len: *const c_int);
    fn glCompileShader(sh: c_uint);
    fn glCreateProgram() -> c_uint;
    fn glAttachShader(prog: c_uint, sh: c_uint);
    fn glLinkProgram(prog: c_uint);
    fn glUseProgram(prog: c_uint);
    fn glDeleteShader(sh: c_uint);
    fn glDeleteProgram(prog: c_uint);
    fn glGetAttribLocation(prog: c_uint, name: *const c_char) -> c_int;
    fn glGetUniformLocation(prog: c_uint, name: *const c_char) -> c_int;
    fn glUniform1i(loc: c_int, v: c_int);
    fn glUniform2f(loc: c_int, x: f32, y: f32);
    fn glEnableVertexAttribArray(idx: c_uint);
    fn glVertexAttribPointer(idx: c_uint, size: c_int, kind: c_uint, norm: u8, stride: c_int, ptr: *const c_void);
    fn glDrawArrays(mode: c_uint, first: c_int, count: c_int);
    fn glGenTextures(n: c_int, tex: *mut c_uint);
    fn glDeleteTextures(n: c_int, tex: *const c_uint);
    fn glActiveTexture(unit: c_uint);
    fn glBindTexture(target: c_uint, tex: c_uint);
    fn glTexParameteri(target: c_uint, pname: c_uint, val: c_int);
    fn glPixelStorei(pname: c_uint, val: c_int);
    fn glTexImage2D(target: c_uint, level: c_int, intfmt: c_int, w: c_int, h: c_int, border: c_int, fmt: c_uint, kind: c_uint, data: *const c_void);
    fn glTexSubImage2D(target: c_uint, level: c_int, x: c_int, y: c_int, w: c_int, h: c_int, fmt: c_uint, kind: c_uint, data: *const c_void);
}

const VERT_SRC: &str = r#"
attribute vec2 aPos;
attribute vec2 aUv;
attribute vec4 aCol;
uniform vec2 uSize;
varying vec2 vUv;
varying vec4 vCol;
void main() {
    vec2 ndc = (aPos / uSize) * 2.0 - 1.0;
    gl_Position = vec4(ndc.x, -ndc.y, 0.0, 1.0);
    vUv = aUv;
    vCol = aCol;
}
"#;

const FRAG_SRC: &str = r#"
precision mediump float;
uniform sampler2D uTex;
uniform int uMode;
varying vec2 vUv;
varying vec4 vCol;
void main() {
    if (uMode == 0) {
        gl_FragColor = vCol;
    } else if (uMode == 1) {
        gl_FragColor = texture2D(uTex, vUv) * vCol;
    } else {
        float a = texture2D(uTex, vUv).a;
        gl_FragColor = vec4(vCol.rgb, vCol.a * a);
    }
}
"#;

#[derive(Copy, Clone)]
struct GlyphEntry {
    u0: f32,
    v0: f32,
    u1: f32,
    v1: f32,
    xmin: f32,
    ymin: f32,
    w: f32,
    h: f32,
    adv: f32,
}

const ATLAS_SZ: i32 = 1024;

pub struct GlesRenderer {
    dpy: *mut c_void,
    ctx: *mut c_void,
    surf: *mut c_void,
    prog: c_uint,
    a_pos: c_uint,
    a_uv: c_uint,
    a_col: c_uint,
    u_size: c_int,
    u_tex: c_int,
    u_mode: c_int,
    textures: HashMap<String, c_uint>,
    atlas_tex: c_uint,
    atlas_x: i32,
    atlas_y: i32,
    atlas_row_h: i32,
    glyphs: HashMap<(u8, u16, char), GlyphEntry>,
    font_sans: Option<Font>,
    font_serif: Option<Font>,
    font_serif_bold: Option<Font>,
    pub win_w: i32,
    pub win_h: i32,
    verts: Vec<f32>,
    cur_mode: i32,
    cur_tex: c_uint,
    clips: Vec<(i32, i32, i32, i32)>,
}

impl GlesRenderer {
    /// Safety: `native_window` must be a valid `ANativeWindow*`.
    pub unsafe fn new(native_window: *mut c_void, win_w: i32, win_h: i32) -> Option<Self> {
        let dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if dpy == EGL_NO_DISPLAY { return None; }
        let (mut maj, mut min) = (0, 0);
        if eglInitialize(dpy, &mut maj, &mut min) == 0 { return None; }
        let attribs = [
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_NONE,
        ];
        let mut cfg = ptr::null_mut();
        let mut num = 0;
        if eglChooseConfig(dpy, attribs.as_ptr(), &mut cfg, 1, &mut num) == 0 || num == 0 {
            eglTerminate(dpy);
            return None;
        }
        let ctx_attr = [EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE];
        let ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctx_attr.as_ptr());
        if ctx == EGL_NO_CONTEXT { eglTerminate(dpy); return None; }
        let surf = eglCreateWindowSurface(dpy, cfg, native_window, ptr::null());
        if surf == EGL_NO_SURFACE { eglDestroyContext(dpy, ctx); eglTerminate(dpy); return None; }
        if eglMakeCurrent(dpy, surf, surf, ctx) == 0 {
            eglDestroySurface(dpy, surf); eglDestroyContext(dpy, ctx); eglTerminate(dpy);
            return None;
        }

        let vs = Self::compile(GL_VERTEX_SHADER, VERT_SRC);
        let fs = Self::compile(GL_FRAGMENT_SHADER, FRAG_SRC);
        let prog = glCreateProgram();
        glAttachShader(prog, vs);
        glAttachShader(prog, fs);
        glLinkProgram(prog);
        glDeleteShader(vs);
        glDeleteShader(fs);
        glUseProgram(prog);

        let name = |s: &str| CString::new(s).unwrap();
        let a_pos = glGetAttribLocation(prog, name("aPos").as_ptr()) as c_uint;
        let a_uv = glGetAttribLocation(prog, name("aUv").as_ptr()) as c_uint;
        let a_col = glGetAttribLocation(prog, name("aCol").as_ptr()) as c_uint;
        let u_size = glGetUniformLocation(prog, name("uSize").as_ptr());
        let u_tex = glGetUniformLocation(prog, name("uTex").as_ptr());
        let u_mode = glGetUniformLocation(prog, name("uMode").as_ptr());

        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);

        let mut atlas_tex = 0;
        glGenTextures(1, &mut atlas_tex);
        glBindTexture(GL_TEXTURE_2D, atlas_tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        let blank = vec![0u8; (ATLAS_SZ * ATLAS_SZ) as usize];
        glTexImage2D(GL_TEXTURE_2D, 0, GL_ALPHA as c_int, ATLAS_SZ, ATLAS_SZ, 0, GL_ALPHA, GL_UNSIGNED_BYTE, blank.as_ptr() as *const c_void);

        Some(Self {
            dpy, ctx, surf, prog, a_pos, a_uv, a_col, u_size, u_tex, u_mode,
            textures: HashMap::new(),
            atlas_tex, atlas_x: 2, atlas_y: 2, atlas_row_h: 0,
            glyphs: HashMap::new(),
            font_sans: None, font_serif: None, font_serif_bold: None,
            win_w: win_w.max(1), win_h: win_h.max(1),
            verts: Vec::with_capacity(8192),
            cur_mode: 0, cur_tex: 0,
            clips: Vec::new(),
        })
    }

    unsafe fn compile(kind: c_uint, src: &str) -> c_uint {
        let sh = glCreateShader(kind);
        let c = CString::new(src).unwrap();
        let ptrs = [c.as_ptr()];
        glShaderSource(sh, 1, ptrs.as_ptr(), ptr::null());
        glCompileShader(sh);
        sh
    }

    pub fn load_fonts(&mut self, sans: &[u8], serif: &[u8], serif_bold: &[u8]) {
        self.font_sans = Font::from_bytes(sans, FontSettings::default()).ok();
        self.font_serif = Font::from_bytes(serif, FontSettings::default()).ok();
        self.font_serif_bold = Font::from_bytes(serif_bold, FontSettings::default()).ok();
    }

    pub fn upload_image(&mut self, name: &str, img: &ImageRgba) {
        if self.textures.contains_key(name) { return; }
        let mut tex = 0;
        let smooth = name.starts_with("bg_") || name.starts_with("logo") || name.starts_with("paper_") || name.starts_with("journal_") || name.starts_with("screamer_");
        let flt = if smooth { GL_LINEAR } else { GL_NEAREST };
        unsafe {
            glGenTextures(1, &mut tex);
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, flt);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, flt);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA as c_int, img.w as c_int, img.h as c_int, 0, GL_RGBA, GL_UNSIGNED_BYTE, img.data.as_ptr() as *const c_void);
        }
        self.textures.insert(name.to_string(), tex);
    }

    fn rgba(c: u32) -> [f32; 4] {
        [
            ((c >> 16) & 0xFF) as f32 / 255.0,
            ((c >> 8) & 0xFF) as f32 / 255.0,
            (c & 0xFF) as f32 / 255.0,
            ((c >> 24) & 0xFF) as f32 / 255.0,
        ]
    }

    unsafe fn flush(&mut self) {
        if self.verts.is_empty() { return; }
        let stride = (8 * std::mem::size_of::<f32>()) as c_int;
        glUniform1i(self.u_mode, self.cur_mode);
        if self.cur_mode > 0 {
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, self.cur_tex);
            glUniform1i(self.u_tex, 0);
        }
        let base = self.verts.as_ptr();
        glEnableVertexAttribArray(self.a_pos);
        glEnableVertexAttribArray(self.a_uv);
        glEnableVertexAttribArray(self.a_col);
        glVertexAttribPointer(self.a_pos, 2, GL_FLOAT, 0, stride, base as *const c_void);
        glVertexAttribPointer(self.a_uv, 2, GL_FLOAT, 0, stride, base.add(2) as *const c_void);
        glVertexAttribPointer(self.a_col, 4, GL_FLOAT, 0, stride, base.add(4) as *const c_void);
        glDrawArrays(GL_TRIANGLES, 0, (self.verts.len() / 8) as c_int);
        self.verts.clear();
    }

    unsafe fn set_batch(&mut self, mode: i32, tex: c_uint) {
        if self.cur_mode != mode || (mode > 0 && self.cur_tex != tex) {
            self.flush();
            self.cur_mode = mode;
            self.cur_tex = tex;
        }
    }

    fn push_v(&mut self, x: f32, y: f32, u: f32, v: f32, c: [f32; 4]) {
        self.verts.extend_from_slice(&[x, y, u, v, c[0], c[1], c[2], c[3]]);
    }

    fn push_quad(&mut self, x: f32, y: f32, w: f32, h: f32, u0: f32, v0: f32, u1: f32, v1: f32, c: [f32; 4]) {
        let (x1, y1) = (x + w, y + h);
        self.push_v(x, y, u0, v0, c);
        self.push_v(x1, y, u1, v0, c);
        self.push_v(x1, y1, u1, v1, c);
        self.push_v(x, y, u0, v0, c);
        self.push_v(x1, y1, u1, v1, c);
        self.push_v(x, y1, u0, v1, c);
    }

    fn glyph(&mut self, font_id: u8, sz_q: u16, ch: char) -> Option<GlyphEntry> {
        let key = (font_id, sz_q, ch);
        if let Some(&e) = self.glyphs.get(&key) {
            return Some(e);
        }
        let font = match font_id {
            2 => self.font_serif_bold.as_ref().or(self.font_serif.as_ref()).or(self.font_sans.as_ref()),
            1 => self.font_serif.as_ref().or(self.font_sans.as_ref()),
            _ => self.font_sans.as_ref().or(self.font_serif.as_ref()),
        }?;
        let (m, bmp) = font.rasterize(ch, sz_q as f32);
        let gw = m.width as i32;
        let gh = m.height as i32;
        if self.atlas_x + gw + 2 >= ATLAS_SZ {
            self.atlas_x = 2;
            self.atlas_y += self.atlas_row_h + 2;
            self.atlas_row_h = 0;
        }
        if self.atlas_y + gh + 2 >= ATLAS_SZ {
            // Flush pending vertices before resetting the glyph atlas so mid-frame quads keep valid UVs.
            unsafe { self.flush(); }
            self.atlas_x = 2;
            self.atlas_y = 2;
            self.atlas_row_h = 0;
            self.glyphs.clear();
        }
        let (ax, ay) = (self.atlas_x, self.atlas_y);
        if gw > 0 && gh > 0 {
            unsafe {
                glBindTexture(GL_TEXTURE_2D, self.atlas_tex);
                glTexSubImage2D(GL_TEXTURE_2D, 0, ax, ay, gw, gh, GL_ALPHA, GL_UNSIGNED_BYTE, bmp.as_ptr() as *const c_void);
            }
        }
        self.atlas_x += gw + 2;
        if gh > self.atlas_row_h { self.atlas_row_h = gh; }
        let inv = 1.0 / ATLAS_SZ as f32;
        let e = GlyphEntry {
            u0: ax as f32 * inv,
            v0: ay as f32 * inv,
            u1: (ax + gw) as f32 * inv,
            v1: (ay + gh) as f32 * inv,
            xmin: m.xmin as f32,
            ymin: m.ymin as f32,
            w: gw as f32,
            h: gh as f32,
            adv: m.advance_width,
        };
        self.glyphs.insert(key, e);
        Some(e)
    }

    pub fn render_frame(&mut self, cmds: &[DrawCmd]) {
        let scale = (self.win_w as f32 / 1280.0).min(self.win_h as f32 / 720.0);
        let vw = (1280.0 * scale) as c_int;
        let vh = (720.0 * scale) as c_int;
        let ox = (self.win_w - vw) / 2;
        let oy = (self.win_h - vh) / 2;

        unsafe {
            glDisable(GL_SCISSOR_TEST);
            glViewport(0, 0, self.win_w, self.win_h);
            glClearColor(0.02, 0.027, 0.04, 1.0);
            glClear(GL_COLOR_BUFFER_BIT);
            glViewport(ox, oy, vw, vh);
            glUseProgram(self.prog);
            glUniform2f(self.u_size, 1280.0, 720.0);
            self.verts.clear();
            self.clips.clear();
            self.cur_mode = 0;

            for cmd in cmds {
                match cmd {
                    DrawCmd::ClipPush { x, y, w, h } => {
                        self.flush();
                        let sx = ox + (*x * scale) as c_int;
                        let sy = oy + ((720.0 - (*y + *h)) * scale) as c_int;
                        let sw = (*w * scale).max(0.0) as c_int;
                        let sh = (*h * scale).max(0.0) as c_int;
                        self.clips.push((sx, sy, sw, sh));
                        glEnable(GL_SCISSOR_TEST);
                        glScissor(sx, sy, sw, sh);
                    }
                    DrawCmd::ClipPop => {
                        self.flush();
                        self.clips.pop();
                        if let Some(&(sx, sy, sw, sh)) = self.clips.last() {
                            glScissor(sx, sy, sw, sh);
                        } else {
                            glDisable(GL_SCISSOR_TEST);
                        }
                    }
                    DrawCmd::Rect { x, y, w, h, color } | DrawCmd::RoundRect { x, y, w, h, color, .. } => {
                        self.set_batch(0, 0);
                        self.push_quad(*x, *y, *w, *h, 0.0, 0.0, 0.0, 0.0, Self::rgba(*color));
                    }
                    DrawCmd::RoundRectStroke { x, y, w, h, color, stroke, .. } => {
                        self.set_batch(0, 0);
                        let c = Self::rgba(*color);
                        let s = stroke.max(1.0);
                        self.push_quad(*x, *y, *w, s, 0.0, 0.0, 0.0, 0.0, c);
                        self.push_quad(*x, *y + *h - s, *w, s, 0.0, 0.0, 0.0, 0.0, c);
                        self.push_quad(*x, *y, s, *h, 0.0, 0.0, 0.0, 0.0, c);
                        self.push_quad(*x + *w - s, *y, s, *h, 0.0, 0.0, 0.0, 0.0, c);
                    }
                    DrawCmd::Circle { cx, cy, rx, ry, color } => {
                        self.set_batch(0, 0);
                        let c = Self::rgba(*color);
                        let segs = 16;
                        for i in 0..segs {
                            let a0 = i as f32 * std::f32::consts::TAU / segs as f32;
                            let a1 = (i + 1) as f32 * std::f32::consts::TAU / segs as f32;
                            self.push_v(*cx, *cy, 0.0, 0.0, c);
                            self.push_v(*cx + a0.cos() * *rx, *cy + a0.sin() * *ry, 0.0, 0.0, c);
                            self.push_v(*cx + a1.cos() * *rx, *cy + a1.sin() * *ry, 0.0, 0.0, c);
                        }
                    }
                    DrawCmd::Poly { pts, color } => {
                        if pts.len() >= 3 {
                            self.set_batch(0, 0);
                            let c = Self::rgba(*color);
                            let p0 = pts[0];
                            for i in 1..(pts.len() - 1) {
                                self.push_v(p0.0, p0.1, 0.0, 0.0, c);
                                self.push_v(pts[i].0, pts[i].1, 0.0, 0.0, c);
                                self.push_v(pts[i + 1].0, pts[i + 1].1, 0.0, 0.0, c);
                            }
                        }
                    }
                    DrawCmd::Line { x0, y0, x1, y1, color, width } => {
                        let dx = *x1 - *x0;
                        let dy = *y1 - *y0;
                        let len = (dx * dx + dy * dy).sqrt().max(0.001);
                        let nx = -dy / len * width * 0.5;
                        let ny = dx / len * width * 0.5;
                        self.set_batch(0, 0);
                        let c = Self::rgba(*color);
                        self.push_v(*x0 + nx, *y0 + ny, 0.0, 0.0, c);
                        self.push_v(*x0 - nx, *y0 - ny, 0.0, 0.0, c);
                        self.push_v(*x1 - nx, *y1 - ny, 0.0, 0.0, c);
                        self.push_v(*x0 + nx, *y0 + ny, 0.0, 0.0, c);
                        self.push_v(*x1 - nx, *y1 - ny, 0.0, 0.0, c);
                        self.push_v(*x1 + nx, *y1 + ny, 0.0, 0.0, c);
                    }
                    DrawCmd::Image { name, x, y, w, h, flip, alpha, tint, rot_deg, piv_x, piv_y } => {
                        if let Some(&tex) = self.textures.get(*name) {
                            self.set_batch(1, tex);
                            let c = [
                                ((*tint >> 16) & 0xFF) as f32 / 255.0,
                                ((*tint >> 8) & 0xFF) as f32 / 255.0,
                                (*tint & 0xFF) as f32 / 255.0,
                                *alpha as f32 / 255.0,
                            ];
                            let (u0, u1) = if *flip { (1.0, 0.0) } else { (0.0, 1.0) };
                            if rot_deg.abs() < 0.05 {
                                self.push_quad(*x, *y, *w, *h, u0, 0.0, u1, 1.0, c);
                            } else {
                                let (sn, cs) = rot_deg.to_radians().sin_cos();
                                let xf = |px: f32, py: f32| {
                                    let tx = px - *piv_x;
                                    let ty = py - *piv_y;
                                    (tx * cs - ty * sn + *piv_x, tx * sn + ty * cs + *piv_y)
                                };
                                let p0 = xf(*x, *y);
                                let p1 = xf(*x + *w, *y);
                                let p2 = xf(*x + *w, *y + *h);
                                let p3 = xf(*x, *y + *h);
                                self.push_v(p0.0, p0.1, u0, 0.0, c);
                                self.push_v(p1.0, p1.1, u1, 0.0, c);
                                self.push_v(p2.0, p2.1, u1, 1.0, c);
                                self.push_v(p0.0, p0.1, u0, 0.0, c);
                                self.push_v(p2.0, p2.1, u1, 1.0, c);
                                self.push_v(p3.0, p3.1, u0, 1.0, c);
                            }
                        }
                    }
                    DrawCmd::Text { text, x, y, size, color, bold, center, serif } => {
                        let fid = if *bold { 2 } else if *serif { 1 } else { 0 };
                        let sz_q = (size.round() as u16).clamp(10, 64);
                        self.set_batch(2, self.atlas_tex);
                        let mut adv_sum = 0.0f32;
                        let mut list = Vec::with_capacity(text.len());
                        for ch in text.chars() {
                            if let Some(ge) = self.glyph(fid, sz_q, ch) {
                                adv_sum += ge.adv;
                                list.push(ge);
                            }
                        }
                        let mut cx = if *center { *x - adv_sum * 0.5 } else { *x };
                        let c = Self::rgba(*color);
                        for ge in list {
                            if ge.w > 0.0 && ge.h > 0.0 {
                                self.push_quad(cx + ge.xmin, *y - ge.h - ge.ymin, ge.w, ge.h, ge.u0, ge.v0, ge.u1, ge.v1, c);
                            }
                            cx += ge.adv;
                        }
                    }
                }
            }
            self.flush();
            eglSwapBuffers(self.dpy, self.surf);
        }
    }
}

impl Drop for GlesRenderer {
    fn drop(&mut self) {
        unsafe {
            let texs: Vec<c_uint> = self.textures.values().copied().collect();
            if !texs.is_empty() { glDeleteTextures(texs.len() as c_int, texs.as_ptr()); }
            glDeleteTextures(1, &self.atlas_tex);
            glDeleteProgram(self.prog);
            eglDestroySurface(self.dpy, self.surf);
            eglDestroyContext(self.dpy, self.ctx);
            eglTerminate(self.dpy);
        }
    }
}
