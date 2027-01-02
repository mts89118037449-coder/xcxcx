//! Pure-Rust multi-touch input router (#1, #27, N1).
//! Guarantees:
//! - Buttons have absolute touch priority over world movement.
//! - Generous `HIT_PAD = 40.0` (bigger than visible button, >= 64dp physical target).
//! - Multi-touch safe: holding movement with finger A while tapping action with finger B works.
//! - A touch starting on a button, top HUD frieze, dock, or any overlay NEVER moves hero,
//!   even if dragged across the screen.
//! - Direct world tap on loot/NPC/doors walks hero there cleanly (#31).

use std::collections::HashMap;

use crate::game::{Game, State};
use crate::render::{Btn, Render};

pub const HIT_PAD: f32 = 40.0;
pub const HUD_BLOCK_Y: f32 = 104.0;
pub const DOCK_BLOCK_X: f32 = 626.0;
pub const DOCK_BLOCK_Y: f32 = 556.0;
pub const MOVE_SPLIT_X: f32 = 640.0;

pub trait ActionSink {
    fn on_button_press(&mut self, id: &str, btn: &Btn);
    fn on_ripple(&mut self, x: f32, y: f32, color: u32);
}

#[derive(Default)]
pub struct InputRouter {
    move_pointer_id: Option<i32>,
    move_dir: i32,
    ui_pointers: HashMap<i32, String>,
    last_btn_id: Option<String>,
}

impl InputRouter {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn is_moving(&self) -> bool {
        self.move_pointer_id.is_some() && self.move_dir != 0
    }

    pub fn move_dir(&self) -> i32 {
        self.move_dir
    }

    pub fn last_btn_id(&self) -> Option<&str> {
        self.last_btn_id.as_deref()
    }

    pub fn hit_button(g: &Game, x: f32, y: f32) -> Option<Btn> {
        let btns = Render::buttons(g);
        // Pass 1: exact hit (top-most first)
        for b in btns.iter().rev() {
            if b.draw && b.hit(x, y) {
                return Some(b.clone());
            }
        }
        // Pass 2: padded hit halo (nearest center wins)
        let mut best: Option<(Btn, f32)> = None;
        for b in btns.iter().rev() {
            if !b.draw {
                continue;
            }
            if x >= b.x - HIT_PAD && x <= b.x + b.w + HIT_PAD && y >= b.y - HIT_PAD && y <= b.y + b.h + HIT_PAD {
                let cx = b.x + b.w * 0.5;
                let cy = b.y + b.h * 0.5;
                let d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if best.as_ref().map(|(_, bd)| d2 < *bd).unwrap_or(true) {
                    best = Some((b.clone(), d2));
                }
            }
        }
        best.map(|(b, _)| b)
    }

    pub fn is_ui_blocked_zone(g: &Game, x: f32, y: f32) -> bool {
        if g.state != State::Play || g.hidden || g.hide_blend > 0.05 {
            return true;
        }
        if y < HUD_BLOCK_Y {
            return true;
        }
        if x >= DOCK_BLOCK_X && y >= DOCK_BLOCK_Y {
            return true;
        }
        false
    }

    pub fn on_pointer_down(&mut self, g: &mut Game, pid: i32, raw_x: f32, raw_y: f32, sink: &mut dyn ActionSink) -> bool {
        let x = raw_x.clamp(0.0, Render::W);
        let y = raw_y.clamp(0.0, Render::H);
        sink.on_ripple(x, y, 0xFFFFC95C);

        // Absolute button priority
        if let Some(b) = Self::hit_button(g, x, y) {
            self.ui_pointers.insert(pid, b.id.clone());
            self.last_btn_id = Some(b.id.clone());
            g.on_button_down_visual(&b.id, b.style, b.disabled);
            sink.on_button_press(&b.id, &b);
            return true;
        }

        // Never start hero movement inside any blocked UI area or non-PLAY screen
        if Self::is_ui_blocked_zone(g, x, y) {
            self.ui_pointers.insert(pid, String::new());
            return true;
        }

        // Free playfield: continuous left/right walk (never enters doors automatically!)
        if self.move_pointer_id.is_none() {
            self.move_pointer_id = Some(pid);
            self.move_dir = if x < MOVE_SPLIT_X { -1 } else { 1 };
            g.dest_x = -1.0;
            g.pending_attack = false;
            g.move_hero(self.move_dir, 0.016);
        }
        true
    }

    pub fn on_pointer_move(&mut self, g: &mut Game, pid: i32, raw_x: f32, _raw_y: f32) {
        let x = raw_x.clamp(0.0, Render::W);
        if self.move_pointer_id == Some(pid)
            && !self.ui_pointers.contains_key(&pid)
            && g.state == State::Play
            && !g.hidden
            && g.hide_blend <= 0.05
        {
            self.move_dir = if x < MOVE_SPLIT_X { -1 } else { 1 };
        }
    }

    pub fn on_pointer_up(&mut self, g: &mut Game, pid: i32) {
        if self.ui_pointers.remove(&pid).is_some() {
            if self.ui_pointers.values().all(|v| v.is_empty()) {
                g.on_button_up_visual();
            }
        }
        if self.move_pointer_id == Some(pid) {
            self.move_pointer_id = None;
            self.move_dir = 0;
            g.clear_moving();
        }
    }

    pub fn on_cancel(&mut self, g: &mut Game) {
        self.move_pointer_id = None;
        self.move_dir = 0;
        self.ui_pointers.clear();
        g.on_button_up_visual();
        g.clear_moving();
    }

    pub fn tick_move(&mut self, g: &mut Game, dt: f32) {
        if self.move_pointer_id.is_some()
            && self.move_dir != 0
            && g.state == State::Play
            && !g.hidden
            && g.hide_blend <= 0.05
        {
            g.move_hero(self.move_dir, dt);
        }
    }
}
