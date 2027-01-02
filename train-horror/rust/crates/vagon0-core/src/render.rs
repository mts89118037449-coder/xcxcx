//! Diegetic Night Express renderer (1280x720 virtual canvas) producing `Vec<DrawCmd>`.
//! VAGON 0 `1.0+16`:
//! - ZERO squashing anywhere: ALL articulated rig parts (hero, Conductor, enemies 0..4,
//!   dialogue portraits, NPCs, dog, weapons, props) render at 1.000x exact natural aspect ratio
//!   using `RigSpec` + `draw_rig_part` derived directly from `tools/rig_sprites.py`.
//! - 24 painted carriage themes + 13 compartment interiors + exterior coupling (V18)
//!   + living furnace Locomotive screen (V17).
//! - 9 distinct weapon attack motion curves across all 26 weapons & unarmed.
//! - STRICTLY <= 3 visible buttons in PLAY (corridor, compartment, hiding, smoking, coupling,
//!   silence wagon, dream wagon).
//! - Diegetic V1-V20 props & atmosphere: interior weather (V9), brass mirror (V11), decade
//!   radio (V12), breathing/ticking suitcase (V14), samovar/tea stains (V15), microsleep (V16),
//!   visible silence noise rings (V19), dog (V5), companion (V4), autonomous shadow (V20).

use crate::combat::{Combat, INTENT_NAMES, PART_NAMES};
use crate::content;
use crate::draw::DrawCmd;
use crate::game::{
    Enemy, Game, Loot, LootSpot, State, TargetKind, Wagon, BERTH_CORR_X, COMPS, CUBBY_CORR_X,
    DARK_WALL_X, DOOR_X, FUSE_X, KETTLE_CORR_X, LEFT_EXIT_X, LUGGAGE_CORR_X, M_ENTER, M_PUNCH,
    M_SEARCH, M_WINDUP, RADIO_CORR_X, RIGHT_EXIT_X, ROLE_BLOCKER, ROLE_SWARM, ROLE_THROWER,
    SHORTCUT_X, WORLD_W, W_RAIN, W_STATION, W_TUNNEL,
};

pub const TEXT: u32 = 0xFFF8F1E1;
pub const DIM: u32 = 0xFFD9CBB2;
pub const RED: u32 = 0xFFFF6B5E;
pub const GREEN: u32 = 0xFF7FE692;
pub const GOLD: u32 = 0xFFFFD166;
pub const BRASS: u32 = 0xFFD2A24C;
pub const BRASS_BRIGHT: u32 = 0xFFFFE08A;
pub const BRASS_DARK: u32 = 0xFF5E421B;
pub const TEAL: u32 = 0xFF9FE4D6;
pub const ICE: u32 = 0xFFA8DCFF;
pub const PARCH: u32 = 0xF6EDE0C4;
pub const INK: u32 = 0xFF28180E;
pub const INK_BODY: u32 = 0xFF3A2416;
pub const WOOD_DARK: u32 = 0xF51A110B;
pub const WOOD_MID: u32 = 0xF62B1B11;
pub const WOOD_HI: u32 = 0xFA422A1A;
pub const WOOD_DIS: u32 = 0xE618120E;
pub const BTN_GOLD: u32 = 0xF6523514;
pub const BTN_GOLD_HI: u32 = 0xFA754D1D;
pub const BTN_ACT: u32 = 0xF6173B25;
pub const BTN_ACT_HI: u32 = 0xFA245A39;
pub const BTN_ATK: u32 = 0xF6601916;
pub const BTN_ATK_HI: u32 = 0xFA87231F;

const FLOOR_CORR: f32 = 636.0;
const FLOOR_ROOM: f32 = 640.0;
const DOOR_W_CORR: f32 = 138.0;
const DOOR_TOP_CORR: f32 = 291.0;
const DOOR_H_CORR: f32 = 345.0;

const ENEMY_SPRITE: [usize; 5] = [2, 3, 1, 0, 4];

/// Exact slice coordinates from `tools/rig_sprites.py` for enemy rigs e0..e4:
/// `[full_w, full_h, head_h, torso_y0, torso_h, leg_y0, leg_h, leg_b_w, leg_f_x0, leg_f_w, ny, hy, mid]`
#[derive(Copy, Clone)]
struct EnemyRigSpec {
    fw: f32, fh: f32,
    head_h: f32,
    torso_y0: f32, torso_h: f32,
    leg_y0: f32, leg_h: f32,
    leg_b_w: f32,
    leg_f_x0: f32, leg_f_w: f32,
    ny: f32, hy: f32, mid: f32,
    head_sp: &'static str, torso_sp: &'static str,
    leg_b_sp: &'static str, leg_f_sp: &'static str, arm_sp: &'static str,
}

const ENEMY_RIG_SPECS: [EnemyRigSpec; 5] = [
    EnemyRigSpec { fw: 164.0, fh: 248.0, head_h: 58.0, torso_y0: 46.0, torso_h: 103.0, leg_y0: 137.0, leg_h: 111.0, leg_b_w: 90.0, leg_f_x0: 66.0, leg_f_w: 98.0, ny: 52.0, hy: 143.0, mid: 78.0, head_sp: "rig_e0_head", torso_sp: "rig_e0_torso", leg_b_sp: "rig_e0_leg_b", leg_f_sp: "rig_e0_leg_f", arm_sp: "rig_e0_arm" },
    EnemyRigSpec { fw: 102.0, fh: 196.0, head_h: 60.0, torso_y0: 48.0, torso_h: 79.0, leg_y0: 115.0, leg_h: 81.0, leg_b_w: 61.0, leg_f_x0: 41.0, leg_f_w: 61.0, ny: 54.0, hy: 121.0, mid: 51.0, head_sp: "rig_e1_head", torso_sp: "rig_e1_torso", leg_b_sp: "rig_e1_leg_b", leg_f_sp: "rig_e1_leg_f", arm_sp: "rig_e1_arm" },
    EnemyRigSpec { fw: 156.0, fh: 256.0, head_h: 54.0, torso_y0: 42.0, torso_h: 109.0, leg_y0: 139.0, leg_h: 117.0, leg_b_w: 85.0, leg_f_x0: 61.0, leg_f_w: 95.0, ny: 48.0, hy: 145.0, mid: 73.0, head_sp: "rig_e2_head", torso_sp: "rig_e2_torso", leg_b_sp: "rig_e2_leg_b", leg_f_sp: "rig_e2_leg_f", arm_sp: "rig_e2_arm" },
    EnemyRigSpec { fw: 176.0, fh: 268.0, head_h: 57.0, torso_y0: 43.0, torso_h: 108.0, leg_y0: 137.0, leg_h: 131.0, leg_b_w: 107.0, leg_f_x0: 75.0, leg_f_w: 101.0, ny: 50.0, hy: 144.0, mid: 91.0, head_sp: "rig_e3_head", torso_sp: "rig_e3_torso", leg_b_sp: "rig_e3_leg_b", leg_f_sp: "rig_e3_leg_f", arm_sp: "rig_e3_arm" },
    EnemyRigSpec { fw: 132.0, fh: 252.0, head_h: 53.0, torso_y0: 41.0, torso_h: 108.0, leg_y0: 137.0, leg_h: 115.0, leg_b_w: 75.0, leg_f_x0: 51.0, leg_f_w: 81.0, ny: 47.0, hy: 143.0, mid: 63.0, head_sp: "rig_e4_head", torso_sp: "rig_e4_torso", leg_b_sp: "rig_e4_leg_b", leg_f_sp: "rig_e4_leg_f", arm_sp: "rig_e4_arm" },
];

#[derive(Clone, Debug)]
pub struct Btn {
    pub id: String,
    pub label: String,
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    pub draw: bool,
    pub disabled: bool,
    pub style: u8,
}

impl Btn {
    pub fn new(id: impl Into<String>, label: impl Into<String>, x: f32, y: f32, w: f32, h: f32) -> Self {
        Self { id: id.into(), label: label.into(), x, y, w, h, draw: true, disabled: false, style: 0 }
    }
    pub fn style(mut self, s: u8) -> Self { self.style = s; self }
    pub fn disabled(mut self, d: bool) -> Self { self.disabled = d; self }
    pub fn hit(&self, px: f32, py: f32) -> bool {
        px >= self.x && px <= self.x + self.w && py >= self.y && py <= self.y + self.h
    }
}

pub struct Render;

impl Render {
    pub const W: f32 = 1280.0;
    pub const H: f32 = 720.0;

    pub fn wx(g: &Game, world_x: f32) -> f32 {
        if g.comp < 0 && !g.smoking && !g.coupling {
            world_x - g.cam_x
        } else {
            world_x / 1000.0 * Self::W
        }
    }

    /// Exact uniform-scale rig part placement: guarantees `dw / dh == pw / ph` (ZERO squashing!).
    #[allow(clippy::too_many_arguments)]
    fn draw_rig_part(
        o: &mut Vec<DrawCmd>,
        name: &'static str,
        sx: f32, floor_y: f32, bob: f32, s: f32,
        full_w: f32, full_h: f32,
        ox: f32, oy: f32, pw: f32, ph: f32,
        flip: bool, alpha: u8, tint: u32,
        rot_deg: f32, piv_ox: f32, piv_oy: f32,
    ) {
        let x0 = sx - full_w * 0.5 * s;
        let y0 = floor_y - full_h * s - bob;
        let dx = if !flip { x0 + ox * s } else { x0 + (full_w - ox - pw) * s };
        let dy = y0 + oy * s;
        let piv_x = if !flip { x0 + piv_ox * s } else { x0 + (full_w - piv_ox) * s };
        let piv_y = y0 + piv_oy * s;
        o.push(DrawCmd::image_rot_tint(name, dx, dy, pw * s, ph * s, flip, alpha, tint, rot_deg, piv_x, piv_y));
    }

    pub fn window_rect(bg: &str) -> (f32, f32, f32, f32) {
        match bg {
            "bg_comp_kid" => (526.0, 196.0, 240.0, 200.0),
            "bg_comp_wedding" | "bg_comp_chapel" | "bg_comp_luxury" => (525.0, 200.0, 227.0, 217.0),
            "bg_comp_military" | "bg_comp_hospital" | "bg_comp_morgue" => (527.0, 205.0, 225.0, 212.0),
            "bg_comp_burnt" | "bg_comp_prison" => (605.0, 200.0, 243.0, 195.0),
            "bg_comp_coupe_alt" => (528.0, 198.0, 223.0, 216.0),
            "bg_comp_lounge" => (101.0, 198.0, 223.0, 216.0),
            "bg_smoking" => (510.0, 225.0, 258.0, 182.0),
            _ => (529.0, 198.0, 223.0, 216.0),
        }
    }

    pub fn comp_bg(g: &Game) -> &'static str {
        let Some(w) = g.cur() else { return "bg_compartment" };
        if g.comp < 0 { return "bg_compartment"; }
        match w.layout {
            2 => "bg_comp_coupe_alt",
            3 => "bg_comp_lounge",
            _ => {
                let td = &content::THEME_DEFS[w.theme.min(content::THEME_DEFS.len() - 1)];
                if w.theme >= 6 {
                    td.comp_bg
                } else {
                    match w.decor[g.comp as usize] % 16 {
                        3 | 6 | 12 => "bg_comp_kid",
                        5 | 9 | 13 => "bg_comp_wedding",
                        0 | 8 | 14 => "bg_comp_military",
                        4 | 10 | 11 | 15 => "bg_comp_burnt",
                        _ => td.comp_bg,
                    }
                }
            }
        }
    }

    pub fn buttons(g: &Game) -> Vec<Btn> {
        let mut b = Vec::new();
        match g.state {
            State::Menu => {
                if g.has_active_run {
                    b.push(Btn::new("continue", "ПРОДОЛЖИТЬ", 760.0, 290.0, 440.0, 80.0).style(1));
                    b.push(Btn::new("start", if g.meta.wins > 0 { "НОВАЯ ИГРА+" } else { "НОВЫЙ ЗАБЕГ" }, 760.0, 384.0, 440.0, 76.0));
                    b.push(Btn::new("journal", "ЖУРНАЛ", 760.0, 474.0, 214.0, 74.0));
                    b.push(Btn::new("open_settings", "ОПЦИИ", 986.0, 474.0, 214.0, 74.0));
                } else {
                    b.push(Btn::new("start", if g.meta.wins > 0 { "НОВАЯ ИГРА+" } else { "НОВЫЙ ЗАБЕГ" }, 760.0, 336.0, 440.0, 86.0).style(1));
                    b.push(Btn::new("journal", "ЖУРНАЛ", 760.0, 440.0, 214.0, 78.0));
                    b.push(Btn::new("open_settings", "ОПЦИИ", 986.0, 440.0, 214.0, 78.0));
                }
            }
            State::Intro => {
                b.push(Btn::new("go", "ВОЙТИ В ПОЕЗД", 410.0, 574.0, 460.0, 84.0).style(1));
            }
            State::Play => {
                // STRICTLY 3 BUTTONS IN GAMEPLAY (corridor, comp, hiding, smoking, coupling, silence, dream!)
                b.push(Btn::new("pause", "МЕНЮ", 1062.0, 12.0, 204.0, 74.0).style(if g.bleeding || g.hp < 35.0 { 2 } else { 4 }));
                b.push(Btn::new("sec", g.sec_button_label(), 642.0, 594.0, 264.0, 102.0)
                    .style(g.sec_button_style())
                    .disabled(g.sec_button_disabled()));
                b.push(Btn::new("action", g.main_action_label(), 920.0, 590.0, 344.0, 108.0)
                    .style(g.main_action_style())
                    .disabled(!g.main_action_available()));
            }
            State::Combat => {
                match g.c_phase {
                    0 => {
                        let w_sc = content::find_weapon(&g.weapon).stam_cost;
                        b.push(Btn::new("c_attack", "АТАКА", 60.0, 582.0, 360.0, 106.0).style(2).disabled(g.stamina < w_sc));
                        b.push(Btn::new("c_skill", "НАВЫКИ", 460.0, 582.0, 360.0, 106.0).style(1));
                        b.push(Btn::new("c_item", "СУМКА", 860.0, 582.0, 360.0, 106.0).style(3));
                    }
                    1 => {
                        let labels = [0, 1, 2, 3].map(|p| format!("{} · {}%", PART_NAMES[p], Combat::shown_chance(g, p)));
                        b.push(Btn::new("c_p0", &labels[0], 44.0, 538.0, 286.0, 74.0).style(2));
                        b.push(Btn::new("c_p1", &labels[1], 346.0, 538.0, 286.0, 74.0).style(1));
                        b.push(Btn::new("c_p2", &labels[2], 648.0, 538.0, 286.0, 74.0).style(0));
                        b.push(Btn::new("c_p3", &labels[3], 950.0, 538.0, 286.0, 74.0).style(3));
                        b.push(Btn::new("c_back", "НАЗАД", 490.0, 622.0, 300.0, 72.0));
                    }
                    2 => {
                        // 8 realistic skills (incl. V3 True Name) + back
                        let tn_ready = g.c_enemy_idx
                            .and_then(|i| g.cur().and_then(|w| w.enemies.get(i)))
                            .map(|e| e.true_name_idx >= 0 && !e.true_name_used && g.known_true_names.contains(&(e.true_name_idx as usize)))
                            .unwrap_or(false);
                        for (i, sk) in content::COMBAT_SKILLS.iter().enumerate() {
                            let col = i % 4;
                            let row = i / 4;
                            let x = 44.0 + col as f32 * 302.0;
                            let y = 532.0 + row as f32 * 76.0;
                            let dis = match sk.id {
                                "sk_bottle" => g.tool != "bottle",
                                "sk_flash" => g.battery < 12.0,
                                "sk_breath" => g.stamina < 10.0,
                                "sk_adrenaline" => g.adrenaline <= 0,
                                "sk_bandage" => g.bandages <= 0,
                                "sk_shove" => g.stamina < 14.0,
                                "sk_listen" => g.stamina < 5.0,
                                "sk_truename" => !tn_ready || g.sanity < 10.0,
                                _ => false,
                            };
                            b.push(Btn::new(sk.id, format!("{} ({})", sk.name, sk.cost_text), x, y, 288.0, 66.0).style(if sk.id == "sk_truename" && !dis { 2 } else { 1 }).disabled(dis));
                        }
                        b.push(Btn::new("c_back", "НАЗАД", 1040.0, 444.0, 200.0, 66.0));
                    }
                    3 => {
                        b.push(Btn::new("it_food", format!("ЕДА ({})", g.food), 44.0, 538.0, 224.0, 74.0).style(3).disabled(g.food <= 0));
                        b.push(Btn::new("it_med", format!("ЛЕКАРСТВО ({})", g.med), 282.0, 538.0, 240.0, 74.0).style(3).disabled(g.med <= 0));
                        b.push(Btn::new("it_sedative", format!("СЕДАТИВ. ({})", g.sedative), 536.0, 538.0, 240.0, 74.0).style(0).disabled(g.sedative <= 0));
                        b.push(Btn::new("it_vamp", format!("СЫВОРОТ. ({})", g.vamp_serum), 790.0, 538.0, 226.0, 74.0).style(2).disabled(g.vamp_serum <= 0));
                        b.push(Btn::new("it_bat", format!("БАТАРЕЯ ({})", g.batteries), 1030.0, 538.0, 206.0, 74.0).style(1).disabled(g.batteries <= 0 || g.battery >= 95.0));
                        b.push(Btn::new("c_guard", "ЗАЩИТА +16", 120.0, 622.0, 320.0, 72.0).style(0));
                        b.push(Btn::new("c_flee", "БЕЖАТЬ", 480.0, 622.0, 320.0, 72.0).style(2));
                        b.push(Btn::new("c_back", "НАЗАД", 840.0, 622.0, 320.0, 72.0));
                    }
                    _ => {}
                }
            }
            State::Locomotive => {
                // V17 living locomotive negotiation / fight
                b.push(Btn::new("loco_feed", format!("НАКОРМИТЬ (уголь {})", g.coal), 64.0, 504.0, 360.0, 82.0).style(1));
                b.push(Btn::new("loco_bargain", format!("ТОРГ (дыр {})", g.ticket_holes), 460.0, 504.0, 360.0, 82.0).style(3));
                b.push(Btn::new("loco_strike", "УДАРИТЬ ТОПКУ", 856.0, 504.0, 360.0, 82.0).style(2));
                b.push(Btn::new("loco_punch", "ПОСЛЕДНЯЯ ДЫРА", 190.0, 602.0, 420.0, 82.0).style(1));
                b.push(Btn::new("loco_stop", "ОСТАНОВИТЬ / СОЙТИ", 670.0, 602.0, 420.0, 82.0).style(3));
            }
            State::Event => {
                if g.ending_choice {
                    b.push(Btn::new("ev0", if g.true_ending { "Принять все пять" } else { "Принять и остановить" }, 220.0, 444.0, 840.0, 76.0).style(1));
                    b.push(Btn::new("ev1", if g.true_ending { "Сойти на станции" } else { "Бежать в снег" }, 220.0, 530.0, 840.0, 76.0));
                    b.push(Btn::new("ev2", if g.true_ending { "Разорвать расписание" } else { "Остаться навсегда" }, 220.0, 616.0, 840.0, 76.0).style(2));
                } else if let Some(ev) = g.current_event {
                    b.push(Btn::new("ev0", ev.a, 220.0, 482.0, 840.0, 80.0).style(1));
                    b.push(Btn::new("ev1", ev.b, 220.0, 576.0, 840.0, 80.0));
                }
            }
            State::Dialogue => {
                if let Some(w) = g.cur() {
                    if g.active_npc_comp >= 0 && (g.active_npc_comp as usize) < COMPS && w.npc_idx[g.active_npc_comp as usize] >= 0 {
                        let ci = g.active_npc_comp as usize;
                        let ni = w.npc_idx[ci] as usize;
                        let npc = &content::SCENARIO_NPCS[g.scenario.min(4)][ni.min(3)];
                        let traded = w.npc_traded[ci];
                        let has_give = if npc.trade_give == "food" { g.food > 0 } else { g.batteries > 0 };
                        let full = g.dialogue_chars as usize >= g.dialogue_text.chars().count();
                        if !full {
                            b.push(Btn::new("npc_skip", "ПРОПУСТИТЬ", 940.0, 420.0, 290.0, 74.0).style(4));
                        }
                        b.push(Btn::new("npc_ask", "РАССПРОСИТЬ", 48.0, 514.0, 282.0, 78.0).style(1));
                        b.push(Btn::new("npc_trade", if traded { "СДЕЛАНО" } else { "ОБМЕН" }, 348.0, 514.0, 282.0, 78.0).style(if traded { 3 } else { 0 }).disabled(traded || !has_give));
                        b.push(Btn::new("npc_threat", "ПОТРЕБОВАТЬ", 648.0, 514.0, 282.0, 78.0).style(2));
                        b.push(Btn::new("npc_insight", "ПРОЯСНИТЬ", 948.0, 514.0, 282.0, 78.0).style(3).disabled(g.sanity < 70.0));
                        b.push(Btn::new("npc_recruit", "ПОЙДЁМ", 180.0, 608.0, 360.0, 76.0).style(3).disabled(g.pass_trust < 1 || g.companion.is_some()));
                        b.push(Btn::new("npc_leave", "УЙТИ", 740.0, 608.0, 360.0, 76.0));
                    } else {
                        b.push(Btn::new("npc_leave", "УЙТИ", 470.0, 580.0, 340.0, 78.0).style(1));
                    }
                }
            }
            State::Pause => {
                let urgent = g.bleeding || g.hp < 40.0 || g.limp;
                b.push(Btn::new("resume", "ПРОДОЛЖИТЬ", 380.0, 148.0, 520.0, 78.0).style(1));
                b.push(Btn::new("open_backpack", if urgent { "СУМКА (!)" } else { "СУМКА" }, 380.0, 238.0, 520.0, 76.0).style(if urgent { 2 } else { 3 }));
                b.push(Btn::new("rest", "ОТДОХНУТЬ", 380.0, 326.0, 520.0, 74.0).disabled(!g.rest_block_reason().is_empty()));
                b.push(Btn::new("journal", "ЖУРНАЛ", 380.0, 412.0, 252.0, 74.0));
                b.push(Btn::new("open_settings", "ОПЦИИ", 648.0, 412.0, 252.0, 74.0));
                b.push(Btn::new("menu", "В МЕНЮ", 380.0, 502.0, 520.0, 76.0).style(2));
            }
            State::Backpack => {
                b.push(Btn::new("food", format!("ЕДА ({})", g.food), 110.0, 174.0, 330.0, 74.0).disabled(g.food <= 0));
                b.push(Btn::new("med", format!("ЛЕКАРСТВО ({})", g.med), 110.0, 260.0, 330.0, 74.0).disabled(g.med <= 0));
                b.push(Btn::new("sedative", format!("СЕДАТИВ. ({})", g.sedative), 110.0, 346.0, 330.0, 74.0).disabled(g.sedative <= 0));
                b.push(Btn::new("battery", format!("БАТАРЕЯ ({})", g.batteries), 110.0, 432.0, 330.0, 74.0).disabled(g.batteries <= 0 || g.battery >= 95.0));
                b.push(Btn::new("tool", if g.tool.is_empty() { "НЕТ ВЕЩИ" } else { Game::tool_name(&g.tool) }, 476.0, 174.0, 330.0, 74.0).style(if g.tool.is_empty() { 0 } else { 1 }).disabled(g.tool.is_empty()));
                b.push(Btn::new("listen", "СЛУШАТЬ", 476.0, 260.0, 330.0, 74.0).disabled(!g.meta.verbs[0]));
                b.push(Btn::new("lock", if g.door_locked { "ОТПЕРЕТЬ" } else { "ЗАПЕРЕТЬ" }, 476.0, 346.0, 330.0, 74.0).disabled(g.comp < 0 || (!g.meta.verbs[1] && g.tool != "belt")));
                b.push(Btn::new("barricade", "БАРРИКАДА", 476.0, 432.0, 330.0, 74.0).disabled(g.comp < 0 || !g.meta.verbs[4]));
                b.push(Btn::new("mark_chalk", format!("МЕЛ ({})", g.chalk_uses), 110.0, 518.0, 330.0, 68.0).disabled(g.comp < 0 || g.chalk_uses <= 0));
                b.push(Btn::new("tear_ticket", if g.ticket_torn { "БИЛЕТ НАДОР." } else { "ОТОРВ. УГОЛ" }, 476.0, 518.0, 330.0, 68.0).style(2).disabled(g.ticket_torn));
                b.push(Btn::new("back", "НАЗАД", 470.0, 600.0, 340.0, 72.0).style(1));
            }
            State::Journal => {
                let tabs = ["ПАМЯТЬ", "НАВЫКИ", "УРОКИ", "ШТАМПЫ"];
                for (i, &lbl) in tabs.iter().enumerate() {
                    b.push(Btn::new(format!("jtab{}", i), lbl, 118.0 + i as f32 * 264.0, 46.0, 248.0, 74.0)
                        .style(if g.journal_tab == i { 1 } else { 0 }));
                }
                if g.journal_tab == 1 {
                    let un = ["Фонарь", "Шаги", "Рюкзак", "Нервы"];
                    for i in 0..4 {
                        let lv = g.meta.upgrades[i];
                        let cost = 5 + lv * 5;
                        b.push(Btn::new(format!("up{}", i), format!("{} {}/3", un[i], lv), 130.0, 178.0 + i as f32 * 88.0, 460.0, 74.0)
                            .style(if lv >= 3 { 3 } else { 0 }).disabled(lv < 3 && g.meta.tickets < cost));
                    }
                    let vn = ["Слушать", "Запирать", "Дыхание", "Мел", "Баррикада"];
                    for i in 0..5 {
                        let own = g.meta.verbs[i];
                        let cost = content::VERB_COST[i];
                        b.push(Btn::new(format!("verb{}", i), if own { format!("{} (+)", vn[i]) } else { format!("{} · {}", vn[i], cost) }, 676.0, 168.0 + i as f32 * 76.0, 470.0, 68.0)
                            .style(if own { 3 } else { 0 }).disabled(!own && g.meta.tickets < cost));
                    }
                } else if g.journal_tab == 0 && g.true_ending_unlocked() {
                    b.push(Btn::new("wagon0", "ВАГОН 0", 690.0, 492.0, 440.0, 76.0).style(1));
                }
                b.push(Btn::new("back", "НАЗАД", 460.0, 628.0, 360.0, 74.0).style(1));
            }
            State::Settings => {
                b.push(Btn::new("vol_m_dn", "−", 640.0, 162.0, 108.0, 74.0));
                b.push(Btn::new("vol_m_up", "+", 898.0, 162.0, 108.0, 74.0));
                b.push(Btn::new("vol_s_dn", "−", 640.0, 254.0, 108.0, 74.0));
                b.push(Btn::new("vol_s_up", "+", 898.0, 254.0, 108.0, 74.0));
                b.push(Btn::new("vibrate", if g.meta.vibrate { "ВИБРО: ВКЛ" } else { "ВИБРО: ВЫКЛ" }, 274.0, 346.0, 356.0, 76.0).style(if g.meta.vibrate { 3 } else { 2 }));
                b.push(Btn::new("mute", if g.meta.muted { "ЗВУК: ВЫКЛ" } else { "ЗВУК: ВКЛ" }, 650.0, 346.0, 356.0, 76.0).style(if g.meta.muted { 2 } else { 3 }));
                b.push(Btn::new("help", "ПРАВИЛА", 274.0, 438.0, 356.0, 76.0));
                b.push(Btn::new("photo", "ФОТОРЕЖИМ", 650.0, 438.0, 356.0, 76.0));
                if g.audit_unlocked {
                    b.push(Btn::new("audit", "АУДИТ", 480.0, 526.0, 320.0, 72.0).style(3));
                }
                b.push(Btn::new("back", "НАЗАД", 460.0, 614.0, 360.0, 76.0).style(1));
                b.push(Btn::new("ver_tap", "v1.0+16", 1076.0, 626.0, 174.0, 74.0).style(4));
            }
            State::Help => {
                b.push(Btn::new("back", "НАЗАД", 40.0, 622.0, 280.0, 76.0).style(1));
            }
            State::Note => {
                b.push(Btn::new("close_note", "СВЕРНУТЬ", 460.0, 608.0, 360.0, 78.0).style(1));
            }
            State::End => {
                b.push(Btn::new("retry", "ЗАНОВО", 290.0, 574.0, 330.0, 84.0).style(1));
                b.push(Btn::new("menu", "В МЕНЮ", 660.0, 574.0, 330.0, 84.0));
            }
            State::Photo => {
                b.push(Btn::new("photo_exit", "НАЗАД", 1020.0, 618.0, 230.0, 76.0).style(4));
            }
            State::Suicide => {}
        }
        b
    }

    pub fn frame_scene_only(g: &Game) -> Vec<DrawCmd> {
        let mut o = Vec::with_capacity(240);
        Self::world_scene(g, &mut o);
        o
    }

    pub fn frame(g: &Game) -> Vec<DrawCmd> {
        let mut o = Vec::with_capacity(320);

        match g.state {
            State::Menu => Self::menu(g, &mut o),
            State::Intro => Self::intro(g, &mut o),
            State::End => Self::end_screen(g, &mut o),
            State::Help => Self::help_screen(g, &mut o),
            State::Journal => Self::journal_screen(g, &mut o),
            State::Settings => Self::settings_screen(g, &mut o),
            State::Suicide => Self::suicide_screen(g, &mut o),
            State::Locomotive => Self::locomotive_screen(g, &mut o),
            State::Photo => {
                Self::world_scene(g, &mut o);
                Self::r(&mut o, 0.0, 0.0, Self::W, 38.0, 0xCC060403);
                Self::r(&mut o, 0.0, Self::H - 42.0, Self::W, 42.0, 0xCC060403);
                Self::t(&mut o, format!("ФОТОРЕЖИМ · ВАГОН {}", g.wagon), 28.0, 27.0, 18.0, GOLD);
            }
            _ => {
                Self::world_scene(g, &mut o);
                if g.state == State::Play {
                    Self::hud(g, &mut o);
                    Self::dock_frame(g, &mut o);
                } else if g.state == State::Combat {
                    Self::combat_overlay(g, &mut o);
                } else if g.state == State::Dialogue {
                    Self::dialogue_modal(g, &mut o);
                } else if g.state == State::Event {
                    Self::event_modal(g, &mut o);
                } else if g.state == State::Pause {
                    Self::pause_modal(g, &mut o);
                } else if g.state == State::Backpack {
                    Self::backpack_modal(g, &mut o);
                } else if g.state == State::Note {
                    Self::note_scroll(g, &mut o);
                }
            }
        }

        for btn in Self::buttons(g) {
            if btn.draw {
                Self::draw_btn(g, &mut o, &btn);
            }
        }

        // V16: Microsleep eyelid blink overlay
        if g.microsleep_t > 0.0 && g.state == State::Play {
            let p = (g.microsleep_t / 0.36).clamp(0.0, 1.0);
            let lid = (p * 3.14159).sin() * 290.0;
            Self::r(&mut o, 0.0, 0.0, Self::W, lid, 0xEE040304);
            Self::r(&mut o, 0.0, Self::H - lid, Self::W, lid, 0xEE040304);
        }

        if g.active_screamer >= 0 && g.screamer_t > 0.0 {
            Self::screamer_overlay(g, &mut o);
        }

        if g.screen_flash_t > 0.0 {
            Self::r(&mut o, 0.0, 0.0, Self::W, Self::H, g.screen_flash_color);
        }
        for rp in &g.ripples {
            let p = 1.0 - rp.t / rp.max_t.max(0.01);
            let rad = 10.0 + p * 38.0;
            let a = ((1.0 - p) * 140.0) as u32;
            o.push(DrawCmd::round_rect_stroke(rp.x - rad, rp.y - rad, rad * 2.0, rad * 2.0, rad, (a << 24) | (rp.color & 0xFFFFFF), 3.0));
        }

        if g.transition_t > 0.0 {
            let a = ((g.transition_t / 0.45).clamp(0.0, 1.0) * 235.0) as u32;
            Self::r(&mut o, 0.0, 0.0, Self::W, Self::H, (a << 24) | 0x060403);
            if !g.transition_label.is_empty() {
                Self::tser(&mut o, &g.transition_label, 640.0, 368.0, 38.0, (a << 24) | (GOLD & 0xFFFFFF), true);
            }
        }

        o
    }

    // ---------- Helpers ----------
    fn r(o: &mut Vec<DrawCmd>, x: f32, y: f32, w: f32, h: f32, c: u32) { o.push(DrawCmd::rect(x, y, w, h, c)); }
    fn rr(o: &mut Vec<DrawCmd>, x: f32, y: f32, w: f32, h: f32, rad: f32, c: u32) { o.push(DrawCmd::round_rect(x, y, w, h, rad, c)); }
    fn rrs(o: &mut Vec<DrawCmd>, x: f32, y: f32, w: f32, h: f32, rad: f32, c: u32, sw: f32) { o.push(DrawCmd::round_rect_stroke(x, y, w, h, rad, c, sw)); }
    fn t(o: &mut Vec<DrawCmd>, s: impl Into<String>, x: f32, y: f32, sz: f32, c: u32) { o.push(DrawCmd::text(s, x, y, sz, c, false, false)); }
    fn tb(o: &mut Vec<DrawCmd>, s: impl Into<String>, x: f32, y: f32, sz: f32, c: u32) { o.push(DrawCmd::text(s, x, y, sz, c, true, false)); }
    fn tc(o: &mut Vec<DrawCmd>, s: impl Into<String>, x: f32, y: f32, sz: f32, c: u32) { o.push(DrawCmd::text(s, x, y, sz, c, true, true)); }
    fn tser(o: &mut Vec<DrawCmd>, s: impl Into<String>, x: f32, y: f32, sz: f32, c: u32, center: bool) {
        let s = s.into();
        o.push(DrawCmd::text_serif(s.clone(), x + 2.0, y + 3.0, sz, 0xCC000000, true, center));
        o.push(DrawCmd::text_serif(s, x, y, sz, c, true, center));
    }
    fn glow(o: &mut Vec<DrawCmd>, cx: f32, cy: f32, r: f32, rgb: u32, alpha: u32) {
        for i in (1..=3).rev() {
            let rr = r * (i as f32 / 3.0);
            let a = (alpha / (i as u32 + 1)).min(220);
            o.push(DrawCmd::circle(cx, cy, rr, (a << 24) | (rgb & 0xFFFFFF)));
        }
    }

    fn wood_panel(o: &mut Vec<DrawCmd>, x: f32, y: f32, w: f32, h: f32, rad: f32, border: u32) {
        Self::rr(o, x + 3.0, y + 5.0, w, h, rad, 0xAA000000);
        Self::rr(o, x, y, w, h, rad, WOOD_DARK);
        Self::rr(o, x + 4.0, y + 4.0, w - 8.0, h - 8.0, (rad - 3.0).max(2.0), WOOD_MID);
        Self::rrs(o, x, y, w, h, rad, border, 3.0);
        for rx in [x + 11.0, x + w - 11.0] {
            for ry in [y + 11.0, y + h - 11.0] {
                o.push(DrawCmd::circle(rx, ry, 3.4, BRASS_DARK));
                o.push(DrawCmd::circle(rx - 0.6, ry - 0.6, 2.0, BRASS_BRIGHT));
            }
        }
    }

    fn wrap_text(o: &mut Vec<DrawCmd>, s: &str, x: f32, mut y: f32, sz: f32, c: u32, max_chars: usize, lh: f32, serif: bool) {
        for para in s.split('\n') {
            let mut line = String::new();
            for word in para.split_whitespace() {
                if !line.is_empty() && line.chars().count() + 1 + word.chars().count() > max_chars {
                    if serif { o.push(DrawCmd::text_serif(line.clone(), x, y, sz, c, false, false)); }
                    else { o.push(DrawCmd::text(line.clone(), x, y, sz, c, false, false)); }
                    line.clear();
                    y += lh;
                }
                if !line.is_empty() { line.push(' '); }
                line.push_str(word);
            }
            if !line.is_empty() {
                if serif { o.push(DrawCmd::text_serif(line, x, y, sz, c, false, false)); }
                else { o.push(DrawCmd::text(line, x, y, sz, c, false, false)); }
            }
            y += lh;
        }
    }

    fn draw_btn(g: &Game, o: &mut Vec<DrawCmd>, b: &Btn) {
        let pressed = g.pressed_id.as_deref() == Some(b.id.as_str()) && g.btn_press_t > 0.0;
        let bouncing = g.bounce_id.as_deref() == Some(b.id.as_str()) && g.btn_bounce_t > 0.0;
        let scale_d = if pressed { 4.0 } else if bouncing { -2.0 * (g.btn_bounce_t / 0.18).sin() } else { 0.0 };
        let (x, y, w, h) = (b.x + scale_d, b.y + scale_d, b.w - scale_d * 2.0, b.h - scale_d * 2.0);
        let (bg, hi, border, tc) = if b.disabled {
            (WOOD_DIS, WOOD_DIS, 0xFF5A4C3C, 0xFF9E9280)
        } else {
            match b.style {
                1 => (BTN_GOLD, BTN_GOLD_HI, BRASS_BRIGHT, TEXT),
                2 => (BTN_ATK, BTN_ATK_HI, RED, TEXT),
                3 => (BTN_ACT, BTN_ACT_HI, GREEN, TEXT),
                4 => (WOOD_MID, WOOD_HI, BRASS, GOLD),
                _ => (WOOD_MID, WOOD_HI, BRASS, TEXT),
            }
        };
        Self::rr(o, x + 2.0, y + 4.0, w, h, 12.0, 0x99000000);
        Self::rr(o, x, y, w, h, 12.0, bg);
        Self::rr(o, x + 3.0, y + 3.0, w - 6.0, h * 0.42, 9.0, hi);
        Self::rrs(o, x, y, w, h, 12.0, border, if pressed { 4.0 } else { 3.0 });
        for rx in [x + 10.0, x + w - 10.0] {
            o.push(DrawCmd::circle(rx, y + 10.0, 2.2, BRASS_BRIGHT));
            o.push(DrawCmd::circle(rx, y + h - 10.0, 2.2, BRASS_DARK));
        }
        let max_sz = if h >= 100.0 { 28.0 } else if h >= 76.0 { 24.0 } else { 20.0 };
        let chars = b.label.chars().count().max(1) as f32;
        let sz = ((w - 28.0) / (chars * 0.66)).clamp(15.0, max_sz);
        Self::tc(o, &b.label, x + w * 0.5, y + h * 0.5 + sz * 0.36, sz, tc);
    }

    // ---------- Screens ----------
    fn menu(g: &Game, o: &mut Vec<DrawCmd>) {
        o.push(DrawCmd::image("bg_menu_keyart", 0.0, 0.0, Self::W, Self::H, false, 255));
        let pulse = 0.5 + 0.5 * (g.time * 1.4).sin();
        Self::r(o, 0.0, 0.0, 718.0, Self::H, (((18.0 * pulse) as u32) << 24) | 0x221006);
        Self::r(o, 718.0, 0.0, 562.0, Self::H, 0xB80A0605);
        Self::r(o, 718.0, 0.0, 4.0, Self::H, BRASS);
        o.push(DrawCmd::image("logo", 736.0, 34.0, 490.0, 140.0, false, 255));
        Self::tser(o, "Он уже пробил твой билет.", 980.0, 206.0, 26.0, GOLD, true);
        Self::tc(o, "Дойди до локомотива", 980.0, 240.0, 20.0, DIM);
        if g.meta.runs > 0 {
            Self::tc(o, format!("Забегов: {} · Побед: {} · Билетов: {}", g.meta.runs, g.meta.wins, g.meta.tickets), 980.0, 612.0, 17.0, DIM);
        }
        Self::tc(o, "RUST ENGINE · v1.0+16", 980.0, 686.0, 15.0, BRASS);
    }

    fn intro(g: &Game, o: &mut Vec<DrawCmd>) {
        o.push(DrawCmd::image("bg_compartment", 0.0, 0.0, Self::W, Self::H, false, 180));
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0x99060403);
        Self::wood_panel(o, 150.0, 96.0, 980.0, 440.0, 18.0, BRASS_BRIGHT);
        Self::tser(o, g.sc().title, 640.0, 166.0, 42.0, GOLD, true);
        Self::tc(o, g.sc().hero, 640.0, 212.0, 22.0, TEAL);
        Self::wrap_text(o, g.sc().intro, 210.0, 276.0, 25.0, TEXT, 50, 38.0, false);
        Self::tc(o, format!("Вагон {} -> 1 · Вещь: {}", g.start_wagon, g.sc().start_item), 640.0, 496.0, 20.0, GOLD);
    }

    fn world_scene(g: &Game, o: &mut Vec<DrawCmd>) {
        // V18: Exterior swaying coupling scene
        if g.coupling {
            let sway_y = (g.time * 5.2).sin() * 3.0;
            o.push(DrawCmd::image("bg_coupling", 0.0, sway_y, Self::W, Self::H, false, 255));
            if g.gust_active {
                Self::r(o, 0.0, 0.0, Self::W, Self::H, 0x389CC8FF);
                for i in 0..22 {
                    let sx = ((i as f32 * 67.0 - g.time * 740.0) % Self::W + Self::W) % Self::W;
                    let sy = (i as f32 * 41.0 + g.time * 180.0) % Self::H;
                    o.push(DrawCmd::line(sx, sy, sx - 52.0, sy + 14.0, 0xCCDCEEFF, 2.5));
                }
            }
            Self::rr(o, 320.0, 128.0, 640.0, 48.0, 10.0, WOOD_DARK);
            Self::rrs(o, 320.0, 128.0, 640.0, 48.0, 10.0, if g.gust_active { RED } else { ICE }, 2.5);
            Self::tc(o, if g.gust_active { "ПОРЫВ ВЕТРА! ПЕРЕЖДИ" } else { "СЦЕПКА: МОЖНО ПЕРЕХОДИТЬ" }, 640.0, 160.0, 21.0, if g.gust_active { RED } else { ICE });
            Self::hero(g, o, Self::W * 0.5, 622.0 + sway_y);
            return;
        }
        let Some(w) = g.cur() else {
            o.push(DrawCmd::image("bg_corridor", 0.0, 0.0, Self::W, Self::H, false, 255));
            return;
        };
        if g.smoking {
            o.push(DrawCmd::image("bg_smoking", 0.0, 0.0, Self::W, Self::H, false, 255));
            Self::window_fx(g, o, "bg_smoking");
            let left_lbl = format!("< ВАГОН {}", g.smoke_left_wagon.max(1));
            let right_lbl = if g.smoke_right_wagon <= 0 { "ЛОКОМОТИВ >".to_string() } else { format!("ВАГОН {} >", g.smoke_right_wagon) };
            Self::rr(o, 56.0, 146.0, 194.0, 38.0, 8.0, WOOD_DARK);
            Self::rrs(o, 56.0, 146.0, 194.0, 38.0, 8.0, BRASS, 2.0);
            Self::tc(o, left_lbl, 153.0, 172.0, 17.0, TEXT);
            Self::rr(o, 1022.0, 146.0, 198.0, 38.0, 8.0, WOOD_DARK);
            Self::rrs(o, 1022.0, 146.0, 198.0, 38.0, 8.0, GOLD, 2.0);
            Self::tc(o, right_lbl, 1121.0, 172.0, 17.0, GOLD);
            Self::hero(g, o, Self::wx(g, g.display_px), FLOOR_ROOM);
            return;
        }
        let dy = if g.state == State::Combat { -148.0 } else { 0.0 };
        if g.comp >= 0 {
            Self::compartment(g, o, w, dy);
        } else {
            Self::corridor(g, o, w, dy);
        }

        // V9: Interior weather effects
        Self::inner_weather_fx(g, o, w, dy);

        // V4: Companion NPC trailing hero at exact uniform scale (136x215)
        if let Some(comp) = &g.companion {
            if comp.alive && !g.hidden {
                let sp = match comp.sprite_idx {
                    0 => "npc_0", 1 => "npc_1", 2 => "npc_2", 3 => "npc_3", 4 => "npc_4", _ => "npc_5",
                };
                let cx = Self::wx(g, g.display_px - g.facing as f32 * 118.0);
                let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
                let breath = (g.time * 2.0).sin() * 2.0;
                o.push(DrawCmd::oval(cx, floor_y, 44.0, 10.0, 0x77000000));
                o.push(DrawCmd::image(sp, cx - 68.0, floor_y - 215.0 + breath, 136.0, 215.0, g.facing < 0, 255));
            }
        }

        // V5: Dog passenger at exact uniform scale (112x76 -> 106.4x72.2)
        if g.dog_active && !g.dog_lost {
            let dx = Self::wx(g, g.dog_x);
            let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
            let frame_sp = if ((g.time * 5.0) as usize) % 2 == 0 { "npc_dog_0" } else { "npc_dog_1" };
            o.push(DrawCmd::oval(dx, floor_y, 38.0, 8.0, 0x88000000));
            o.push(DrawCmd::image(frame_sp, dx - 53.2, floor_y - 72.2, 106.4, 72.2, g.facing < 0, 255));
            if g.dog_warn_t > 0.0 {
                Self::tc(o, "!", dx, floor_y - 84.0, 26.0, GOLD);
            }
        }

        // Enemies & Bosses (articulated rigs, exact natural AR!)
        for e in &w.enemies {
            if e.dead && e.death_t <= 0.0 { continue; }
            if e.loc != g.comp { continue; }
            Self::draw_enemy(g, o, e, dy);
        }

        // Universal light-toggle entity (N16)
        if g.light_entity_here() && (g.le_flash_t > 0.0 || !g.flashlight) {
            let ex = if g.comp >= 0 {
                match w.light_entity_stage { 1 => 720.0, 2 => 540.0, 3 => 370.0, _ => 760.0 }
            } else { 720.0 };
            let alpha = if g.le_flash_t > 0.0 { (g.le_flash_t * 255.0).clamp(0.0, 255.0) as u8 } else { 95 };
            let sc = 0.85 + w.light_entity_stage as f32 * 0.14;
            let (ew, eh) = (156.0 * sc, 264.0 * sc);
            o.push(DrawCmd::image("light_entity", ex - ew * 0.5, FLOOR_ROOM + dy - eh, ew, eh, true, alpha));
        }

        // V20: Autonomous Shadow ahead of hero at sanity < 38 (full articulated hero rig tinted dark indigo)
        if g.shadow_active && !g.hidden && g.state != State::Combat {
            let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
            Self::hero_rig_draw(g, o, Self::wx(g, g.shadow_x), floor_y, 0x242A40, 148, false);
        }

        // Controller (rare fair event, exact uniform AR, lantern + puncher arm!)
        if !g.smoking && g.m_wagon == g.wagon && g.m_loc == g.comp && g.m_state >= M_ENTER && g.m_state != M_PUNCH {
            Self::draw_controller(g, o, dy);
        }

        // Hero (1.000x exact uniform AR, never squashed, never vanishes!)
        let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
        Self::hero(g, o, Self::wx(g, g.display_px) + g.attack_offset_x, floor_y);

        // V19: Expanding visible concentric noise rings
        for &(nx, ny, age, max_a) in &g.noise_rings {
            let p = (age / max_a.max(0.01)).clamp(0.0, 1.0);
            let rad = 22.0 + p * 180.0;
            let a = ((1.0 - p) * 195.0) as u32;
            o.push(DrawCmd::round_rect_stroke(Self::wx(g, nx) - rad, ny + dy - rad * 0.35, rad * 2.0, rad * 0.7, rad * 0.35, (a << 24) | 0xDDEEFF, 3.0));
        }

        if g.state == State::Play {
            Self::draw_loot_labels(g, o, w);
        }

        Self::lighting_overlay(g, o, w, dy);

        for pt in &g.particles {
            let a = ((pt.t / pt.max_t.max(0.01)).clamp(0.0, 1.0) * 255.0) as u32;
            o.push(DrawCmd::circle(Self::wx(g, pt.x), pt.y + dy, pt.size, (a << 24) | (pt.color & 0xFFFFFF)));
        }
        for fl in &g.floats {
            let a = ((fl.t / fl.max_t.max(0.01)).clamp(0.0, 1.0) * 255.0) as u32;
            Self::tc(o, &fl.text, Self::wx(g, fl.x), fl.y + dy, 26.0, (a << 24) | (fl.color & 0xFFFFFF));
        }
    }

    fn inner_weather_fx(g: &Game, o: &mut Vec<DrawCmd>, w: &Wagon, dy: f32) {
        match w.inner_weather {
            1 => {
                // Leaking rain drops inside carriage
                for i in 0..10 {
                    let rx = (i as f32 * 133.0 + 40.0) % Self::W;
                    let ry = ((g.time * 360.0 + i as f32 * 71.0) % 520.0) + 100.0 + dy;
                    o.push(DrawCmd::line(rx, ry, rx, ry + 18.0, 0x8899C8EE, 2.0));
                }
            }
            2 | 4 => {
                // Creeping frost edge crystals or drifting indoor snow
                Self::r(o, 0.0, 96.0, Self::W, 18.0, 0x2EA8DCFF);
                for i in 0..12 {
                    let sx = (i as f32 * 119.0 + g.time * 48.0) % Self::W;
                    let sy = ((g.time * 62.0 + i as f32 * 53.0) % 520.0) + 100.0 + dy;
                    o.push(DrawCmd::circle(sx, sy, 2.6, 0x99E6F4FF));
                }
            }
            3 => Self::r(o, 0.0, 96.0, Self::W, Self::H - 96.0, 0x16FF7A32),
            5 => Self::r(o, 0.0, 260.0 + dy, Self::W, 380.0, 0x26DCEEFF),
            _ => {}
        }
    }

    fn corridor(g: &Game, o: &mut Vec<DrawCmd>, w: &Wagon, dy: f32) {
        let sway = (g.time * 4.2).sin() * 1.1 + dy;
        let td = &content::THEME_DEFS[w.theme.min(content::THEME_DEFS.len() - 1)];
        o.push(DrawCmd::image(td.corr_bg, -g.cam_x, sway, WORLD_W, Self::H, false, 255));
        Self::r(o, 0.0, 72.0, Self::W, Self::H - 72.0, 0x10000000 | (td.ambient_tint & 0xFFFFFF));

        let tgt = g.resolve_target();
        for i in 0..COMPS {
            let cx = Self::wx(g, DOOR_X[i]);
            if cx < -160.0 || cx > Self::W + 160.0 { continue; }
            let dx0 = cx - DOOR_W_CORR * 0.5;
            let dy0 = DOOR_TOP_CORR + sway;
            let targeted = tgt.kind == TargetKind::Door && tgt.idx == i as i32;
            let rattle = if g.locked_rattle_t > 0.0 && g.locked_rattle_idx == i as i32 { (g.time * 85.0).sin() * 5.0 } else { 0.0 };
            let open_amt = if g.door_anim_t > 0.0 && g.door_anim_kind == 0 && g.door_anim_target == i as i32 {
                ((1.0 - g.door_anim_t / g.door_anim_dur.max(0.01)) * 1.6).clamp(0.0, 1.0)
            } else if g.door_open_t > 0.0 && g.door_open_idx == i as i32 {
                (g.door_open_t / 0.45).clamp(0.0, 1.0)
            } else { 0.0 };
            if open_amt > 0.02 {
                Self::r(o, dx0 + 2.0, dy0 + 2.0, DOOR_W_CORR - 4.0, DOOR_H_CORR - 4.0, ((open_amt * 165.0) as u32) << 24 | 0xFFD990);
            }
            let vis_w = (DOOR_W_CORR * (1.0 - open_amt * 0.85)).max(14.0);
            o.push(DrawCmd::image(td.door_leaf, dx0 + (DOOR_W_CORR - vis_w) + rattle, dy0, vis_w, DOOR_H_CORR, false, 255));
            if targeted && g.state != State::Combat {
                Self::rrs(o, dx0 - 5.0, dy0 - 5.0, DOOR_W_CORR + 10.0, DOOR_H_CORR + 6.0, 4.0, BRASS_BRIGHT, 3.0);
            }
            if g.state != State::Combat {
                Self::rr(o, cx - 58.0, 242.0 + sway, 116.0, 34.0, 6.0, if targeted { BRASS_BRIGHT } else { BRASS });
                Self::rrs(o, cx - 58.0, 242.0 + sway, 116.0, 34.0, 6.0, INK, 2.0);
                Self::tc(o, format!("КУПЕ {}", i + 1), cx, 266.0 + sway, 19.0, INK);
                if w.comp_locked[i] {
                    Self::rr(o, cx - 50.0, 282.0 + sway, 100.0, 24.0, 5.0, 0xF0521616);
                    Self::tc(o, if w.knocked[i] { "ЗАМОК" } else { "СТУЧИ" }, cx, 299.0 + sway, 14.0, RED);
                } else if w.chalk[i] {
                    Self::rr(o, cx - 44.0, 210.0 + sway, 88.0, 24.0, 5.0, 0xE614281C);
                    Self::tc(o, if w.chalk_forged[i] { "ЧУЖ.МЕЛ" } else { "МЕЛ" }, cx, 227.0 + sway, 13.0, if w.chalk_forged[i] { RED } else { GREEN });
                } else if w.tea_state[i] == 1 {
                    // V15 subtle safe tea-stain mark
                    o.push(DrawCmd::oval(cx + 42.0, 354.0 + sway, 10.0, 6.0, 0x886E4822));
                }
            }
        }

        // Painted world props between doors (V11 mirror, V12 radio, V14 suitcase, V15 samovar!)
        if g.state != State::Combat {
            // V11 brass mirror at DARK_WALL_X (850)
            let mx = Self::wx(g, DARK_WALL_X);
            if mx > -90.0 && mx < Self::W + 90.0 {
                o.push(DrawCmd::image("prop_mirror", mx - 28.0, 316.0 + sway, 56.0, 108.0, false, 255));
                if !g.flashlight && !w.dark_wall_read {
                    Self::rr(o, mx - 52.0, 280.0 + sway, 104.0, 28.0, 6.0, WOOD_DARK);
                    Self::rrs(o, mx - 52.0, 280.0 + sway, 104.0, 28.0, 6.0, ICE, 2.0);
                    Self::tc(o, "НАДПИСЬ", mx, 300.0 + sway, 14.0, ICE);
                } else if g.flashlight && !w.mirror_read {
                    Self::rr(o, mx - 50.0, 280.0 + sway, 100.0, 28.0, 6.0, WOOD_DARK);
                    Self::rrs(o, mx - 50.0, 280.0 + sway, 100.0, 28.0, 6.0, if w.mirror_lying { RED } else { BRASS_BRIGHT }, 2.0);
                    Self::tc(o, "ЗЕРКАЛО", mx, 300.0 + sway, 14.0, if w.mirror_lying { RED } else { GOLD });
                }
            }
            // V15 samovar at KETTLE_CORR_X (1190), seated on wall shelf above bottom dock
            let kx = Self::wx(g, KETTLE_CORR_X);
            if kx > -90.0 && kx < Self::W + 90.0 {
                Self::rr(o, kx - 36.0, 566.0 + sway, 72.0, 10.0, 3.0, WOOD_DARK);
                Self::rrs(o, kx - 36.0, 566.0 + sway, 72.0, 10.0, 3.0, BRASS_DARK, 1.5);
                o.push(DrawCmd::image("prop_samovar", kx - 30.0, 472.0 + sway, 60.0, 96.0, false, 255));
                if !w.corr_kettle_done {
                    Self::rr(o, kx - 52.0, 434.0 + sway, 104.0, 28.0, 6.0, WOOD_DARK);
                    Self::rrs(o, kx - 52.0, 434.0 + sway, 104.0, 28.0, 6.0, GOLD, 2.0);
                    Self::tc(o, "КИПЯТОК", kx, 454.0 + sway, 14.0, GOLD);
                }
            }
            // V14 breathing/ticking/claimed suitcase at LUGGAGE_CORR_X (1870)
            let lx = Self::wx(g, LUGGAGE_CORR_X);
            if lx > -90.0 && lx < Self::W + 90.0 && !w.corr_luggage_done {
                let pulse_y = if w.luggage_kind == 1 { (g.time * 2.4).sin() * 2.5 } else { 0.0 };
                let jitter_x = if w.luggage_kind == 2 { (g.time * 40.0).sin() * 1.4 } else { 0.0 };
                o.push(DrawCmd::image("prop_suitcase", lx - 42.0 + jitter_x, 578.0 + sway + pulse_y, 84.0, 58.0, false, 255));
                let lcol = if w.luggage_kind > 0 { RED } else { DIM };
                Self::rr(o, lx - 52.0, 526.0 + sway, 104.0, 28.0, 6.0, WOOD_DARK);
                Self::rrs(o, lx - 52.0, 526.0 + sway, 104.0, 28.0, 6.0, lcol, 2.0);
                Self::tc(o, match w.luggage_kind { 1 => "ДЫШИТ?", 2 => "ТИКАЕТ?", 3 => "ЧУЖОЙ", _ => "БАГАЖ" }, lx, 546.0 + sway, 14.0, lcol);
            }
            // V12 decade radio at RADIO_CORR_X (2890)
            let rx = Self::wx(g, RADIO_CORR_X);
            if rx > -90.0 && rx < Self::W + 90.0 {
                o.push(DrawCmd::image("prop_radio", rx - 38.0, 486.0 + sway, 76.0, 54.0, false, 255));
                if !w.radio_heard {
                    Self::rr(o, rx - 46.0, 448.0 + sway, 92.0, 28.0, 6.0, WOOD_DARK);
                    Self::rrs(o, rx - 46.0, 448.0 + sway, 92.0, 28.0, 6.0, TEAL, 2.0);
                    Self::tc(o, "РАДИО", rx, 468.0 + sway, 14.0, TEAL);
                }
            }

            let corr_props: [(f32, &str, bool, u32); 3] = [
                (BERTH_CORR_X, "ДИВАН", !w.corr_berth_done, TEAL),
                (CUBBY_CORR_X, "ШКАФ", !w.corr_cubby_done, BRASS_BRIGHT),
                (FUSE_X, "ЩИТОК", w.fuse_broken && !w.fuse_fixed, RED),
            ];
            for (wx, lbl, active, col) in corr_props {
                if !active { continue; }
                let sx = Self::wx(g, wx);
                if sx < -90.0 || sx > Self::W + 90.0 { continue; }
                Self::rr(o, sx - 52.0, 344.0 + sway, 104.0, 30.0, 6.0, WOOD_DARK);
                Self::rrs(o, sx - 52.0, 344.0 + sway, 104.0, 30.0, 6.0, col, 2.0);
                Self::tc(o, lbl, sx, 365.0 + sway, 14.0, col);
            }
            if w.shortcut && g.wagon > 1 {
                let sx = Self::wx(g, SHORTCUT_X);
                if sx > -90.0 && sx < Self::W + 90.0 {
                    Self::rr(o, sx - 56.0, 336.0 + sway, 112.0, 30.0, 6.0, WOOD_DARK);
                    Self::rrs(o, sx - 56.0, 336.0 + sway, 112.0, 30.0, 6.0, TEAL, 2.0);
                    Self::tc(o, "ПЕРЕХОД", sx, 357.0 + sway, 14.0, TEAL);
                }
            }
        }

        for l in &w.loot {
            if l.taken || l.comp != -1 || (l.dark_only && g.flashlight && g.battery > 0.0) { continue; }
            Self::draw_loot_item(g, o, l, Self::wx(g, l.x), 544.0 + dy);
        }

        if g.state != State::Combat {
            let r_locked = w.locked && !w.unlocked;
            let r_lbl = if g.wagon == 1 { "ЛОКОМОТИВ >".to_string() } else if r_locked { "ЗАМОК >".to_string() } else { format!("ВАГОН {} >", g.wagon - 1) };
            let r_scr = Self::wx(g, RIGHT_EXIT_X);
            if r_scr <= Self::W - 20.0 {
                Self::rr(o, r_scr - 92.0, 214.0 + sway, 184.0, 44.0, 8.0, WOOD_DARK);
                Self::rrs(o, r_scr - 92.0, 214.0 + sway, 184.0, 44.0, 8.0, if r_locked { RED } else { GOLD }, 2.0);
                Self::tc(o, &r_lbl, r_scr, 243.0 + sway, 18.0, if r_locked { RED } else { GOLD });
            } else {
                Self::rr(o, Self::W - 196.0, 122.0, 184.0, 46.0, 10.0, WOOD_DARK);
                Self::rrs(o, Self::W - 196.0, 122.0, 184.0, 46.0, 10.0, if r_locked { RED } else { BRASS_BRIGHT }, 3.0);
                Self::tc(o, &r_lbl, Self::W - 104.0, 152.0, 18.0, if r_locked { RED } else { GOLD });
            }
            let l_scr = Self::wx(g, LEFT_EXIT_X);
            let l_lbl = if g.wagon < 30 { format!("< ВАГОН {}", g.wagon + 1) } else { "ТУПИК".to_string() };
            if l_scr >= 20.0 {
                Self::rr(o, l_scr - 84.0, 214.0 + sway, 168.0, 44.0, 8.0, WOOD_DARK);
                Self::rrs(o, l_scr - 84.0, 214.0 + sway, 168.0, 44.0, 8.0, BRASS, 2.0);
                Self::tc(o, &l_lbl, l_scr, 243.0 + sway, 18.0, TEXT);
            } else if g.wagon < 30 {
                Self::rr(o, 12.0, 122.0, 168.0, 46.0, 10.0, WOOD_DARK);
                Self::rrs(o, 12.0, 122.0, 168.0, 46.0, 10.0, BRASS, 2.0);
                Self::tc(o, &l_lbl, 96.0, 152.0, 17.0, DIM);
            }
        }
    }

    fn compartment(g: &Game, o: &mut Vec<DrawCmd>, w: &Wagon, dy: f32) {
        let bg = Self::comp_bg(g);
        let mirror = w.layout == 1;
        o.push(DrawCmd::image(bg, 0.0, dy, Self::W, Self::H, mirror, 255));
        Self::window_fx(g, o, bg);
        let ci = g.comp as usize;

        if g.state != State::Dialogue && g.state != State::Combat {
            let ex_scr = Self::wx(g, g.layout_exit_x());
            Self::rr(o, ex_scr - 64.0, 206.0 + dy, 128.0, 36.0, 7.0, WOOD_DARK);
            Self::rrs(o, ex_scr - 64.0, 206.0 + dy, 128.0, 36.0, 7.0, GREEN, 2.0);
            Self::tc(o, "ВЫХОД", ex_scr, 231.0 + dy, 18.0, GREEN);
            // V13: Changing photo badge
            if w.has_photo[ci] && w.photo_views[ci] < 2 {
                let px = Self::wx(g, 360.0);
                Self::rr(o, px - 44.0, 344.0 + dy, 88.0, 26.0, 6.0, WOOD_DARK);
                Self::rrs(o, px - 44.0, 344.0 + dy, 88.0, 26.0, 6.0, GOLD, 2.0);
                Self::tc(o, if w.photo_views[ci] == 0 { "ФОТО" } else { "ФОТО x2" }, px, 362.0 + dy, 13.0, GOLD);
            }
        }

        if w.npc_idx[ci] >= 0 {
            let ni = w.npc_idx[ci] as usize;
            let npc = &content::SCENARIO_NPCS[g.scenario.min(4)][ni.min(3)];
            let name = match npc.sprite_idx {
                0 => "npc_0", 1 => "npc_1", 2 => "npc_2", 3 => "npc_3", 4 => "npc_4", _ => "npc_5",
            };
            let nx = Self::wx(g, 640.0);
            let breath = (g.time * 1.9).sin() * 2.5;
            o.push(DrawCmd::oval(nx, FLOOR_ROOM + dy, 44.0, 10.0, 0x88000000));
            o.push(DrawCmd::image(name, nx - 68.0, FLOOR_ROOM + dy - 215.0 + breath, 136.0, 215.0, true, 255));
        }

        for l in &w.loot {
            if l.taken || l.comp != g.comp || (l.dark_only && g.flashlight && g.battery > 0.0) { continue; }
            let ly = match l.spot {
                LootSpot::UnderBed => 612.0,
                LootSpot::UpperBerth => 318.0,
                LootSpot::Table => 448.0,
                LootSpot::Luggage => 232.0,
                LootSpot::Window => 390.0,
                _ => 592.0,
            } + dy;
            Self::draw_loot_item(g, o, l, Self::wx(g, l.x), ly);
        }

        if g.light_entity_here() {
            Self::tc(o, "ХОЛОД · ОЗОН", 640.0, 132.0 + dy, 18.0, ICE);
        }
    }

    fn window_fx(g: &Game, o: &mut Vec<DrawCmd>, bg: &str) {
        let (wx, wy, ww, wh) = Self::window_rect(bg);
        let mirror = g.comp >= 0 && g.cur().map(|w| w.layout == 1).unwrap_or(false);
        let wx = if mirror { Self::W - wx - ww } else { wx };
        o.push(DrawCmd::ClipPush { x: wx, y: wy, w: ww, h: wh });
        match g.weather {
            W_TUNNEL => {
                Self::r(o, wx, wy, ww, wh, 0xD804060A);
                let lamp_x = wx + ((g.time * 420.0) % (ww + 120.0)) - 60.0;
                Self::glow(o, lamp_x, wy + wh * 0.45, 42.0, 0xFFD97A, 140);
            }
            W_RAIN => {
                for i in 0..18 {
                    let rx = wx + ((i as f32 * 37.0 + g.time * 180.0) % ww);
                    let ry = wy + ((i as f32 * 29.0 + g.time * 420.0) % wh);
                    o.push(DrawCmd::line(rx, ry, rx - 8.0, ry + 20.0, 0x99A8D8FF, 2.0));
                }
            }
            W_STATION => {
                Self::r(o, wx, wy, ww, wh, 0x44FFBE5A);
                let post_x = wx + ((g.time * 520.0) % (ww + 90.0)) - 45.0;
                Self::r(o, post_x, wy, 14.0, wh, 0xCC1B120C);
                Self::glow(o, post_x + 7.0, wy + 40.0, 32.0, 0xFFFFD166, 160);
            }
            _ => {
                for i in 0..16 {
                    let sx = wx + ((i as f32 * 43.0 + g.time * 95.0) % ww);
                    let sy = wy + ((i as f32 * 31.0 + g.time * 110.0) % wh);
                    o.push(DrawCmd::circle(sx, sy, 2.4, 0xCCE8F4FF));
                }
            }
        }
        if !g.flashlight || g.battery <= 0.0 {
            o.push(DrawCmd::image("light_entity", wx + ww * 0.5 - 66.0, wy + 16.0, 132.0, 224.0, false, 130));
        }
        o.push(DrawCmd::ClipPop);
    }

    fn draw_loot_labels(g: &Game, o: &mut Vec<DrawCmd>, w: &Wagon) {
        for l in &w.loot {
            if l.taken || l.comp != g.comp || (l.dark_only && g.flashlight && g.battery > 0.0) { continue; }
            if (g.px - l.x).abs() >= 160.0 { continue; }
            let col = if l.dark_only { ICE } else if l.photosensitive { TEAL } else { GOLD };
            let x = Self::wx(g, l.x);
            let y = if g.comp < 0 { 544.0 } else {
                match l.spot {
                    LootSpot::UnderBed => 612.0,
                    LootSpot::UpperBerth => 318.0,
                    LootSpot::Table => 448.0,
                    LootSpot::Luggage => 232.0,
                    LootSpot::Window => 390.0,
                    _ => 592.0,
                }
            };
            Self::rr(o, x - 62.0, y - 50.0, 124.0, 26.0, 6.0, 0xF018100A);
            Self::rrs(o, x - 62.0, y - 50.0, 124.0, 26.0, 6.0, col, 1.5);
            Self::tc(o, Game::loot_name(&l.kind), x, y - 32.0, 14.0, col);
        }
    }

    fn draw_loot_item(g: &Game, o: &mut Vec<DrawCmd>, l: &Loot, x: f32, y: f32) {
        let pulse = 0.72 + 0.28 * (g.time * 3.8).sin();
        let col = if l.dark_only { ICE } else if l.photosensitive { TEAL } else { GOLD };
        Self::glow(o, x, y, 30.0, col & 0xFFFFFF, (78.0 * pulse) as u32);
        Self::rr(o, x - 16.0, y - 16.0, 32.0, 32.0, 8.0, WOOD_DARK);
        Self::rrs(o, x - 16.0, y - 16.0, 32.0, 32.0, 8.0, col, 2.0);
        Self::tc(o, match l.kind.as_str() {
            "med" | "bandage" => "+",
            "food" => "Е",
            "battery" => "Б",
            "key" => "К",
            "weapon" => "О",
            "gun" => "П",
            "film" => "Ф",
            "coal" => "У",
            "chalk" => "М",
            _ => "★",
        }, x, y + 6.0, 18.0, col);
    }

    /// 9 distinct attack motion curves returning `(arm_rot_deg, arm_extend_px, torso_lean_deg, draw_arc)`.
    fn attack_curve(style: u8, p: f32, dir: f32) -> (f32, f32, f32, bool) {
        match style {
            0 => {
                // Jab / Quick punch
                if p < 0.22 { (-dir * 12.0 * (p / 0.22), -6.0 * (p / 0.22), -dir * 3.0, false) }
                else if p < 0.45 { (dir * 2.0, 22.0 * ((p - 0.22) / 0.23), dir * 8.0, true) }
                else { (dir * 2.0 * (1.0 - p), 22.0 * (1.0 - (p - 0.45) / 0.55), dir * 8.0 * (1.0 - (p - 0.45) / 0.55), false) }
            }
            1 => {
                // Quick diagonal slash
                if p < 0.28 { (-dir * 62.0 * (p / 0.28), 0.0, -dir * 5.0, false) }
                else if p < 0.56 { (dir * (-62.0 + 134.0 * ((p - 0.28) / 0.28)), 8.0, dir * 10.0, true) }
                else { (dir * 72.0 * (1.0 - (p - 0.56) / 0.44), 4.0, dir * 4.0 * (1.0 - p), false) }
            }
            2 => {
                // Overhead cleave (axe/hammer/crowbar)
                if p < 0.36 { (-dir * 115.0 * (p / 0.36), -4.0, -dir * 9.0, false) }
                else if p < 0.62 { (dir * (-115.0 + 193.0 * ((p - 0.36) / 0.26)), 10.0, dir * 15.0, true) }
                else { (dir * 78.0 * (1.0 - (p - 0.62) / 0.38), 6.0, dir * 10.0 * (1.0 - p), false) }
            }
            3 => {
                // Wide horizontal sweep (pipe/sabre/torch)
                if p < 0.30 { (-dir * 84.0 * (p / 0.30), 0.0, -dir * 8.0, false) }
                else if p < 0.62 { (dir * (-84.0 + 168.0 * ((p - 0.30) / 0.32)), 14.0, dir * 12.0, true) }
                else { (dir * 84.0 * (1.0 - (p - 0.62) / 0.38), 4.0, dir * 6.0 * (1.0 - p), false) }
            }
            4 => {
                // Lunging thrust (fork/rod/scissors/poker)
                if p < 0.26 { (-dir * 8.0, -10.0 * (p / 0.26), -dir * 4.0, false) }
                else if p < 0.56 { (dir * 4.0, 28.0 * ((p - 0.26) / 0.30), dir * 14.0, true) }
                else { (0.0, 28.0 * (1.0 - (p - 0.56) / 0.44), dir * 10.0 * (1.0 - p), false) }
            }
            5 => {
                // Ripping upward hook (sickle/hook)
                if p < 0.32 { (dir * 62.0 * (p / 0.32), 0.0, dir * 6.0, false) }
                else if p < 0.62 { (dir * (62.0 - 150.0 * ((p - 0.32) / 0.30)), 10.0, -dir * 6.0, true) }
                else { (-dir * 88.0 * (1.0 - (p - 0.62) / 0.38), 0.0, 0.0, false) }
            }
            6 => {
                // Whip/chain lash (extended arc!)
                if p < 0.34 { (-dir * 128.0 * (p / 0.34), -4.0, -dir * 10.0, false) }
                else if p < 0.60 { (dir * (-128.0 + 162.0 * ((p - 0.34) / 0.26)), 18.0, dir * 10.0, true) }
                else { (dir * 34.0 * (1.0 - (p - 0.60) / 0.40), 0.0, 0.0, false) }
            }
            7 => {
                // Heavy two-handed smash (wrench/brick/ext)
                if p < 0.40 { (-dir * 98.0 * (p / 0.40), -6.0, -dir * 12.0, false) }
                else if p < 0.66 { (dir * (-98.0 + 178.0 * ((p - 0.40) / 0.26)), 12.0, dir * 18.0, true) }
                else { (dir * 80.0 * (1.0 - (p - 0.66) / 0.34), 4.0, dir * 10.0 * (1.0 - p), false) }
            }
            _ => {
                // Ranged aim & recoil kickback (gun/revolver/rifle/crossbow)
                if p < 0.28 { (0.0, 4.0, 0.0, false) }
                else if p < 0.52 { (-dir * 22.0, -10.0, -dir * 6.0, true) }
                else { (-dir * 22.0 * (1.0 - (p - 0.52) / 0.48), 0.0, 0.0, false) }
            }
        }
    }

    fn hero(g: &Game, o: &mut Vec<DrawCmd>, sx: f32, floor_y: f32) {
        Self::hero_rig_draw(g, o, sx, floor_y, 0xFFFFFF, 255, true);
    }

    /// Draws the Hero rig at EXACT uniform scale `S = 240.0 / 211.0 = 1.13744` — ZERO squashing!
    fn hero_rig_draw(g: &Game, o: &mut Vec<DrawCmd>, sx: f32, floor_y: f32, tint: u32, alpha: u8, show_gear: bool) {
        let flip = g.facing < 0;
        let dir = if flip { -1.0 } else { 1.0 };
        let s = 240.0 / 211.0; // Uniform aspect-preserving scale!
        let breath = (g.time * 2.1).sin() * 2.2;
        o.push(DrawCmd::oval(sx, floor_y, 46.0, 10.0, ((alpha as u32 * 150) / 255) << 24));

        // Real physical crouch-crawl under bunk occlusion (UNIFORM scale — ZERO squashing!)
        if show_gear && g.hide_blend > 0.05 {
            let hx = Self::wx(g, g.layout_hide_x());
            let cx = sx + (hx - sx) * g.hide_blend;
            if g.hide_blend > 0.55 {
                // Full-scale prone sprite `rig_hero_under` (240x86 -> 228.0x81.7, exact 1.000x AR!)
                let u_s = 0.95;
                let flip_u = g.cur().map(|w| w.layout == 1 || w.layout == 2).unwrap_or(false);
                o.push(DrawCmd::image_tint("rig_hero_under", cx - 120.0 * u_s, floor_y - 86.0 * u_s, 240.0 * u_s, 86.0 * u_s, flip_u, alpha, tint));
            } else {
                // Articulated knee-bend crouch keeping EVERY part at EXACT natural aspect ratio!
                let cp = (g.hide_blend / 0.55).clamp(0.0, 1.0);
                let drop = cp * 46.0;
                let leg_rot = dir * cp * 30.0;
                let lean = dir * cp * 18.0;
                Self::draw_rig_part(o, "rig_hero_leg_b", cx - dir * 6.0 * cp, floor_y, -drop * 0.52, s, 136.0, 211.0, 0.0, 124.0, 72.0, 87.0, flip, alpha, tint, -leg_rot, 58.0, 130.0);
                Self::draw_rig_part(o, "rig_hero_leg_f", cx + dir * 6.0 * cp, floor_y, -drop * 0.52, s, 136.0, 211.0, 52.0, 124.0, 84.0, 87.0, flip, alpha, tint, leg_rot * 0.72, 74.0, 130.0);
                Self::draw_rig_part(o, "rig_hero_torso", cx, floor_y, -drop * 0.62, s, 136.0, 211.0, 0.0, 44.0, 136.0, 92.0, flip, alpha, tint, lean, 66.0, 130.0);
                let lr = lean.to_radians();
                let neck_dx = (80.0 * s) * lr.sin();
                let neck_dy = (80.0 * s) * (1.0 - lr.cos());
                Self::draw_rig_part(o, "rig_hero_head", cx + neck_dx, floor_y, -drop * 0.62 - neck_dy, s, 136.0, 211.0, 0.0, 0.0, 136.0, 56.0, flip, alpha, tint, lean * 0.55, 74.0, 50.0);
            }
            return;
        }

        // True upright flat-footed idle blended smoothly into striding walk!
        let limp_asym = if g.limp { 0.65 } else { 1.0 };
        let stride = (g.walk_t * 3.4).sin() * g.move_blend;
        let bob = (g.walk_t * 6.8).sin().abs() * 4.5 * g.move_blend + breath * (1.0 - g.move_blend);
        let hurt_lean = if g.hurt_t > 0.0 { -dir * 10.0 * (g.hurt_t / 0.5).clamp(0.0, 1.0) } else { 0.0 };

        let (atk_rot, atk_ext, atk_lean, draw_arc) = if show_gear && g.attack_t > 0.0 {
            let p = 1.0 - g.attack_t / g.attack_dur.max(0.01);
            let wstyle = if g.state == State::Combat { g.last_weapon_anim } else { content::find_weapon(&g.weapon).anim_style };
            Self::attack_curve(wstyle, p, dir)
        } else {
            (0.0, 0.0, 0.0, false)
        };
        let sway_ang = (if g.move_blend < 0.1 { (g.time * 1.1).sin() * 1.4 } else { g.visual_tilt }) + hurt_lean + atk_lean;

        // Smooth crossfade between planted idle legs and striding back/front legs
        let walk_a = (g.move_blend * 4.0).clamp(0.0, 1.0);
        let idle_a = 1.0 - walk_a;
        if idle_a > 0.02 {
            let ia = ((alpha as f32) * idle_a) as u8;
            Self::draw_rig_part(o, "rig_hero_idle_legs", sx, floor_y, 0.0, s, 136.0, 211.0, 0.0, 124.0, 136.0, 87.0, flip, ia, tint, 0.0, 68.0, 130.0);
        }
        if walk_a > 0.02 {
            let wa = ((alpha as f32) * walk_a) as u8;
            Self::draw_rig_part(o, "rig_hero_leg_b", sx, floor_y, 0.0, s, 136.0, 211.0, 0.0, 124.0, 72.0, 87.0, flip, wa, tint, -stride * 22.0, 58.0, 130.0);
            Self::draw_rig_part(o, "rig_hero_leg_f", sx, floor_y, 0.0, s, 136.0, 211.0, 52.0, 124.0, 84.0, 87.0, flip, wa, tint, stride * 22.0 * limp_asym, 74.0, 130.0);
        }

        // Torso & head at 1.000x exact AR
        Self::draw_rig_part(o, "rig_hero_torso", sx, floor_y, bob, s, 136.0, 211.0, 0.0, 44.0, 136.0, 92.0, flip, alpha, tint, sway_ang, 66.0, 130.0);
        let head_look = if show_gear && g.glance_t > 0.0 { g.glance_dir as f32 * 4.0 } else { 0.0 };
        Self::draw_rig_part(o, "rig_hero_head", sx + head_look, floor_y, bob, s, 136.0, 211.0, 0.0, 0.0, 136.0, 56.0, flip, alpha, tint, sway_ang * 0.55, 74.0, 50.0);

        // Alive blinking & tense eye glint on hero face
        if show_gear && ((g.time % 4.3) > 4.16) {
            let ex = sx + head_look + dir * 18.0;
            let ey = floor_y - 211.0 * s - bob + 26.0 * s;
            Self::r(o, ex - 3.0, ey, 6.0, 3.0, 0xFF28180E);
        }

        // Secondary motion: scarf droops gently at idle, trails dynamically while walking!
        let scarf_rot = dir * (-10.0 * (1.0 - g.move_blend) + (g.time * 4.0).sin() * 6.0 * g.move_blend + g.visual_tilt * 2.0);
        Self::draw_rig_part(o, "rig_hero_scarf", sx, floor_y, bob, s, 136.0, 211.0, 5.0, 40.0, 54.0, 31.0, flip, ((alpha as f32) * 0.96) as u8, tint, scarf_rot, 48.0, 48.0);

        if !show_gear { return; }

        // Held weapon (shoulder-anchored arm only in attack/combat) or flashlight (cuff/hand, zero third arm!)
        if g.attack_t > 0.0 || (!g.weapon.is_empty() && g.state == State::Combat) {
            let sh_x = sx - dir * 4.0 + atk_ext * 0.45;
            let sh_y = floor_y - 211.0 * s - bob + 68.0 * s;
            let swing_rot = if g.attack_t > 0.0 {
                atk_rot
            } else {
                dir * (4.0 + stride * 10.0)
            };
            let arm_s = 0.96;
            let arm_w = 64.0 * arm_s;
            let arm_h = 24.0 * arm_s;
            let arm_x = if flip { sh_x - arm_w + 8.0 * arm_s } else { sh_x - 8.0 * arm_s };
            o.push(DrawCmd::image_rot_tint("rig_hero_arm", arm_x, sh_y - 12.0 * arm_s, arm_w, arm_h, flip, alpha, tint, swing_rot, sh_x, sh_y));
            let rad = swing_rot.to_radians();
            let arm_len = 46.0 * arm_s + atk_ext * 0.35;
            let hand_x = sh_x + dir * arm_len * rad.cos();
            let hand_y = sh_y + dir * arm_len * rad.sin();
            let wd = content::find_weapon(&g.weapon);
            let ws = 0.96;
            let (ww, wh) = (wd.nat_w * ws, wd.nat_h * ws);
            let wx0 = if flip { hand_x - ww + 12.0 } else { hand_x - 12.0 };
            o.push(DrawCmd::image_rot_tint(wd.sprite, wx0, hand_y - wh * 0.5, ww, wh, flip, alpha, tint, swing_rot, hand_x, hand_y));
            if draw_arc {
                let wstyle = if g.state == State::Combat { g.last_weapon_anim } else { wd.anim_style };
                if wd.ranged || wstyle == 8 {
                    Self::glow(o, hand_x + dir * ww, hand_y, 30.0, 0xFFE28A, 225);
                    o.push(DrawCmd::Poly {
                        pts: vec![
                            (hand_x + dir * ww, hand_y),
                            (hand_x + dir * (ww + 48.0), hand_y - 18.0),
                            (hand_x + dir * (ww + 48.0), hand_y + 18.0),
                        ],
                        color: 0xAAFFE49C,
                    });
                } else if wstyle == 0 || wstyle == 4 {
                    o.push(DrawCmd::line(hand_x + dir * 6.0, hand_y - 9.0, hand_x + dir * (ww + 34.0), hand_y - 9.0, 0xEEFFF4D0, 3.5));
                    o.push(DrawCmd::line(hand_x + dir * 14.0, hand_y + 7.0, hand_x + dir * (ww + 24.0), hand_y + 7.0, 0xAAFFD98A, 2.5));
                } else {
                    let r_arc = (arm_len + ww * 0.65).max(58.0);
                    let (a0, a1): (f32, f32) = if wstyle == 5 { (56.0, -72.0) } else { (-74.0, 58.0) };
                    let steps = 5usize;
                    for k in 0..steps {
                        let t0 = k as f32 / steps as f32;
                        let t1 = (k + 1) as f32 / steps as f32;
                        let ang0 = (a0 + (a1 - a0) * t0).to_radians();
                        let ang1 = (a0 + (a1 - a0) * t1).to_radians();
                        let x0 = sh_x + dir * r_arc * ang0.cos();
                        let y0 = sh_y + r_arc * ang0.sin();
                        let x1 = sh_x + dir * r_arc * ang1.cos();
                        let y1 = sh_y + r_arc * ang1.sin();
                        let seg_w = 2.0 + (t1 * 3.14159).sin() * 4.5;
                        let alpha_a = (120.0 + (t1 * 3.14159).sin() * 125.0) as u32;
                        o.push(DrawCmd::line(x0, y0, x1, y1, (alpha_a << 24) | 0xFFF2CC, seg_w));
                        if (1..=3).contains(&k) {
                            let ri = r_arc - 10.0;
                            o.push(DrawCmd::line(
                                sh_x + dir * ri * ang0.cos(), sh_y + ri * ang0.sin(),
                                sh_x + dir * ri * ang1.cos(), sh_y + ri * ang1.sin(),
                                0x77FFD188, seg_w * 0.55,
                            ));
                        }
                    }
                }
            }
        } else {
            let hand_x = sx + dir * 24.0;
            let hand_y = floor_y - 128.0 - bob;
            let fl_rot = if g.flash_draw_t > 0.0 {
                let p = g.flash_draw_t / 0.52;
                dir * if g.flash_draw_dir > 0 { 38.0 * p } else { -32.0 * p }
            } else {
                dir * (-4.0 + stride * 6.0)
            };
            o.push(DrawCmd::circle(hand_x - dir * 5.0, hand_y + 1.0, 6.5, 0xFF3E2616));
            o.push(DrawCmd::circle(hand_x, hand_y, 4.0, 0xFFCFA688));
            let fl_sp = if g.flashlight && g.battery > 0.0 { "wpn_flashlight_on" } else { "wpn_flashlight_off" };
            let (fw, fh) = (62.0 * 0.95, 28.0 * 0.95);
            let fx0 = if flip { hand_x - fw + 14.0 } else { hand_x - 14.0 };
            o.push(DrawCmd::image_rot_tint(fl_sp, fx0, hand_y - fh * 0.5, fw, fh, flip, alpha, tint, fl_rot, hand_x, hand_y));
        }
    }

    fn draw_enemy(g: &Game, o: &mut Vec<DrawCmd>, e: &Enemy, dy: f32) {
        let sx = Self::wx(g, e.x);
        if sx < -220.0 || sx > Self::W + 220.0 { return; }
        let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
        let sp_idx = if e.is_boss { content::BOSSES[g.scenario.min(4)].sprite_idx } else { ENEMY_SPRITE[g.scenario.min(4)] };
        let spec = ENEMY_RIG_SPECS[sp_idx.min(4)];
        let rd = &content::ENEMY_ROLES[e.role.min(8) as usize];
        let s = rd.scale * if e.is_boss { 1.0 } else { 1.0 };
        let alpha = if e.dead { ((e.death_t / 0.85).clamp(0.0, 1.0) * 255.0) as u8 } else { 255 };
        let flip = e.facing < 0;
        let dir = if flip { -1.0 } else { 1.0 };
        let mut tint = rd.tint;
        if e.scar_level > 0 { tint = 0xE89494; } // V2 mutated scar tint
        if e.flash_t > 0.0 { tint = 0xFFFFFF; }

        // Mimic unrevealed looks like a real painted passenger NPC!
        if e.disguised && !e.mimic_revealed && !e.dead {
            o.push(DrawCmd::oval(sx, floor_y, 44.0, 10.0, 0x88000000));
            o.push(DrawCmd::image_tint("npc_5", sx - 68.0, floor_y - 215.0, 136.0, 215.0, flip, alpha, 0xE8DDD4));
            return;
        }

        // Species-distinct locomotion & idle character
        let (speed_mul, bob_amp, base_lean) = match sp_idx {
            0 => (1.8, 3.0, dir * 4.0),  // Crash passenger: heavy limp
            1 => (3.8, 7.0, dir * 6.0),  // Daughter: erratic skip
            2 => (2.4, 2.0, 0.0),        // Soldier: stiff stomp
            3 => (1.5, 5.5, -dir * 3.0), // Bride: eerie glide
            _ => (2.0, 2.5, 0.0),        // Double: calm mirror
        };
        let ph = g.time * speed_mul + e.x * 0.015;
        let walk_amt = if e.lunge_t > 0.0 { 0.8 } else { e.move_blend.max(0.18) };
        let stride = ph.sin() * walk_amt;
        let bob = ph.cos().abs() * bob_amp * walk_amt;
        let stagger_lean = if e.stagger_t > 0.0 { -dir * 16.0 } else { 0.0 };
        let lunge = if e.lunge_t > 0.0 { dir * 24.0 } else { 0.0 };
        let death_rot = if e.dead { -dir * (1.0 - e.death_t / 0.85).clamp(0.0, 1.0) * 78.0 } else { 0.0 };
        let y_off = if e.sleeping { -210.0 } else if e.on_rack { -248.0 } else { 0.0 };
        let fy = floor_y + y_off;
        let cx = sx + lunge;

        o.push(DrawCmd::oval(cx, floor_y, spec.fw * 0.36 * s, 10.0, 0x99000000));
        if e.is_boss { Self::glow(o, cx, fy - spec.fh * 0.5 * s, 120.0, 0xFF6B3E, 85); }

        // Swarm spawns 2 flanking ghost-kin silhouettes at exact uniform scale!
        if e.role == ROLE_SWARM && !e.dead {
            for off in [-66.0f32, 66.0] {
                let s2 = s * 0.82;
                let b2 = (ph + off * 0.05).cos().abs() * 5.0;
                Self::draw_rig_part(o, spec.torso_sp, cx + off, fy, b2, s2, spec.fw, spec.fh, 0.0, spec.torso_y0, spec.fw, spec.torso_h, flip, 180, tint, base_lean, spec.mid, spec.hy);
                Self::draw_rig_part(o, spec.head_sp, cx + off, fy, b2, s2, spec.fw, spec.fh, 0.0, 0.0, spec.fw, spec.head_h, flip, 180, tint, base_lean * 0.5, spec.mid, spec.ny);
            }
        }

        // Articulated enemy rig at 1.000x exact AR!
        Self::draw_rig_part(o, spec.leg_b_sp, cx, fy, 0.0, s, spec.fw, spec.fh, 0.0, spec.leg_y0, spec.leg_b_w, spec.leg_h, flip, alpha, tint, -stride * 20.0 + death_rot, spec.mid, spec.hy);
        Self::draw_rig_part(o, spec.leg_f_sp, cx, fy, 0.0, s, spec.fw, spec.fh, spec.leg_f_x0, spec.leg_y0, spec.leg_f_w, spec.leg_h, flip, alpha, tint, stride * 20.0 + death_rot, spec.mid, spec.hy);
        Self::draw_rig_part(o, spec.torso_sp, cx, fy, bob, s, spec.fw, spec.fh, 0.0, spec.torso_y0, spec.fw, spec.torso_h, flip, alpha, tint, base_lean + stagger_lean + death_rot, spec.mid, spec.hy);
        Self::draw_rig_part(o, spec.head_sp, cx, fy, bob, s, spec.fw, spec.fh, 0.0, 0.0, spec.fw, spec.head_h, flip, alpha, tint, (ph * 0.5).sin() * 5.0 + stagger_lean * 0.7 + death_rot, spec.mid, spec.ny);

        // Curved claw/slash arc on active lunge (torso sprites already include painted arms)
        if e.lunge_t > 0.0 && !e.dead {
            let sh_x = cx + dir * 18.0 * s;
            let sh_y = fy - spec.fh * 0.56 * s;
            let r_c = 58.0 * s;
            for k in 0..3 {
                let a0 = (-58.0 + k as f32 * 38.0).to_radians();
                let a1 = (-58.0 + (k + 1) as f32 * 38.0).to_radians();
                o.push(DrawCmd::line(
                    sh_x + dir * r_c * a0.cos(), sh_y + r_c * a0.sin(),
                    sh_x + dir * r_c * a1.cos(), sh_y + r_c * a1.sin(),
                    0xDDFF7B6B, 4.0,
                ));
            }
        }

        // Role telegraph props (Blocker shield gleam, Thrower orb, V2 scar glint)
        if e.role == ROLE_BLOCKER && !e.dead && (e.guard_t > 0.0 || g.c_enemy_guard) {
            Self::rr(o, cx + dir * 38.0, fy - 190.0 * s, 12.0, 120.0 * s, 4.0, 0xCC9AA8B8);
        }
        if e.role == ROLE_THROWER && e.lunge_t > 0.0 {
            Self::glow(o, cx + dir * 72.0, fy - 150.0 * s, 18.0, 0xD6C2FF, 200);
        }
        if e.flash_t > 0.0 {
            let cy = fy - spec.fh * 0.52 * s;
            o.push(DrawCmd::circle(cx, cy, spec.fw * 0.42 * s, 0x48FFF4D0));
            o.push(DrawCmd::line(cx - 28.0, cy - 30.0, cx + 30.0, cy + 28.0, 0xEEFFF5D8, 4.0));
            o.push(DrawCmd::line(cx + 26.0, cy - 26.0, cx - 28.0, cy + 26.0, 0xCCFF7B6B, 3.0));
        }

        // Overhead health bar (never any buttons over monster!)
        if !e.dead && g.state == State::Play {
            let bw = 110.0;
            let hf = (e.hp / e.max_hp.max(1.0)).clamp(0.0, 1.0);
            Self::rr(o, cx - bw * 0.5, fy - spec.fh * s - 24.0, bw, 12.0, 4.0, 0xCC120A08);
            Self::rr(o, cx - bw * 0.5 + 2.0, fy - spec.fh * s - 22.0, (bw - 4.0) * hf, 8.0, 3.0, if e.is_boss { GOLD } else if e.scar_level > 0 { 0xFFFF9E5E } else { RED });
        }
    }

    /// Controller rig (`162x292`, exact uniform scale `S = 304.0 / 292.0 = 1.04110`).
    fn draw_controller(g: &Game, o: &mut Vec<DrawCmd>, dy: f32) {
        let sx = Self::wx(g, g.m_x);
        let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) + dy;
        let flip = g.m_facing < 0;
        let dir = if flip { -1.0 } else { 1.0 };
        let s = 304.0 / 292.0;
        let breath = (g.time * 1.8).sin() * 2.2;
        let stride = (g.m_walk_phase * 3.0).sin() * g.m_move_blend;
        let bob = (g.m_walk_phase * 6.0).sin().abs() * 4.0 * g.m_move_blend + breath * (1.0 - g.m_move_blend);
        let search_lean = if g.m_state == M_SEARCH { (g.time * 2.6).sin() * 6.0 } else { 0.0 };
        o.push(DrawCmd::oval(sx, floor_y, 56.0, 12.0, 0xAA000000));
        // Lantern glow cast ahead (betrays him around corners! #19)
        Self::glow(o, sx + dir * 74.0, floor_y - 140.0, 108.0, if g.m_state == M_WINDUP { 0xFF5238 } else { 0xFF9A36 }, 105);

        Self::draw_rig_part(o, "rig_cond_leg_b", sx, floor_y, 0.0, s, 162.0, 292.0, 0.0, 156.0, 89.0, 136.0, flip, 255, 0xFFFFFF, -stride * 22.0, 66.0, 163.0);
        Self::draw_rig_part(o, "rig_cond_leg_f", sx, floor_y, 0.0, s, 162.0, 292.0, 65.0, 156.0, 97.0, 136.0, flip, 255, 0xFFFFFF, stride * 22.0, 88.0, 163.0);
        Self::draw_rig_part(o, "rig_cond_torso", sx, floor_y, bob, s, 162.0, 292.0, 0.0, 45.0, 162.0, 125.0, flip, 255, 0xFFFFFF, search_lean * 0.5, 82.0, 163.0);
        Self::draw_rig_part(o, "rig_cond_head", sx, floor_y, bob, s, 162.0, 292.0, 0.0, 0.0, 162.0, 59.0, flip, 255, 0xFFFFFF, search_lean, 88.0, 52.0);
        let lantern_rot = dir * (stride * 12.0 + (g.time * 2.5).sin() * 4.0);
        Self::draw_rig_part(o, "rig_cond_lantern", sx, floor_y, bob, s, 162.0, 292.0, 126.0, 86.0, 36.0, 60.0, flip, 255, 0xFFFFFF, lantern_rot, 134.0, 92.0);

        // Ticket-puncher arm extending ONLY during M_WINDUP / M_PUNCH (torso already includes painted coat arm!)
        if g.m_state == M_WINDUP || g.m_state == M_PUNCH {
            let arm_rot = if g.m_state == M_WINDUP { -dir * 48.0 } else { dir * 18.0 };
            let sh_x = sx + dir * 16.0 * s;
            let sh_y = floor_y - 292.0 * s - bob + 82.0 * s;
            let (aw, ah) = (64.0 * s, 24.0 * s);
            let ax = if flip { sh_x - aw + 8.0 * s } else { sh_x - 8.0 * s };
            o.push(DrawCmd::image_rot("rig_cond_arm", ax, sh_y - ah * 0.5, aw, ah, flip, 255, arm_rot, sh_x, sh_y));
        }
    }

    fn lighting_overlay(g: &Game, o: &mut Vec<DrawCmd>, w: &Wagon, dy: f32) {
        let warn = g.monster_warning_level();
        let bat_low = g.battery < 22.0;
        if !g.flashlight || g.battery <= 0.0 {
            let dark_a = if w.anomaly == 3 || w.theme == 5 { 0xBC } else { 0x92 };
            Self::r(o, 0.0, 72.0, Self::W, Self::H - 72.0, (dark_a << 24) | 0x050812);
        } else {
            let flick = if warn > 0.05 {
                let s = (g.time * (18.0 + warn * 26.0)).sin();
                if s > 0.55 { 0.45 } else { 1.0 }
            } else if bat_low {
                0.72 + 0.25 * (g.time * 4.5).sin()
            } else { 1.0 };
            let cone_col = if warn > 0.15 { 0xB8E0FF } else { 0xFFD98A };
            let dir = g.facing as f32;
            let floor_y = if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM };
            let hb = if g.hidden { 1.0 } else { g.hide_blend.clamp(0.0, 1.0) };
            let hx = Self::wx(g, g.display_px + (g.layout_hide_x() - g.display_px) * hb) + dir * (58.0 - 26.0 * hb);
            let hy = floor_y + dy - (128.0 - 90.0 * hb);
            let cone_len = 460.0 - 200.0 * hb;
            let spread_top = 145.0 - 90.0 * hb;
            let spread_bot = 130.0 - 75.0 * hb;
            o.push(DrawCmd::Poly {
                pts: vec![(hx, hy - 14.0), (hx + dir * cone_len, hy - spread_top), (hx + dir * cone_len, hy + spread_bot), (hx, hy + 14.0)],
                color: (((48.0 * flick) as u32) << 24) | cone_col,
            });
            if warn > 0.15 {
                Self::r(o, 0.0, 72.0, Self::W, Self::H - 72.0, (((warn * 52.0) as u32) << 24) | 0x0C2240);
            }
        }
        if g.hidden && g.breath_reserve < 40.0 {
            let a = (((1.0 - g.breath_reserve / 40.0) * 145.0) as u32).min(170);
            Self::r(o, 0.0, 0.0, Self::W, 44.0, (a << 24) | 0x8A1010);
            Self::r(o, 0.0, Self::H - 44.0, Self::W, 44.0, (a << 24) | 0x8A1010);
        }
    }

    fn hud(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, 98.0, 0xEA160E09);
        Self::r(o, 0.0, 96.0, Self::W, 3.0, BRASS);
        let bars: [(&str, f32, u32, f32); 4] = [
            ("ЗД", g.disp_hp, RED, 20.0),
            ("РАС", g.disp_sanity, TEAL, 260.0),
            ("БАТ", g.disp_battery, if g.monster_warning_level() > 0.15 { ICE } else { GOLD }, 500.0),
            ("СИЛ", g.disp_stamina, GREEN, 740.0),
        ];
        for (lbl, val, col, bx) in bars {
            Self::tb(o, lbl, bx, 34.0, 17.0, DIM);
            Self::rr(o, bx + 48.0, 18.0, 162.0, 20.0, 6.0, 0xFF0A0604);
            Self::rr(o, bx + 50.0, 20.0, 158.0 * (val / 100.0).clamp(0.0, 1.0), 16.0, 5.0, col);
            Self::rrs(o, bx + 48.0, 18.0, 162.0, 20.0, 6.0, BRASS_DARK, 1.5);
            Self::tc(o, format!("{}", val.round() as i32), bx + 129.0, 34.0, 14.0, INK);
        }

        let td = g.theme_def();
        let loc_str = if g.coupling {
            "СЦЕПКА".to_string()
        } else if g.smoking {
            "КУРИЛКА".to_string()
        } else if g.comp >= 0 {
            format!("В{}·К{} ({})", g.wagon, g.comp + 1, td.name)
        } else {
            format!("В{}/30 · {}", g.wagon, td.name)
        };
        let hint = if g.msg_t > 0.0 && !g.message.is_empty() {
            g.message.clone()
        } else if g.monster_warning_level() > 0.15 {
            "ФОНАРЬ МИГАЕТ — ГАСИ СВЕТ И ПРЯЧЬСЯ!".to_string()
        } else {
            format!("{} · {} · Дыры: {}/5 · ->", loc_str, content::WEATHER_NAMES[g.weather.min(3) as usize], g.ticket_holes)
        };
        Self::tb(o, hint, 22.0, 74.0, 19.0, if g.monster_warning_level() > 0.15 { ICE } else { TEXT });

        if g.hidden {
            let btxt = if g.breath_exhaust_t > 0.0 { "ВОЗДУХ КОНЧИЛСЯ!" } else { "ЗАПАС ДЫХАНИЯ" };
            Self::rr(o, 22.0, 600.0, 320.0, 34.0, 8.0, WOOD_DARK);
            Self::rr(o, 26.0, 604.0, 312.0 * (g.breath_reserve / 100.0).clamp(0.0, 1.0), 26.0, 6.0,
                if g.breath_exhaust_t > 0.0 { RED } else if g.holding_breath { ICE } else { TEAL });
            Self::rrs(o, 22.0, 600.0, 320.0, 34.0, 8.0, BRASS_BRIGHT, 2.0);
            Self::tc(o, btxt, 183.0, 624.0, 16.0, 0xFF0A0604);
            Self::tc(o, btxt, 182.0, 623.0, 16.0, TEXT);
        }
    }

    fn dock_frame(_g: &Game, o: &mut Vec<DrawCmd>) {
        Self::wood_panel(o, 626.0, 578.0, 646.0, 134.0, 16.0, BRASS);
    }

    fn combat_overlay(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0x66060403);
        Self::wood_panel(o, 24.0, 14.0, 1232.0, 94.0, 12.0, BRASS_BRIGHT);
        let e = g.c_enemy_idx.and_then(|i| g.cur().and_then(|w| w.enemies.get(i)));
        let e_name = if e.map(|x| x.is_boss).unwrap_or(false) {
            format!("{} ({})", content::BOSSES[g.scenario.min(4)].name, content::BOSS_MODIFIERS[g.boss_mod_idx % 12])
        } else {
            let role = e.map(|x| x.role).unwrap_or(0) as usize;
            format!("{} · {}", g.sc().enemy_name, content::ENEMY_ROLES[role.min(8)].name)
        };
        let (ehp, emax) = e.map(|x| (x.hp, x.max_hp)).unwrap_or((1.0, 1.0));
        Self::tb(o, format!("ХОД {} · {}", g.c_turn, e_name), 48.0, 48.0, 20.0, GOLD);
        let intent_str = if Combat::intent_visible(g) { INTENT_NAMES[g.c_intent.min(2) as usize] } else { "???" };
        Self::tb(o, format!("НАМЕРЕНИЕ: {}", intent_str), 48.0, 82.0, 18.0, ICE);
        Self::rr(o, 680.0, 30.0, 540.0, 26.0, 7.0, 0xFF0A0604);
        Self::rr(o, 683.0, 33.0, 534.0 * (ehp / emax.max(1.0)).clamp(0.0, 1.0), 20.0, 5.0, RED);
        Self::tc(o, format!("{}/{}", ehp.max(0.0).ceil() as i32, emax.ceil() as i32), 950.0, 49.0, 17.0, TEXT);
        Self::tb(o, format!("ЗД {}  СИЛ {}  РАС {}", g.hp.round() as i32, g.stamina.round() as i32, g.sanity.round() as i32), 680.0, 86.0, 19.0, GREEN);

        if g.c_phase == 1 {
            let ex = e.map(|x| Self::wx(g, x.x)).unwrap_or(820.0);
            let floor_y = (if g.comp < 0 { FLOOR_CORR } else { FLOOR_ROOM }) - 148.0;
            let pts = [(ex, floor_y - 216.0, 0), (ex, floor_y - 148.0, 1), (ex - 54.0, floor_y - 122.0, 2), (ex, floor_y - 54.0, 3)];
            for (tx, ty, p) in pts {
                let ch = Combat::shown_chance(g, p);
                Self::rr(o, tx - 38.0, ty - 20.0, 76.0, 40.0, 6.0, 0xCC0A180E);
                Self::rrs(o, tx - 38.0, ty - 20.0, 76.0, 40.0, 6.0, GREEN, 2.5);
                Self::tc(o, format!("{}%", ch), tx, ty + 7.0, 18.0, GREEN);
            }
            if g.sanity < 35.0 {
                Self::tc(o, "ПРИЦЕЛ ДРОЖИТ (НИЗКИЙ РАССУДОК)", 640.0, 138.0, 19.0, RED);
            }
        }
        if g.skill_anim_t > 0.0 {
            let col = match g.skill_anim_id {
                "sk_flash" => 0x88FFF6D0, "sk_bottle" => 0xAA8CCAD8,
                "sk_adrenaline" => 0x88FF9E5E, "sk_bandage" => 0x887FE692, _ => 0x669FE4D6,
            };
            Self::glow(o, 640.0, 300.0, 180.0 * (g.skill_anim_t / 0.7).clamp(0.2, 1.0), col & 0xFFFFFF, 120);
        }
        Self::wood_panel(o, 24.0, 496.0, 1232.0, 210.0, 16.0, BRASS);
        Self::tc(o, &g.c_log, 640.0, 520.0, 18.0, TEXT);
    }

    // ---------- V17 Living Locomotive ----------
    fn locomotive_screen(g: &Game, o: &mut Vec<DrawCmd>) {
        o.push(DrawCmd::image("bg_locomotive", 0.0, 0.0, Self::W, Self::H, false, 255));
        let pulse = 0.6 + 0.4 * (g.time * 3.2).sin();
        Self::glow(o, 640.0, 300.0, 210.0 * pulse, 0xFF7A28, (110.0 * pulse) as u32);
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0x70060403);
        Self::wood_panel(o, 90.0, 28.0, 1100.0, 148.0, 16.0, GOLD);
        Self::tser(o, "ЖИВОЙ ЛОКОМОТИВ", 640.0, 78.0, 36.0, GOLD, true);
        Self::tc(o, format!("ПРОЧНОСТЬ: {}/120 · ДОВЕРИЕ: {}/3 · УГОЛЬ: {} · ДЫР: {}/5", g.loco_hp.round() as i32, g.loco_favor, g.coal, g.ticket_holes), 640.0, 118.0, 20.0, TEAL);
        Self::tc(o, &g.loco_log, 640.0, 152.0, 19.0, TEXT);
        // Bottom console framing V17 buttons
        Self::wood_panel(o, 36.0, 482.0, 1208.0, 222.0, 16.0, BRASS);
    }

    // ---------- Staged Film-Frame Branching Dialogue (1.000x undistorted portraits!) ----------
    fn dialogue_modal(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0x88060403);
        let Some(w) = g.cur() else { return };
        if g.active_npc_comp < 0 { return; }
        let ci = g.active_npc_comp as usize;
        let ni = w.npc_idx[ci].max(0) as usize;
        let npc = &content::SCENARIO_NPCS[g.scenario.min(4)][ni.min(3)];
        let sp = match npc.sprite_idx {
            0 => "npc_0", 1 => "npc_1", 2 => "npc_2", 3 => "npc_3", 4 => "npc_4", _ => "npc_5",
        };
        let breath = (g.time * 2.0).sin() * 2.5;
        // Hero dialogue portrait at EXACT uniform scale S = 2.05 (ZERO horizontal squashing!)
        let hs = 2.05;
        o.push(DrawCmd::image("rig_hero_torso", 24.0, 116.0 + 44.0 * hs + breath, 136.0 * hs, 92.0 * hs, false, 255));
        o.push(DrawCmd::image("rig_hero_head", 24.0, 116.0 + breath, 136.0 * hs, 56.0 * hs, false, 255));
        // NPC portrait at EXACT uniform scale S = 1.85 (136x215 -> 251.6x397.8)
        let ns = 1.85;
        o.push(DrawCmd::image(sp, 974.0, 108.0 + breath, 136.0 * ns, 215.0 * ns, true, 255));

        Self::wood_panel(o, 30.0, 360.0, 1220.0, 340.0, 16.0, BRASS_BRIGHT);
        Self::tb(o, format!("{} · {}", npc.name, npc.role), 60.0, 404.0, 22.0, GOLD);
        let shown: String = g.dialogue_text.chars().take(g.dialogue_chars as usize).collect();
        Self::wrap_text(o, &shown, 60.0, 442.0, 22.0, TEXT, 62, 30.0, false);
    }

    fn event_modal(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xB8060403);
        Self::wood_panel(o, 140.0, 110.0, 1000.0, 588.0, 18.0, BRASS_BRIGHT);
        let (title, body) = if g.ending_choice {
            if g.true_ending {
                ("ВАГОН 0".to_string(), g.assembled_wagon_zero_text())
            } else {
                ("ЛОКОМОТИВ".to_string(), "Ты у двери кабины машиниста. Время выбрать конец этой поездки.".to_string())
            }
        } else if let Some(ev) = g.current_event {
            (ev.title.to_string(), ev.text.to_string())
        } else {
            ("СОБЫТИЕ".to_string(), String::new())
        };
        Self::tser(o, &title, 640.0, 174.0, 38.0, GOLD, true);
        Self::wrap_text(o, &body, 210.0, 236.0, 24.0, TEXT, 48, 34.0, false);
    }

    fn pause_modal(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xC8060403);
        Self::wood_panel(o, 320.0, 84.0, 640.0, 536.0, 18.0, BRASS_BRIGHT);
        Self::tser(o, "ПАУЗА", 640.0, 132.0, 34.0, GOLD, true);
        let gear = format!("{} · {}", content::GEAR_COATS[g.coat.min(2)].name, content::GEAR_BOOTS[g.boots.min(2)].name);
        Self::tc(o, gear, 640.0, 600.0, 16.0, DIM);
    }

    fn backpack_modal(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xC8060403);
        Self::wood_panel(o, 70.0, 84.0, 1140.0, 602.0, 18.0, BRASS_BRIGHT);
        Self::tser(o, "СУМКА И НАВЫКИ", 640.0, 138.0, 34.0, GOLD, true);
        Self::tb(o, "СНАРЯЖЕНИЕ", 848.0, 200.0, 22.0, GOLD);
        Self::t(o, format!("Пальто: {}", content::GEAR_COATS[g.coat.min(2)].name), 848.0, 240.0, 19.0, TEXT);
        Self::t(o, format!("Перчатки: {}", content::GEAR_GLOVES[g.gloves.min(2)].name), 848.0, 274.0, 19.0, TEXT);
        Self::t(o, format!("Ботинки: {}", content::GEAR_BOOTS[g.boots.min(2)].name), 848.0, 308.0, 19.0, TEXT);
        let wd = content::find_weapon(&g.weapon);
        Self::t(o, format!("Оружие: {} ({})", wd.name, wd.style), 848.0, 352.0, 19.0, GOLD);
        Self::t(o, format!("Атк +{} · Защ +{} · Уд {}", g.atk_bonus(), g.def_bonus(), g.luck()), 848.0, 386.0, 18.0, TEAL);
        Self::t(o, format!("Ключи: {} · Патр: {} · Бинт: {}", g.keys, g.ammo, g.bandages), 848.0, 422.0, 18.0, DIM);
        Self::t(o, format!("Уголь: {} · Мел: {} · Дыры: {}/5", g.coal, g.chalk_uses, g.ticket_holes), 848.0, 456.0, 18.0, GOLD);
        Self::t(o, format!("Усталость сна: {}%", g.sleep_debt.round() as i32), 848.0, 490.0, 18.0, ICE);
        Self::t(o, format!("Имён: {} · Фото: {}", g.known_true_names.len(), g.photos_compared), 848.0, 524.0, 18.0, TEAL);
    }

    fn note_scroll(g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xB8050403);
        let p = g.note_anim.clamp(0.0, 1.0);
        let sw = 920.0 * (0.25 + 0.75 * p);
        let sx = (Self::W - sw) * 0.5;
        o.push(DrawCmd::image("paper_scroll", sx, 86.0, sw, 510.0, false, 255));
        if p > 0.55 {
            o.push(DrawCmd::text_serif(&g.note_title, 640.0, 182.0, 34.0, INK, true, true));
            Self::wrap_text(o, &g.note_body, 286.0, 248.0, 24.0, INK_BODY, 42, 34.0, true);
        }
    }

    fn journal_screen(g: &Game, o: &mut Vec<DrawCmd>) {
        let slide = g.journal_page_anim * 40.0;
        o.push(DrawCmd::image("journal_book", 0.0, 0.0, Self::W, Self::H, false, 255));
        match g.journal_tab {
            0 => {
                o.push(DrawCmd::text_serif("ПАМЯТЬ ПЯТИ ИСТОРИЙ", 340.0 - slide, 166.0, 24.0, INK, true, true));
                for (i, sc) in content::SCENARIOS.iter().enumerate() {
                    o.push(DrawCmd::text_serif(format!("{}: {}/5", sc.title, g.meta.truth[i]), 136.0 - slide, 224.0 + i as f32 * 56.0, 20.0, INK_BODY, false, false));
                }
                o.push(DrawCmd::text_serif("ОБРЫВКИ БИЛЕТОВ", 940.0 + slide, 166.0, 24.0, INK, true, true));
                o.push(DrawCmd::text_serif(format!("{}", g.meta.tickets), 940.0 + slide, 240.0, 48.0, 0xFF8C2420, true, true));
                o.push(DrawCmd::text_serif(format!("Забегов: {} · Побед: {}", g.meta.runs, g.meta.wins), 940.0 + slide, 294.0, 20.0, INK_BODY, false, true));
                if !g.meta.player_handwriting.is_empty() {
                    Self::wrap_text(o, &g.meta.player_handwriting, 690.0 + slide, 348.0, 19.0, INK_BODY, 28, 28.0, true);
                }
            }
            1 => {
                o.push(DrawCmd::text_serif("УЛУЧШЕНИЯ", 360.0 - slide, 160.0, 24.0, INK, true, true));
                o.push(DrawCmd::text_serif("НАВЫКИ", 910.0 + slide, 152.0, 24.0, INK, true, true));
            }
            2 => {
                o.push(DrawCmd::text_serif("УРОКИ СМЕРТЕЙ", 340.0 - slide, 166.0, 24.0, INK, true, true));
                if g.meta.learned_hints.is_empty() {
                    Self::wrap_text(o, "Пока здесь пусто. Каждая смерть оставляет подсказку.", 136.0 - slide, 224.0, 20.0, INK_BODY, 26, 30.0, true);
                } else {
                    for (i, h) in g.meta.learned_hints.iter().take(5).enumerate() {
                        Self::wrap_text(o, h, 136.0 - slide, 214.0 + i as f32 * 64.0, 16.0, INK_BODY, 34, 21.0, true);
                    }
                }
                o.push(DrawCmd::text_serif("ПРАВИЛА СВЕТА", 940.0 + slide, 162.0, 24.0, INK, true, true));
                for (i, rule) in content::LIGHT_REASONS.iter().enumerate() {
                    Self::wrap_text(o, rule, 694.0 + slide, 196.0 + i as f32 * 39.0, 13.0, INK_BODY, 44, 16.0, true);
                }
            }
            _ => {
                o.push(DrawCmd::text_serif("ШТАМПЫ ПОЕЗДА", 340.0 - slide, 166.0, 24.0, INK, true, true));
                for (i, st) in content::JOURNAL_STAMPS.iter().enumerate() {
                    let got = g.meta.stamps[i];
                    let cx = 180.0 + (i % 2) as f32 * 220.0;
                    let cy = 266.0 + (i / 2) as f32 * 108.0;
                    Self::rrs(o, cx - 90.0, cy - 30.0, 180.0, 60.0, 12.0, if got { 0xFF8C2420 } else { 0xFF9C8B74 }, 3.0);
                    o.push(DrawCmd::text_serif(*st, cx, cy + 7.0, 16.0, if got { 0xFF8C2420 } else { 0xFF9C8B74 }, true, true));
                }
                o.push(DrawCmd::text_serif("ПРАВИЛА КОНТРОЛЁРА", 948.0 + slide, 166.0, 23.0, INK, true, true));
                for (i, rule) in content::CONTROLLER_RULES.iter().enumerate() {
                    Self::wrap_text(o, rule, 706.0 + slide, 214.0 + i as f32 * 64.0, 15.5, INK_BODY, 31, 21.0, true);
                }
            }
        }
    }

    fn settings_screen(g: &Game, o: &mut Vec<DrawCmd>) {
        o.push(DrawCmd::image("bg_corridor", 0.0, 0.0, Self::W, Self::H, false, 140));
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xBB060403);
        Self::wood_panel(o, 220.0, 68.0, 840.0, 634.0, 18.0, BRASS_BRIGHT);
        Self::tser(o, "НАСТРОЙКИ", 640.0, 126.0, 38.0, GOLD, true);
        Self::tb(o, "МУЗЫКА", 280.0, 208.0, 26.0, TEXT);
        Self::tc(o, format!("{}%", (g.meta.music_vol * 100.0).round() as i32), 823.0, 208.0, 28.0, GOLD);
        Self::tb(o, "ЗВУКИ", 280.0, 300.0, 26.0, TEXT);
        Self::tc(o, format!("{}%", (g.meta.sfx_vol * 100.0).round() as i32), 823.0, 300.0, 28.0, GOLD);
    }

    fn help_screen(_g: &Game, o: &mut Vec<DrawCmd>) {
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xF5120B08);
        Self::wood_panel(o, 60.0, 44.0, 1160.0, 560.0, 18.0, BRASS_BRIGHT);
        Self::tser(o, "КАК ИГРАТЬ", 640.0, 102.0, 38.0, GOLD, true);
        let lines = [
            "• Вперёд к локомотиву — всегда ВПРАВО. Удерживай левую/правую половину экрана.",
            "• Ходьба никогда сама не заходит в двери — нажимай большую кнопку справа внизу.",
            "• Когда фонарь мигает СИНИМ — идёт Контролёр: гаси свет и прячься под полку.",
            "• Ищи истинные имена в библиотеке, фото и радио — они ослабляют врагов в бою!",
            "• 24 темы вагонов меняют правила (лёд, вода, морг, часовня, котельная, Тишина, Сон).",
            "• На сцепке пережидай порывы ветра; в локомотиве торгуйся, корми топку или бей.",
            "• Не доводи рассудок до нуля — при <38 выходит твоя тень; при 0 наступает финал.",
        ];
        for (i, l) in lines.iter().enumerate() {
            Self::t(o, *l, 106.0, 174.0 + i as f32 * 56.0, 21.0, TEXT);
        }
    }

    fn suicide_screen(g: &Game, o: &mut Vec<DrawCmd>) {
        let p = 1.0 - (g.suicide_t / 3.6).clamp(0.0, 1.0);
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xFF060405);
        o.push(DrawCmd::image("bg_corridor", 0.0, 0.0, Self::W, Self::H, false, ((1.0 - p) * 180.0) as u8));
        Self::r(o, 0.0, 0.0, Self::W, Self::H, ((p * 230.0) as u32) << 24 | 0x220406);
        Self::tser(o, "РАССУДОК ИССЯК", 640.0, 280.0, 46.0, RED, true);
        Self::tc(o, "За дверью тамбура тихо. Ты открываешь её в ночь.", 640.0, 356.0, 26.0, TEXT);
        if p > 0.35 {
            o.push(DrawCmd::image("screamer_face", 384.0, 140.0, 512.0, 384.0, false, ((p - 0.35) * 200.0).min(180.0) as u8));
        }
    }

    fn screamer_overlay(g: &Game, o: &mut Vec<DrawCmd>) {
        let idx = g.active_screamer.max(0) as usize % content::SCREAMERS.len();
        let sc = &content::SCREAMERS[idx];
        let a = ((g.screamer_t / 1.45).clamp(0.0, 1.0) * 255.0) as u32;
        Self::r(o, 0.0, 0.0, Self::W, Self::H, (a.max(235).min(248) << 24) | 0x140203);
        let jx = (g.time * 95.0).sin() * 14.0;
        let jy = (g.time * 82.0).cos() * 10.0;
        match sc.visual {
            0 | 4 => o.push(DrawCmd::image("screamer_face", 312.0 + jx, 70.0 + jy, 656.0, 492.0, false, a.min(255) as u8)),
            1 | 5 => o.push(DrawCmd::image("screamer_face", 384.0 + jx, 110.0 + jy, 512.0, 384.0, true, a.min(240) as u8)),
            2 => o.push(DrawCmd::image("light_entity", 480.0 + jx, 40.0, 320.0, 540.0, false, a.min(245) as u8)),
            _ => {
                Self::glow(o, 520.0 + jx, 300.0, 62.0, 0xFF3333, a);
                Self::glow(o, 760.0 + jx, 300.0, 62.0, 0xFF3333, a);
                o.push(DrawCmd::circle(520.0 + jx, 300.0, 18.0, 0xFFFFFFFF));
                o.push(DrawCmd::circle(760.0 + jx, 300.0, 18.0, 0xFFFFFFFF));
            }
        }
        Self::tser(o, sc.title, 640.0, 594.0, 42.0, RED, true);
        if !g.screamer_cost.is_empty() {
            Self::tc(o, &g.screamer_cost, 640.0, 646.0, 26.0, GOLD);
        }
    }

    fn end_screen(g: &Game, o: &mut Vec<DrawCmd>) {
        if g.won {
            o.push(DrawCmd::image("bg_locomotive", 0.0, 0.0, Self::W, Self::H, false, 220));
        } else {
            o.push(DrawCmd::image("bg_corridor", 0.0, 0.0, Self::W, Self::H, false, 120));
        }
        Self::r(o, 0.0, 0.0, Self::W, Self::H, 0xBB060403);
        Self::wood_panel(o, 150.0, 88.0, 980.0, 456.0, 18.0, if g.won { GOLD } else { RED });
        Self::tser(o, &g.end_title, 640.0, 156.0, 44.0, if g.won { GOLD } else { RED }, true);
        Self::wrap_text(o, &g.end_text, 206.0, 220.0, 23.0, TEXT, 50, 32.0, false);
        Self::tc(o, format!("Вагонов: {} · Фрагм: {} · Боёв: {} · Имён: {} · Билетов: +{}", g.wagons_passed, g.memories, g.combats_won, g.known_true_names.len(), g.tickets_earned), 640.0, 512.0, 19.0, GOLD);
    }
}
