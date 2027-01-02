//! Turn-based Fallout VATS combat engine (N14, N15, N22, N23, N24, N29).
//! Aimed shots at Head / Torso / Arms / Legs with visible hit % (lying at sanity < 35),
//! crits, JRPG turn economy (items & skills cost your turn), pressure-vs-pressure duel,
//! 7 realistic animated skills, and adaptive scenario bosses.

use crate::content;
use crate::game::{Enemy, Game, State, E_ALERT, E_DEATH, E_IDLE, E_STAGGER, E_STRIKE};

pub const PART_NAMES: [&str; 4] = ["ГОЛОВА", "ТУЛОВИЩЕ", "РУКИ", "НОГИ"];
pub const BASE_CHANCE: [i32; 4] = [54, 86, 70, 74];
pub const DMG_MULT: [f32; 4] = [1.8, 1.0, 0.6, 0.7];
pub const INTENT_NAMES: [&str; 3] = ["УДАР", "ТЯЖЁЛЫЙ", "ЗАЩИТА"];
pub const AIM_STAMINA: f32 = 12.0;

pub struct Combat;

impl Combat {
    fn enemy(g: &Game) -> Option<&Enemy> {
        let ei = g.c_enemy_idx?;
        g.cur()?.enemies.get(ei)
    }

    fn enemy_mut(g: &mut Game) -> Option<&mut Enemy> {
        let ei = g.c_enemy_idx?;
        g.wagons.get_mut(&g.wagon)?.enemies.get_mut(ei)
    }

    pub fn enter(g: &mut Game, enemy_idx: usize, player_first: bool) {
        if g.state != State::Play {
            return;
        }
        let Some(w) = g.wagons.get_mut(&g.wagon) else { return };
        let Some(e) = w.enemies.get_mut(enemy_idx) else { return };
        if e.dead { return; }
        let ex = e.x;
        let eloc = e.loc;
        let is_boss = e.is_boss;
        e.sleeping = false;
        e.disguised = false;
        e.on_rack = false;
        e.windup = 0.0;
        e.facing = if g.px >= ex { 1 } else { -1 };
        e.set_anim_state(E_IDLE, 0.4);

        g.c_enemy_idx = Some(enemy_idx);
        g.c_enemy_loc = eloc;
        g.c_turn = 1;
        g.c_stun = 0;
        g.c_blind = 0;
        g.c_dodge_buff = 0;
        g.c_adren = 0;
        g.c_vamp = 0;
        g.c_leg_slow = 0;
        g.c_arm_weak = 0;
        g.c_listen = false;
        g.c_guard_up = false;
        g.c_enemy_guard = false;
        g.c_flee_fail = false;
        g.c_last_part = -1;
        g.c_last_hit = false;
        g.c_last_crit = false;
        g.dest_x = -1.0;
        g.pending_attack = false;
        g.moving = false;
        g.vx = 0.0;
        g.facing = if ex >= g.px { 1 } else { -1 };
        g.combats_started += 1;

        Self::roll_intent(g);
        Self::update_pressure(g);
        g.set_state(State::Combat);
        g.sfx(if is_boss { "monster_warn" } else { "windup" });
        g.vibrate_ms = 42;
        g.c_log = if is_boss {
            content::BOSSES[g.scenario.min(4)].taunt.to_string()
        } else if player_first {
            "Твой ход: выбери цель, навык или сумку.".to_string()
        } else {
            format!("{} атакует первым!", g.sc().enemy_name)
        };
        if player_first {
            g.c_phase = 0;
            g.c_t = 0.0;
        } else {
            g.c_phase = 5;
            g.c_t = 0.55;
        }
    }

    pub fn hit_chance(g: &Game, part: usize) -> i32 {
        let mut c = BASE_CHANCE[part.min(3)];
        if g.flashlight && g.battery > 0.0 { c += 6; }
        if g.c_listen { c += 20; }
        if g.c_blind > 0 { c += 15; }
        if g.c_stun > 0 { c += 10; }
        if g.stamina < 30.0 { c -= 10; }
        if g.hurt_hand { c -= 5; if part == 2 { c -= 10; } }
        if g.limp { c -= 4; }
        if g.scenario == 2 { c -= 12; }
        if g.scenario == 4 && part == 0 { c -= 6; }
        if g.sanity >= 70.0 { c += 4; }
        c.clamp(5, 95)
    }

    /// Low sanity (<35) distorts displayed hit chances by up to ±18% (N34/N35).
    pub fn shown_chance(g: &Game, part: usize) -> i32 {
        let real = Self::hit_chance(g, part);
        if g.sanity >= 35.0 {
            return real;
        }
        let seed = (g.c_turn * 31 + part as i32 * 17 + g.scenario as i32 * 7).rem_euclid(37);
        let off = (seed % 19) - 9;
        (real + off * 2).clamp(1, 99)
    }

    pub fn crit_chance(g: &Game) -> i32 {
        let mut c = 8 + (g.luck() as f32 * 0.7).round() as i32;
        if g.c_listen { c += 15; }
        if g.c_blind > 0 { c += 5; }
        c.clamp(1, 60)
    }

    pub fn base_damage(g: &Game) -> f32 {
        let mut d = if g.weapon.is_empty() { 10.0 } else { g.weapon_dmg as f32 };
        d += g.atk_bonus() as f32;
        if g.hurt_hand { d *= 0.75; }
        if g.c_adren > 0 { d *= 1.45; }
        d
    }

    pub fn enemy_damage(g: &Game, heavy: bool) -> i32 {
        let Some(e) = Self::enemy(g) else { return 8 };
        let mut d = e.dmg * if heavy { 1.55 } else { 1.0 };
        if g.scenario == 3 { d *= 1.15; }
        if g.scenario == 2 { d *= 0.85; }
        if g.c_arm_weak > 0 { d *= 0.65; }
        if g.c_guard_up { d *= 0.50; }
        d -= g.def_bonus() as f32 * 0.7;
        d *= 1.0 - 0.05 * g.meta.upgrades[3] as f32;
        d.round().max(1.0) as i32
    }

    pub fn intent_visible(g: &Game) -> bool {
        g.c_listen || g.sanity >= 50.0
    }

    pub fn update_pressure(g: &mut Game) {
        let ef = Self::enemy(g).map(|e| (e.hp / e.max_hp.max(1.0)).clamp(0.0, 1.0)).unwrap_or(0.5);
        g.c_pressure = (0.35 + 0.40 * (1.0 - g.hp / 100.0) + 0.25 * ef).clamp(0.0, 1.0);
    }

    fn roll_intent(g: &mut Game) {
        let r = g.rng.next_f32();
        let (guard, mut heavy) = match g.scenario {
            0 => (0.30, 0.16),
            1 => (0.06, 0.24),
            2 => (0.10, 0.08),
            3 => (0.08, 0.36),
            _ => (0.20, 0.22),
        };
        if let Some(e) = Self::enemy(g) {
            if e.kind == 1 || e.is_boss { heavy += 0.10; }
        }
        g.c_intent = if r < guard { 2 } else if r < guard + heavy { 1 } else { 0 };
    }

    pub fn handle(g: &mut Game, id: &str) -> bool {
        if g.state != State::Combat || g.c_enemy_idx.is_none() {
            return false;
        }
        if g.c_phase >= 4 {
            return true;
        }
        g.sfx("vats_lock");
        match id {
            "c_attack" => {
                if g.stamina < AIM_STAMINA {
                    Self::deny(g, "Мало сил! Выбери «ЗАЩИТА» в сумке или отдышись.");
                    return true;
                }
                g.c_phase = 1;
                true
            }
            "c_skill" => { g.c_phase = 2; true }
            "c_item" => { g.c_phase = 3; true }
            "c_back" => { g.c_phase = 0; true }
            "c_guard" => {
                g.c_guard_up = true;
                g.stamina = (g.stamina + 16.0).min(100.0);
                g.c_log = "Ты закрылся и перевёл дух (+16 сил).".into();
                g.float_text(g.px, 290.0, "ЗАЩИТА +16", 0xFFA8DCFF);
                g.set_anim("block", 0.5);
                g.sfx("block");
                Self::end_player_turn(g);
                true
            }
            "c_flee" => Self::flee(g),
            "c_p0" => { Self::player_attack(g, 0); true }
            "c_p1" => { Self::player_attack(g, 1); true }
            "c_p2" => { Self::player_attack(g, 2); true }
            "c_p3" => { Self::player_attack(g, 3); true }
            _ if id.starts_with("sk_") => Self::skill(g, id),
            _ if id.starts_with("it_") => Self::item(g, id),
            _ => false,
        }
    }

    fn deny(g: &mut Game, why: &str) {
        g.sfx("no");
        g.c_log = why.to_string();
        g.msg(why);
    }

    fn player_attack(g: &mut Game, part: usize) {
        if g.stamina < AIM_STAMINA {
            Self::deny(g, "Мало сил для удара.");
            g.c_phase = 0;
            return;
        }
        g.stamina -= AIM_STAMINA;
        g.noise += 0.8;
        g.c_last_part = part as i32;
        let chance = Self::hit_chance(g, part);
        let hit = g.rng.next_i32(100) < chance;
        let ranged = content::find_weapon(&g.weapon).ranged && g.gun && g.ammo > 0;
        if ranged {
            g.ammo -= 1;
            g.muzzle_t = 0.18;
            g.sfx("gun");
        }
        g.attack_dur = 0.44;
        g.attack_t = 0.44;
        g.c_last_hit = hit;
        g.c_last_crit = false;

        let facing = g.facing;
        if !hit {
            g.sfx("miss");
            if let Some(e) = Self::enemy_mut(g) {
                let ex = e.x;
                e.vx += -facing as f32 * 50.0;
                g.float_text(ex, 260.0, "ПРОМАХ", 0xFFCFC7B8);
            }
            g.c_log = format!("Мимо в «{}» ({}%).", PART_NAMES[part].to_lowercase(), chance);
        } else {
            let crit = g.rng.next_i32(100) < Self::crit_chance(g);
            let mut dmg = Self::base_damage(g) * DMG_MULT[part] * if crit { 1.75 } else { 1.0 };
            if g.c_enemy_guard {
                dmg *= 0.5;
                g.c_enemy_guard = false;
            }
            // Adaptive boss counters repeated same-part attacks
            let boss_block = Self::enemy_mut(g).map(|e| {
                if e.is_boss {
                    if e.last_hit_part == part as i32 {
                        e.same_part_hits += 1;
                        if e.same_part_hits >= 2 { return true; }
                    } else {
                        e.last_hit_part = part as i32;
                        e.same_part_hits = 1;
                    }
                }
                false
            }).unwrap_or(false);
            if boss_block {
                dmg *= 0.55;
            }
            let d = dmg.round().max(1.0) as i32;
            let vamp_heal = if g.c_vamp > 0 { (d as f32 * 0.35).round().max(2.0) } else { 0.0 };
            if vamp_heal > 0.0 {
                g.hp = (g.hp + vamp_heal).min(100.0);
            }
            let ex = if let Some(e) = Self::enemy_mut(g) {
                e.hp -= d as f32;
                e.flash_t = 0.32;
                e.stagger_t = 0.5;
                e.set_anim_state(E_STAGGER, 0.5);
                e.vx += facing as f32 * if crit { 280.0 } else { 190.0 };
                e.x
            } else {
                g.px + facing as f32 * 140.0
            };
            g.c_last_crit = crit;
            g.hit_stop_t = if crit { 0.10 } else { 0.06 };
            g.shake_t = if crit { 0.28 } else { 0.18 };
            g.vibrate_ms = if crit { 72 } else { 48 };
            if !ranged { g.sfx(if crit { "vats_crit" } else { "hit" }); }
            g.burst(ex, 480.0, if crit { 0xFFFFD87A } else { 0xFFB03030 }, if crit { 22 } else { 14 });
            g.float_text(ex, 225.0, if crit { format!("КРИТ! -{}", d) } else { format!("-{}", d) }, if crit { 0xFFFFD87A } else { 0xFFFFD94D });
            let mut extra = if boss_block { " (АДАПТАЦИЯ)" } else { "" }.to_string();
            if part == 2 { g.c_arm_weak = 2; extra.push_str(" Руки ослаблены."); }
            if part == 3 { g.c_leg_slow = 2; extra.push_str(" Враг хромает."); }
            if part == 0 && crit { g.c_stun = g.c_stun.max(1); extra.push_str(" Оглушён!"); }
            g.c_log = format!("{} ({}%): -{}.{}", PART_NAMES[part], chance, d, extra);
            if !g.weapon.is_empty() && !ranged {
                g.weapon_dur -= 1;
                if g.weapon_dur <= 0 {
                    g.float_text(g.px, 240.0, "СЛОМАНО!", 0xFFFF8A6E);
                    g.c_log.push_str(&format!(" {} сломалось.", g.weapon));
                    g.weapon.clear();
                    g.weapon_dmg = 10;
                }
            }
        }
        g.c_listen = false;
        Self::end_player_turn(g);
    }

    fn skill(g: &mut Game, id: &str) -> bool {
        match id {
            "sk_bottle" => {
                if g.tool != "bottle" { Self::deny(g, "Нет бутылки — ищи в купе."); return true; }
                g.tool.clear();
                g.skill_anim_id = "sk_bottle";
                g.skill_anim_t = 0.72;
                let ex = if let Some(e) = Self::enemy_mut(g) { e.hp -= 12.0; e.flash_t = 0.3; e.x } else { g.px };
                g.c_stun = g.c_stun.max(1);
                g.c_enemy_guard = false;
                g.sfx("glass_break");
                g.float_text(ex, 225.0, "БУТЫЛКА -12", 0xFFA8E4F2);
                g.c_log = "Бутылка разбилась о голову: -12 и оглушение.".into();
            }
            "sk_flash" => {
                if g.battery < 12.0 { Self::deny(g, "Нужно ≥12% батареи."); return true; }
                g.battery -= 12.0;
                g.c_blind = 2;
                g.skill_anim_id = "sk_flash";
                g.skill_anim_t = 0.65;
                g.screen_flash_t = 0.22;
                g.screen_flash_color = 0xAAFFF6D0;
                g.sfx("flash_blind");
                if g.scenario == 1 || g.scenario == 3 {
                    let ex = if let Some(e) = Self::enemy_mut(g) { e.hp -= 12.0; e.flash_t = 0.35; e.x } else { g.px };
                    g.float_text(ex, 225.0, "СВЕТ ЖЖЁТ -12", 0xFFFFD166);
                }
                g.c_log = "Вспышка в глаза: враг ослеплён на 2 хода.".into();
            }
            "sk_breath" => {
                if g.stamina < 10.0 { Self::deny(g, "Нужно 10 сил."); return true; }
                g.stamina -= 10.0;
                g.c_dodge_buff = 1;
                g.skill_anim_id = "sk_breath";
                g.skill_anim_t = 0.6;
                g.sfx("breath_hold");
                g.float_text(g.px, 280.0, "ТИХИЙ ШАГ", 0xFF9FE4D6);
                g.c_log = "Ты ушёл с линии: +55% к уклонению.".into();
            }
            "sk_adrenaline" => {
                if g.adrenaline <= 0 { Self::deny(g, "Шприцев адреналина нет."); return true; }
                g.adrenaline -= 1;
                g.stamina = (g.stamina + 35.0).min(100.0);
                g.c_adren = 3;
                g.skill_anim_id = "sk_adrenaline";
                g.skill_anim_t = 0.6;
                g.sfx("adrenaline");
                g.float_text(g.px, 280.0, "АДРЕНАЛИН!", 0xFFFF9E5E);
                g.c_log = "+35 сил и +45% урона на 3 хода.".into();
            }
            "sk_bandage" => {
                if g.bandages <= 0 { Self::deny(g, "Бинтов нет."); return true; }
                g.bandages -= 1;
                g.hp = (g.hp + 42.0).min(100.0);
                g.bleeding = false; g.limp = false; g.hurt_hand = false;
                g.skill_anim_id = "sk_bandage";
                g.skill_anim_t = 0.65;
                g.sfx("med");
                g.float_text(g.px, 280.0, "+42 ЗД", 0xFF7FE692);
                g.c_log = "Перевязка: кровь остановлена, +42 ЗД.".into();
            }
            "sk_shove" => {
                if g.stamina < 14.0 { Self::deny(g, "Нужно 14 сил."); return true; }
                g.stamina -= 14.0;
                g.c_enemy_guard = false;
                g.skill_anim_id = "sk_shove";
                g.skill_anim_t = 0.55;
                let facing = g.facing;
                let ex = if let Some(e) = Self::enemy_mut(g) {
                    e.vx += facing as f32 * 320.0;
                    e.stagger_t = 0.6;
                    e.set_anim_state(E_STAGGER, 0.6);
                    e.x
                } else { g.px };
                g.sfx("shove");
                if g.rng.next_i32(100) < 35 { g.c_stun = g.c_stun.max(1); g.c_log = "Толчок сбил врага с ног!".into(); }
                else { g.c_intent = 0; g.c_log = "Толчок сломал стойку врага.".into(); }
                g.float_text(ex, 225.0, "ТОЛЧОК!", 0xFFFFC95C);
            }
            "sk_listen" => {
                if g.stamina < 5.0 { Self::deny(g, "Нужно 5 сил."); return true; }
                g.stamina -= 5.0;
                g.c_listen = true;
                g.skill_anim_id = "sk_listen";
                g.skill_anim_t = 0.6;
                g.sfx("ui_soft");
                g.float_text(g.px, 280.0, "ВСЛУШАЛСЯ", 0xFF9FE4D6);
                g.c_log = "Ход врага виден, +20% точность, +15% крит.".into();
            }
            _ => return false,
        }
        Self::end_player_turn(g);
        true
    }

    fn item(g: &mut Game, id: &str) -> bool {
        match id {
            "it_food" => {
                if g.food <= 0 { Self::deny(g, "Еды нет."); return true; }
                g.food -= 1; g.hp = (g.hp + 18.0).min(100.0); g.stamina = (g.stamina + 22.0).min(100.0);
                g.hunger = (g.hunger - 40.0).max(0.0); g.sfx("eat");
                g.c_log = "Еда: +18 ЗД, +22 сил.".into();
            }
            "it_med" => {
                if g.med <= 0 { Self::deny(g, "Лекарства нет."); return true; }
                g.med -= 1; g.hp = (g.hp + 20.0).min(100.0);
                g.bleeding = false; g.limp = false; g.hurt_hand = false; g.sfx("med");
                g.c_log = "Лекарство: травмы сняты, +20 ЗД.".into();
            }
            "it_sedative" => {
                if g.sedative <= 0 { Self::deny(g, "Седативного нет."); return true; }
                g.sedative -= 1; g.sanity = (g.sanity + 32.0).min(100.0); g.sfx("med");
                g.c_log = "Седативное: +32 рассудка.".into();
            }
            "it_vamp" => {
                if g.vamp_serum <= 0 { Self::deny(g, "Сыворотки нет."); return true; }
                g.vamp_serum -= 1; g.c_vamp = 3; g.sfx("adrenaline");
                g.c_log = "Сыворотка: 3 хода удары лечат.".into();
            }
            "it_bat" => {
                if g.batteries <= 0 || g.battery >= 95.0 { Self::deny(g, "Не нужно или нет батарейки."); return true; }
                g.batteries -= 1; g.battery = (g.battery + 65.0).min(100.0); g.flashlight = true; g.sfx("battery");
                g.c_log = "Свежая батарейка (+65%).".into();
            }
            _ => return false,
        }
        Self::end_player_turn(g);
        true
    }

    fn flee(g: &mut Game) -> bool {
        let chance = (45 + if g.stamina > 30.0 { 15 } else { 0 } + if g.sanity >= 70.0 { 5 } else { 0 }
            - if g.limp { 15 } else { 0 } + if g.c_leg_slow > 0 { 20 } else { 0 } + if g.c_stun > 0 { 25 } else { 0 }).clamp(10, 92);
        g.stamina = (g.stamina - 10.0).max(0.0);
        if g.rng.next_i32(100) < chance {
            g.combats_fled += 1;
            let ex = Self::enemy(g).map(|e| e.x).unwrap_or(g.px + 100.0);
            let dir = if ex >= g.px { -1.0 } else { 1.0 };
            g.px = (g.px + dir * 220.0).clamp(g.min_px(), g.max_px());
            g.display_px = g.px;
            if let Some(e) = Self::enemy_mut(g) {
                e.atk_cd = 3.0;
                e.notice_t = 0.0;
                e.set_anim_state(E_ALERT, 0.8);
            }
            Self::exit(g, "Ты вырвался и отступил!");
            g.float_text(g.px, 270.0, "УШЁЛ!", 0xFF7FE692);
        } else {
            g.c_flee_fail = true;
            g.c_log = format!("Бегство не удалось ({}%): враг бьёт!", chance);
            g.c_phase = 5;
            g.c_t = 0.25;
        }
        true
    }

    fn end_player_turn(g: &mut Game) {
        g.c_phase = 4;
        g.c_t = 0.72;
        Self::update_pressure(g);
    }

    pub fn tick(g: &mut Game, dt: f32) {
        if g.c_enemy_idx.is_none() {
            g.set_state(State::Play);
            return;
        }
        g.c_t -= dt;
        if g.c_phase < 4 || g.c_t > 0.0 {
            return;
        }
        match g.c_phase {
            4 => {
                if Self::enemy(g).map(|e| e.hp <= 0.0).unwrap_or(true) {
                    Self::win(g);
                    return;
                }
                g.c_phase = 5;
                g.c_t = 0.15;
            }
            5 => {
                Self::enemy_turn(g);
                if g.state != State::Combat { return; }
                g.c_phase = 6;
                g.c_t = 0.75;
            }
            6 => Self::new_turn(g),
            _ => { g.c_phase = 0; }
        }
    }

    fn new_turn(g: &mut Game) {
        g.c_turn += 1;
        if g.c_adren > 0 {
            g.c_adren -= 1;
            if g.c_adren == 0 {
                g.stamina = (g.stamina - 10.0).max(0.0);
                g.float_text(g.px, 280.0, "СПАД", 0xFFCFC7B8);
            }
        }
        if g.c_vamp > 0 { g.c_vamp -= 1; }
        if g.c_blind > 0 { g.c_blind -= 1; }
        if g.c_arm_weak > 0 { g.c_arm_weak -= 1; }
        if g.c_leg_slow > 0 { g.c_leg_slow -= 1; }
        g.stamina = (g.stamina + 8.0).min(100.0);
        g.c_guard_up = false;
        g.c_dodge_buff = 0;
        g.c_flee_fail = false;
        Self::roll_intent(g);
        g.c_phase = 0;
        g.c_t = 0.0;
        Self::update_pressure(g);
    }

    fn enemy_turn(g: &mut Game) {
        if g.c_stun > 0 {
            g.c_stun -= 1;
            if let Some(e) = Self::enemy_mut(g) { e.set_anim_state(E_STAGGER, 0.5); }
            g.c_log = "Враг оглушён и пропускает ход!".into();
            return;
        }
        if g.c_leg_slow > 0 && g.rng.next_i32(100) < 35 {
            g.c_log = "Хромая, враг не успел ударить!".into();
            return;
        }
        let intent = if g.c_flee_fail { 0 } else { g.c_intent };
        if intent == 2 {
            g.c_enemy_guard = true;
            if let Some(e) = Self::enemy_mut(g) { e.guard_t = 1.5; e.set_anim_state(E_IDLE, 0.5); }
            g.c_log = "Враг закрылся в стойку.".into();
            return;
        }
        let heavy = intent == 1;
        let px = g.px;
        if let Some(e) = Self::enemy_mut(g) {
            e.facing = if px >= e.x { 1 } else { -1 };
            e.set_anim_state(E_STRIKE, 0.35);
            e.lunge_t = 0.25;
        }
        let mut dodge = 10 + if g.c_dodge_buff > 0 { 55 } else { 0 } + if g.stamina > 50.0 { 5 } else { 0 };
        if g.c_guard_up { dodge += 15; }
        if g.c_blind > 0 { dodge += 40; }
        if heavy { dodge -= 5; }
        if g.rng.next_i32(100) < dodge.min(90) {
            g.c_log = "Удар мимо — ты ушёл!".into();
            g.sfx("miss");
            g.float_text(g.px, 265.0, "УШЁЛ!", 0xFF7FE692);
            return;
        }
        let dmg = Self::enemy_damage(g, heavy);
        g.hp -= dmg as f32;
        g.sanity = (g.sanity - if heavy { 5.0 } else { 3.0 }).max(0.0);
        if heavy && g.rng.next_i32(100) < 30 { g.bleeding = true; }
        if g.hp < 45.0 && g.rng.next_i32(100) < 22 { g.limp = true; }
        g.hurt_t = 0.45;
        g.set_anim("hurt", 0.45);
        g.sfx("hurt");
        g.screen_flash_t = 0.14;
        g.screen_flash_color = 0x44CC1E1E;
        g.shake_t = 0.20;
        g.vibrate_ms = if heavy { 85 } else { 52 };
        g.float_text(g.px, 255.0, format!("-{}", dmg), 0xFFFF6E64);
        g.c_log = format!("{}: -{}.", if heavy { "Тяжёлый удар" } else { "Удар" }, dmg);
        Self::update_pressure(g);
        if g.hp <= 0.0 {
            let nm = if Self::enemy(g).map(|e| e.is_boss).unwrap_or(false) {
                content::BOSSES[g.scenario.min(4)].name
            } else {
                g.sc().enemy_name
            };
            g.die(&format!("{} убил тебя в бою ({})", nm, g.where_str()));
        } else if g.sanity <= 0.0 {
            Self::exit(g, "Рассудок не выдержал…");
            g.begin_suicide();
        }
    }

    fn win(g: &mut Game) {
        let (ex, eloc, is_boss) = if let Some(e) = Self::enemy_mut(g) {
            e.dead = true;
            e.hp = 0.0;
            e.death_t = 0.85;
            e.anim_state = E_DEATH;
            (e.x, e.loc, e.is_boss)
        } else { (g.px, g.comp, false) };
        g.combats_won += 1;
        g.sanity = (g.sanity - 2.0).max(0.0);
        if is_boss {
            g.boss_dead = true;
            g.meta.stamps[4] = true;
            g.tickets_earned += 8;
            g.gain_memory();
        }
        g.float_text(ex, 190.0, "ПОВЕРЖЕН", 0xFFFF6E64);
        if g.rng.next_f32() < 0.40 {
            let kind = ["bandage", "adren", "sedative"][g.rng.next_usize(3)];
            if let Some(w) = g.cur_mut() {
                w.loot.push(crate::game::Loot::new(eloc, ex.clamp(120.0, if eloc < 0 { 3000.0 } else { 880.0 }), kind));
            }
        }
        Self::exit(g, if is_boss { "Босс повержен! Дорога к локомотиву свободна." } else { "Враг осел. Тишина хуже." });
    }

    fn exit(g: &mut Game, msg: &str) {
        g.c_enemy_idx = None;
        g.c_phase = 0;
        g.c_t = 0.0;
        g.c_log.clear();
        g.hit_stop_t = 0.0;
        g.set_state(State::Play);
        g.msg(msg);
    }
}
