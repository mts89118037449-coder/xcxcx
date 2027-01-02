//! Complete pure-Rust simulation for VAGON 0 (1.0+15).
//! Covers: 8-door scrolling corridor (WORLD_W=3200), 4 compartment layouts (0..3),
//! 22 weapons, 5 bosses, 12 carriage themes, 10 light/dark rules (N21), universal
//! light-toggle entity (N16), unfightable faster Controller with lantern warning,
//! banded monster spawn director (N30), 20 adaptive non-lethal screamers (N33),
//! global lethal sanity suicide sequence (N35), real breath timing (N10, N27, #34),
//! rest once per room (N28), flashlight draw/holster anim (N26), branching NPC dialogue,
//! physical 4-tab journal, clothing gear, living train, fear director, memory of train,
//! photo mode, and full V1-V5 Java save compatibility + V6 native format.

use std::collections::{HashMap, HashSet};

use crate::audio::SoundSynth;
use crate::combat::Combat;
use crate::content::{self, EventDef};
use crate::rng::Rng;

pub const WAGONS: i32 = 30;
pub const COMPS: usize = 8;
pub const WORLD_W: f32 = 3200.0;
pub const DOOR_X: [f32; COMPS] = [340.0, 680.0, 1020.0, 1360.0, 1700.0, 2040.0, 2380.0, 2720.0];
pub const LEFT_EXIT_X: f32 = 100.0;
pub const RIGHT_EXIT_X: f32 = 3100.0;
pub const BERTH_CORR_X: f32 = 510.0;
pub const DARK_WALL_X: f32 = 850.0;
pub const KETTLE_CORR_X: f32 = 1190.0;
pub const CUBBY_CORR_X: f32 = 1530.0;
pub const LUGGAGE_CORR_X: f32 = 1870.0;
pub const FUSE_X: f32 = 2210.0;
pub const SHORTCUT_X: f32 = 2550.0;
pub const RADIO_CORR_X: f32 = 2890.0;
pub const EXIT_X: f32 = 880.0;
pub const MIN_PX: f32 = 75.0;
pub const MAX_PX: f32 = 925.0;
pub const MIN_CORR_PX: f32 = 100.0;
pub const MAX_CORR_PX: f32 = 3100.0;

pub const ROLE_STALKER: u8 = 0;
pub const ROLE_AMBUSHER: u8 = 1;
pub const ROLE_BLOCKER: u8 = 2;
pub const ROLE_THROWER: u8 = 3;
pub const ROLE_SWARM: u8 = 4;
pub const ROLE_TANK: u8 = 5;
pub const ROLE_LIGHT: u8 = 6;
pub const ROLE_MIMIC: u8 = 7;
pub const ROLE_BOSS: u8 = 8;

pub const M_COOLDOWN: u8 = 0;
pub const M_WARNING: u8 = 1;
pub const M_ENTER: u8 = 2;
pub const M_STALK: u8 = 3;
pub const M_SEARCH: u8 = 4;
pub const M_WINDUP: u8 = 5;
pub const M_PUNCH: u8 = 6;
pub const M_LEAVE: u8 = 7;

pub const E_APPEAR: u8 = 0;
pub const E_IDLE: u8 = 1;
pub const E_ALERT: u8 = 2;
pub const E_WALK: u8 = 3;
pub const E_SEARCH: u8 = 4;
pub const E_WINDUP: u8 = 5;
pub const E_STRIKE: u8 = 6;
pub const E_MISS: u8 = 7;
pub const E_STAGGER: u8 = 8;
pub const E_DEATH: u8 = 9;

pub const W_SNOW: u8 = 0;
pub const W_RAIN: u8 = 1;
pub const W_TUNNEL: u8 = 2;
pub const W_STATION: u8 = 3;

pub const SAFE_HP: f32 = 32.0;
pub const SAFE_SANITY: f32 = 28.0;
pub const SAFE_STAMINA: f32 = 28.0;

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub enum State {
    Menu = 0,
    Intro = 1,
    Play = 2,
    Event = 3,
    End = 4,
    Help = 5,
    Journal = 6,
    Pause = 7,
    Note = 8,
    Dialogue = 9,
    Settings = 10,
    Backpack = 11,
    Combat = 12,
    Suicide = 13,
    Photo = 14,
    Locomotive = 15,
}

impl State {
    pub fn from_i32(v: i32) -> Self {
        match v {
            1 => Self::Intro,
            2 => Self::Play,
            3 => Self::Event,
            4 => Self::End,
            5 => Self::Help,
            6 => Self::Journal,
            7 => Self::Pause,
            8 => Self::Note,
            9 => Self::Dialogue,
            10 => Self::Settings,
            11 => Self::Backpack,
            12 => Self::Combat,
            13 => Self::Suicide,
            14 => Self::Photo,
            15 => Self::Locomotive,
            _ => Self::Menu,
        }
    }
}

#[derive(Clone, Debug)]
pub struct KeyItem {
    pub name: String,
    pub tooth: u8,
    pub bent: bool,
}

#[derive(Clone, Debug)]
pub struct MutatedEnemy {
    pub role: u8,
    pub scar_level: u8,
    pub missing_limb: bool,
    pub carrying_item: String,
    pub true_name_idx: i32,
    pub spawn_wagon: i32,
}

#[derive(Clone, Debug)]
pub struct Companion {
    pub npc_idx: usize,
    pub sprite_idx: usize,
    pub name: String,
    pub hp: f32,
    pub alive: bool,
    pub origin_wagon: i32,
}

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub enum LootSpot {
    Floor,
    UnderBed,
    UpperBerth,
    Table,
    Luggage,
    Window,
    Corner,
}

impl LootSpot {
    pub fn label(self) -> &'static str {
        match self {
            Self::UnderBed => "ПОД ПОЛКОЙ",
            Self::UpperBerth => "НА ПОЛКЕ",
            Self::Table => "НА СТОЛЕ",
            Self::Luggage => "В БАГАЖЕ",
            Self::Window => "У ОКНА",
            Self::Corner => "В УГЛУ",
            Self::Floor => "НА ПОЛУ",
        }
    }
    pub fn to_u8(self) -> u8 {
        self as u8
    }
    pub fn from_u8(v: u8) -> Self {
        match v {
            1 => Self::UnderBed,
            2 => Self::UpperBerth,
            3 => Self::Table,
            4 => Self::Luggage,
            5 => Self::Window,
            6 => Self::Corner,
            _ => Self::Floor,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Meta {
    pub tickets: i32,
    pub runs: i32,
    pub wins: i32,
    pub deaths: i32,
    pub upgrades: [i32; 4],
    pub verbs: [bool; 5],
    pub truth: [i32; 5],
    pub keepsake: [bool; 5],
    pub chosen_keepsake: i32,
    pub seen_wagon_type: [bool; 6],
    pub last_death_wagon: i32,
    pub last_death_scenario: i32,
    pub lost_food: i32,
    pub lost_med: i32,
    pub lost_bat: i32,
    pub scenario_win: [bool; 5],
    pub muted: bool,
    pub vibrate: bool,
    pub music_vol: f32,
    pub sfx_vol: f32,
    pub chalk_wagons: [i32; 3],
    pub chalk_comps: [i32; 3],
    pub dropped_wagon: i32,
    pub dropped_kind: String,
    pub player_handwriting: String,
    pub controller_memory: i32,
    pub learned_hints: Vec<String>,
    pub stamps: [bool; 6],
    pub ng_plus_runs: i32,
}

impl Default for Meta {
    fn default() -> Self {
        Self {
            tickets: 0,
            runs: 0,
            wins: 0,
            deaths: 0,
            upgrades: [0; 4],
            verbs: [false; 5],
            truth: [0; 5],
            keepsake: [false; 5],
            chosen_keepsake: -1,
            seen_wagon_type: [false; 6],
            last_death_wagon: -1,
            last_death_scenario: -1,
            lost_food: 0,
            lost_med: 0,
            lost_bat: 0,
            scenario_win: [false; 5],
            muted: false,
            vibrate: true,
            music_vol: 0.7,
            sfx_vol: 0.9,
            chalk_wagons: [-1; 3],
            chalk_comps: [-1; 3],
            dropped_wagon: -1,
            dropped_kind: String::new(),
            player_handwriting: String::new(),
            controller_memory: 0,
            learned_hints: Vec::new(),
            stamps: [false; 6],
            ng_plus_runs: 0,
        }
    }
}

impl Meta {
    pub fn add_learned_hint(&mut self, h: &str) {
        let h = h.trim();
        if h.is_empty() {
            return;
        }
        if !self.learned_hints.iter().any(|x| x == h) {
            self.learned_hints.push(h.to_string());
            if self.learned_hints.len() > 8 {
                self.learned_hints.remove(0);
            }
        }
    }

    pub fn remember_chalk(&mut self, w_num: i32, c_idx: usize) {
        for k in 0..3 {
            if self.chalk_wagons[k] == w_num && self.chalk_comps[k] == c_idx as i32 {
                return;
            }
        }
        self.chalk_wagons[2] = self.chalk_wagons[1];
        self.chalk_comps[2] = self.chalk_comps[1];
        self.chalk_wagons[1] = self.chalk_wagons[0];
        self.chalk_comps[1] = self.chalk_comps[0];
        self.chalk_wagons[0] = w_num;
        self.chalk_comps[0] = c_idx as i32;
    }

    pub fn serialize(&self) -> String {
        let mut p: Vec<String> = Vec::with_capacity(50);
        p.push(self.tickets.to_string());
        p.push(self.runs.to_string());
        p.push(self.wins.to_string());
        p.push(self.deaths.to_string());
        for v in self.upgrades { p.push(v.to_string()); }
        for b in self.verbs { p.push(if b { "1" } else { "0" }.to_string()); }
        for v in self.truth { p.push(v.to_string()); }
        for b in self.keepsake { p.push(if b { "1" } else { "0" }.to_string()); }
        p.push(self.chosen_keepsake.to_string());
        for b in self.seen_wagon_type { p.push(if b { "1" } else { "0" }.to_string()); }
        p.push(self.last_death_wagon.to_string());
        p.push(self.last_death_scenario.to_string());
        p.push(self.lost_food.to_string());
        p.push(self.lost_med.to_string());
        p.push(self.lost_bat.to_string());
        for b in self.scenario_win { p.push(if b { "1" } else { "0" }.to_string()); }
        p.push(if self.muted { "1" } else { "0" }.to_string());
        p.push(if self.vibrate { "1" } else { "0" }.to_string());
        for k in 0..3 {
            p.push(self.chalk_wagons[k].to_string());
            p.push(self.chalk_comps[k].to_string());
        }
        p.push(self.dropped_wagon.to_string());
        p.push(enc(&self.dropped_kind));
        p.push(enc(&self.player_handwriting));
        p.push(self.controller_memory.to_string());
        let hs = if self.learned_hints.is_empty() {
            "-".to_string()
        } else {
            self.learned_hints.iter().map(|s| enc(s)).collect::<Vec<_>>().join(";")
        };
        p.push(hs);
        p.push((self.music_vol * 100.0).round().to_string());
        p.push((self.sfx_vol * 100.0).round().to_string());
        let mut st_mask = 0u32;
        for (i, &b) in self.stamps.iter().enumerate() {
            if b { st_mask |= 1 << i; }
        }
        p.push(st_mask.to_string());
        p.push(self.ng_plus_runs.to_string());
        p.join(",")
    }

    pub fn parse(s: &str) -> Self {
        let mut m = Self::default();
        if s.trim().is_empty() {
            return m;
        }
        let p: Vec<&str> = s.split(',').collect();
        let mut i = 0usize;
        let next_i32 = |i: &mut usize, d: i32| -> i32 {
            if *i >= p.len() { return d; }
            let v = p[*i].trim().parse::<i32>().unwrap_or(d);
            *i += 1;
            v
        };
        m.tickets = next_i32(&mut i, 0).max(0);
        m.runs = next_i32(&mut i, 0).max(0);
        m.wins = next_i32(&mut i, 0).max(0);
        m.deaths = next_i32(&mut i, 0).max(0);
        for k in 0..4 { m.upgrades[k] = next_i32(&mut i, 0).clamp(0, 3); }
        for k in 0..5 { m.verbs[k] = next_i32(&mut i, 0) == 1; }
        for k in 0..5 { m.truth[k] = next_i32(&mut i, 0).clamp(0, 5); }
        for k in 0..5 { m.keepsake[k] = next_i32(&mut i, 0) == 1; }
        m.chosen_keepsake = next_i32(&mut i, -1).clamp(-1, 4);
        for k in 0..6 { m.seen_wagon_type[k] = next_i32(&mut i, 0) == 1; }
        m.last_death_wagon = next_i32(&mut i, -1).clamp(-1, WAGONS);
        m.last_death_scenario = next_i32(&mut i, -1).clamp(-1, 4);
        m.lost_food = next_i32(&mut i, 0).max(0);
        m.lost_med = next_i32(&mut i, 0).max(0);
        m.lost_bat = next_i32(&mut i, 0).max(0);
        for k in 0..5 { if i < p.len() { m.scenario_win[k] = next_i32(&mut i, 0) == 1; } }
        if i < p.len() { m.muted = next_i32(&mut i, 0) == 1; }
        if i < p.len() { m.vibrate = next_i32(&mut i, 1) == 1; }
        if i + 5 < p.len() {
            for k in 0..3 {
                m.chalk_wagons[k] = next_i32(&mut i, -1);
                m.chalk_comps[k] = next_i32(&mut i, -1);
            }
        }
        if i < p.len() { m.dropped_wagon = next_i32(&mut i, -1).clamp(-1, WAGONS); }
        if i < p.len() { m.dropped_kind = dec(p[i]); i += 1; }
        if i < p.len() { m.player_handwriting = dec(p[i]); i += 1; }
        if i < p.len() { m.controller_memory = next_i32(&mut i, 0).clamp(0, 3); }
        if i < p.len() {
            let hs = p[i]; i += 1;
            if hs != "-" && !hs.is_empty() {
                for enc_h in hs.split(';') {
                    let dh = dec(enc_h);
                    if !dh.is_empty() { m.add_learned_hint(&dh); }
                }
            }
        }
        if i + 1 < p.len() {
            m.music_vol = (next_i32(&mut i, 70).clamp(0, 100) as f32) / 100.0;
            m.sfx_vol = (next_i32(&mut i, 90).clamp(0, 100) as f32) / 100.0;
        }
        if i < p.len() {
            let mask = next_i32(&mut i, 0) as u32;
            for k in 0..6 { m.stamps[k] = (mask & (1 << k)) != 0; }
        }
        if i < p.len() {
            m.ng_plus_runs = next_i32(&mut i, 0).max(0);
        }
        m
    }
}

#[derive(Clone, Debug)]
pub struct Enemy {
    pub loc: i32,
    pub x: f32,
    pub hp: f32,
    pub max_hp: f32,
    pub speed: f32,
    pub dmg: f32,
    pub atk_cd: f32,
    pub windup: f32,
    pub flash_t: f32,
    pub stagger_t: f32,
    pub vx: f32,
    pub death_t: f32,
    pub lunge_t: f32,
    pub dead: bool,
    pub anim_state: u8,
    pub prev_anim_state: u8,
    pub facing: i32,
    pub state_t: f32,
    pub walk_phase: f32,
    pub notice_t: f32,
    pub move_blend: f32,
    pub blend_t: f32,
    pub kind: u8, // 0 stalker, 1 upper berth, 2 disguised, 3 rack, 4 boss
    pub sleeping: bool,
    pub disguised: bool,
    pub on_rack: bool,
    pub is_boss: bool,
    pub guard_t: f32,
    pub bleed_t: f32,
    pub last_hit_part: i32,
    pub same_part_hits: i32,
    pub role: u8,
    pub true_name_idx: i32,
    pub true_name_used: bool,
    pub scar_level: u8,
    pub missing_limb: bool,
    pub carrying_item: String,
    pub risen: bool,
    pub boss_mod_idx: i32,
    pub mimic_revealed: bool,
    pub attack_variant: u8,
}

impl Enemy {
    pub fn new(loc: i32, x: f32, hp: f32, speed: f32, dmg: f32) -> Self {
        Self {
            loc,
            x,
            hp,
            max_hp: hp,
            speed,
            dmg,
            atk_cd: 0.0,
            windup: 0.0,
            flash_t: 0.0,
            stagger_t: 0.0,
            vx: 0.0,
            death_t: 0.0,
            lunge_t: 0.0,
            dead: false,
            anim_state: E_APPEAR,
            prev_anim_state: E_APPEAR,
            facing: -1,
            state_t: 0.65,
            walk_phase: 0.0,
            notice_t: 0.0,
            move_blend: 0.0,
            blend_t: 0.0,
            kind: 0,
            sleeping: false,
            disguised: false,
            on_rack: false,
            is_boss: false,
            guard_t: 0.0,
            bleed_t: 0.0,
            last_hit_part: -1,
            same_part_hits: 0,
            role: ROLE_STALKER,
            true_name_idx: -1,
            true_name_used: false,
            scar_level: 0,
            missing_limb: false,
            carrying_item: String::new(),
            risen: false,
            boss_mod_idx: -1,
            mimic_revealed: false,
            attack_variant: 0,
        }
    }

    pub fn set_anim_state(&mut self, st: u8, st_t: f32) {
        if st != self.anim_state {
            self.prev_anim_state = self.anim_state;
            self.anim_state = st;
            self.blend_t = 0.14;
        }
        self.state_t = st_t;
    }
}

#[derive(Clone, Debug)]
pub struct Loot {
    pub comp: i32,
    pub x: f32,
    pub kind: String,
    pub taken: bool,
    pub dark_only: bool,
    pub photosensitive: bool,
    pub ruined: bool,
    pub spot: LootSpot,
}

impl Loot {
    pub fn new(comp: i32, x: f32, kind: impl Into<String>) -> Self {
        Self {
            comp,
            x,
            kind: kind.into(),
            taken: false,
            dark_only: false,
            photosensitive: false,
            ruined: false,
            spot: LootSpot::Floor,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Wagon {
    pub num: i32,
    pub locked: bool,
    pub unlocked: bool,
    pub visited: bool,
    pub shortcut: bool,
    pub anomaly: i32,
    pub enemies: Vec<Enemy>,
    pub wagon_type: usize,
    pub mood: usize,
    pub light: usize,
    pub theme: usize, // 0..11 -> bg index via content::CARRIAGE_THEME_BG
    pub layout: u8,   // 0 standard, 1 mirrored, 2 coupe_alt, 3 lounge
    pub fuse_broken: bool,
    pub fuse_fixed: bool,
    pub decor: [usize; COMPS],
    pub sign: [usize; COMPS],
    pub passenger: [usize; COMPS],
    pub door_damage: [u8; COMPS],
    pub comp_action: [u8; COMPS],
    pub comp_action_done: [bool; COMPS],
    pub loot: Vec<Loot>,
    pub comp_event_done: [bool; COMPS],
    pub chalk: [bool; COMPS],
    pub old_chalk: [bool; COMPS],
    pub just_left: [bool; COMPS],
    pub note_continued: [bool; COMPS],
    pub tea_done: [bool; COMPS],
    pub comp_locked: [bool; COMPS],
    pub knocked: [bool; COMPS],
    pub window_checked: [bool; COMPS],
    pub rested: [bool; COMPS],
    pub npc_idx: [i32; COMPS],
    pub npc_talked: [bool; COMPS],
    pub npc_traded: [bool; COMPS],
    pub npc_outcome: [u8; COMPS], // 0 none, 1 helped, 2 threatened, 3 insight
    pub door_stuck: bool,
    pub has_light_entity: bool,
    pub light_entity_comp: i32,
    pub light_entity_stage: u8,
    pub light_entity_defeated: bool,
    pub light_entity_idle_t: f32,
    pub dark_wall_read: bool,
    pub corr_berth_done: bool,
    pub corr_kettle_done: bool,
    pub corr_cubby_done: bool,
    pub corr_luggage_done: bool,
    pub inner_weather: u8,
    pub lock_tooth: u8,
    pub comp_lock_tooth: [u8; COMPS],
    pub chalk_forged: [bool; COMPS],
    pub tea_state: [u8; COMPS],
    pub has_photo: [bool; COMPS],
    pub photo_views: [u8; COMPS],
    pub luggage_kind: u8,
    pub mirror_read: bool,
    pub mirror_lying: bool,
    pub radio_heard: bool,
    pub coal_taken: bool,
    pub window_stage: [u8; COMPS],
    pub arc_beat_done: [bool; COMPS],
}

impl Wagon {
    pub fn new(num: i32) -> Self {
        Self {
            num,
            locked: false,
            unlocked: false,
            visited: false,
            shortcut: false,
            anomaly: -1,
            enemies: Vec::new(),
            wagon_type: 0,
            mood: 0,
            light: 0,
            theme: 0,
            layout: 0,
            fuse_broken: false,
            fuse_fixed: false,
            decor: [0; COMPS],
            sign: [0; COMPS],
            passenger: [0; COMPS],
            door_damage: [0; COMPS],
            comp_action: [0; COMPS],
            comp_action_done: [false; COMPS],
            loot: Vec::new(),
            comp_event_done: [false; COMPS],
            chalk: [false; COMPS],
            old_chalk: [false; COMPS],
            just_left: [false; COMPS],
            note_continued: [false; COMPS],
            tea_done: [false; COMPS],
            comp_locked: [false; COMPS],
            knocked: [false; COMPS],
            window_checked: [false; COMPS],
            rested: [false; COMPS],
            npc_idx: [-1; COMPS],
            npc_talked: [false; COMPS],
            npc_traded: [false; COMPS],
            npc_outcome: [0; COMPS],
            door_stuck: false,
            has_light_entity: false,
            light_entity_comp: -1,
            light_entity_stage: 0,
            light_entity_defeated: false,
            light_entity_idle_t: 0.0,
            dark_wall_read: false,
            corr_berth_done: false,
            corr_kettle_done: false,
            corr_cubby_done: false,
            corr_luggage_done: false,
            inner_weather: 0,
            lock_tooth: 0,
            comp_lock_tooth: [0; COMPS],
            chalk_forged: [false; COMPS],
            tea_state: [0; COMPS],
            has_photo: [false; COMPS],
            photo_views: [0; COMPS],
            luggage_kind: 0,
            mirror_read: false,
            mirror_lying: false,
            radio_heard: false,
            coal_taken: false,
            window_stage: [0; COMPS],
            arc_beat_done: [false; COMPS],
        }
    }

    pub fn bg_theme(&self) -> usize {
        content::CARRIAGE_THEME_BG[self.theme.min(content::CARRIAGE_THEME_BG.len() - 1)]
    }
}

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub enum TargetKind {
    None,
    HideToggle,
    SmokeRight,
    SmokeLeft,
    SmokeRest,
    Combat,
    Loot,
    ExitComp,
    Hide,
    BunkLurker,
    Npc,
    Tea,
    CompAct,
    Window,
    Note,
    ToolBelt,
    ToolBottle,
    RightExit,
    LeftExit,
    Fuse,
    Shortcut,
    Door,
    DarkWall,
    CorrBerth,
    CorrKettle,
    CorrCubby,
    CorrLuggage,
    Rest,
    Mirror,
    Radio,
    Dog,
    Photo,
    CouplingCross,
    BoilerCoal,
}

#[derive(Clone, Debug)]
pub struct Target {
    pub kind: TargetKind,
    pub idx: i32,
    pub x: f32,
    pub label: String,
    pub style: u8,
    pub disabled: bool,
}

impl Default for Target {
    fn default() -> Self {
        Self {
            kind: TargetKind::None,
            idx: -1,
            x: 0.0,
            label: "ОСМОТР".to_string(),
            style: 0,
            disabled: false,
        }
    }
}

#[derive(Clone, Debug)]
pub struct FloatText {
    pub x: f32,
    pub y: f32,
    pub t: f32,
    pub max_t: f32,
    pub text: String,
    pub color: u32,
}

#[derive(Clone, Debug)]
pub struct Particle {
    pub x: f32,
    pub y: f32,
    pub vx: f32,
    pub vy: f32,
    pub t: f32,
    pub max_t: f32,
    pub size: f32,
    pub color: u32,
}

#[derive(Clone, Debug)]
pub struct Ripple {
    pub x: f32,
    pub y: f32,
    pub t: f32,
    pub max_t: f32,
    pub color: u32,
}

#[derive(Clone, Debug)]
pub struct FlyingIcon {
    pub sx: f32,
    pub sy: f32,
    pub ex: f32,
    pub ey: f32,
    pub t: f32,
    pub dur: f32,
    pub kind: String,
}

pub struct Game {
    pub rng: Rng,
    pub meta: Meta,
    pub state: State,
    pub prev_state: State,
    pub has_active_run: bool,
    pub save_dirty: bool,
    pub instant_transitions: bool,
    pub scenario: usize,
    pub wagons: HashMap<i32, Wagon>,
    pub wagon: i32,
    pub comp: i32,
    pub last_comp: usize,
    pub px: f32,
    pub display_px: f32,
    pub facing: i32,
    pub last_facing: i32,
    pub hp: f32,
    pub sanity: f32,
    pub stamina: f32,
    pub battery: f32,
    pub disp_hp: f32,
    pub ghost_hp: f32,
    pub disp_sanity: f32,
    pub disp_battery: f32,
    pub disp_stamina: f32,
    pub food: i32,
    pub med: i32,
    pub batteries: i32,
    pub bandages: i32,
    pub adrenaline: i32,
    pub sedative: i32,
    pub vamp_serum: i32,
    pub ammo: i32,
    pub keys: i32,
    pub weapon: String,
    pub weapon_dmg: i32,
    pub weapon_dur: i32,
    pub gun: bool,
    pub coat: usize,
    pub gloves: usize,
    pub boots: usize,
    pub tool: String,
    pub flashlight: bool,
    pub hidden: bool,
    pub door_locked: bool,
    pub barricaded: bool,
    pub memories: i32,
    pub wagons_passed: i32,
    pub start_wagon: i32,
    pub tickets_earned: i32,
    pub message: String,
    pub banner: String,
    pub msg_t: f32,
    pub banner_t: f32,
    pub time: f32,
    pub current_event: Option<&'static EventDef>,
    pub ending_choice: bool,
    pub true_ending: bool,
    pub end_title: String,
    pub end_text: String,
    pub won: bool,

    // Controller (unfightable rare fair event)
    pub m_wagon: i32,
    pub m_loc: i32,
    pub m_x: f32,
    pub m_state: u8,
    pub m_facing: i32,
    pub m_cooldown: f32,
    pub m_state_t: f32,
    pub m_warn_dur: f32,
    pub m_walk_phase: f32,
    pub m_enter_t: f32,
    pub m_check_t: f32,
    pub m_checked: bool,
    pub m_warned: bool,
    pub m_leaving: bool,
    pub m_appearances: i32,
    pub m_dodge_count: i32,
    pub m_move_blend: f32,
    pub last_warn_lead_sec: f32,

    // Motion & combat timers
    pub noise: f32,
    pub muzzle_t: f32,
    pub hurt_t: f32,
    pub listen_t: f32,
    pub walk_t: f32,
    pub attack_t: f32,
    pub attack_dur: f32,
    pub attack_offset_x: f32,
    pub dest_x: f32,
    pub dest_action: bool,
    pub pending_attack: bool,
    pub pending_target: TargetKind,
    pub pending_target_idx: i32,
    pub moving: bool,
    pub move_t: f32,
    pub vx: f32,
    pub visual_tilt: f32,
    pub step_dust_t: f32,
    pub step_sfx_t: f32,
    pub move_blend: f32,
    pub idle_timer: f32,
    pub glance_t: f32,
    pub glance_dir: i32,
    pub dodge_t: f32,
    pub dodge_cd: f32,
    pub dodge_dir: i32,
    pub dodge_ghost_x: f32,
    pub block_t: f32,
    pub cam_x: f32,

    // Physical transitions & breathing (N10, N26, N27, #34, #35)
    pub hide_blend: f32,
    pub hide_dir: i32,
    pub hide_start_x: f32,
    pub breath_reserve: f32,
    pub holding_breath: bool,
    pub breath_phase: f32, // rhythmic inhale/exhale cycle
    pub breath_exhaust_t: f32,
    pub flash_draw_t: f32,
    pub flash_draw_dir: i32, // +1 draw, -1 holster
    pub pickup_blend: f32,
    pub pickup_kind: String,
    pub pickup_src_x: f32,
    pub rest_t: f32,
    pub suicide_t: f32,
    pub le_flash_t: f32,
    pub skill_anim_id: &'static str,
    pub skill_anim_t: f32,

    // Door & anomaly scenes
    pub door_open_t: f32,
    pub door_open_idx: i32,
    pub door_anim_t: f32,
    pub door_anim_dur: f32,
    pub door_anim_kind: i32,
    pub door_anim_target: i32,
    pub locked_rattle_t: f32,
    pub locked_rattle_idx: i32,
    pub anomaly_pulse_t: f32,
    pub anomaly_door_t: f32,
    pub anomaly_door_idx: i32,
    pub transition_t: f32,
    pub transition_label: String,

    // Body system (#15) & Weather (#14)
    pub weather: u8,
    pub weather_t: f32,
    pub station_flash_t: f32,
    pub cold: f32,
    pub hunger: f32,
    pub bleeding: bool,
    pub limp: bool,
    pub hurt_hand: bool,
    pub bleed_particle_t: f32,
    pub breath_vapor_t: f32,

    // Fear director, living train, relationships, smoking room
    pub fear_hide_count: i32,
    pub fear_rush_count: i32,
    pub fear_light_sec: f32,
    pub fear_hide_warned: bool,
    pub fear_rush_warned: bool,
    pub fear_light_warned: bool,
    pub living_train_t: f32,
    pub pass_trust: i32,
    pub pass_fear: i32,
    pub pass_grudge: i32,
    pub helped_count: i32,
    pub stole_count: i32,
    pub abandoned_count: i32,
    pub hid_total_count: i32,
    pub most_hidden_wagon: i32,
    pub kept_light_off_sec: f32,
    pub quiet_moment_t: f32,
    pub last_death_lesson: String,
    pub wagon_visited_any_comp: bool,
    pub smoking: bool,
    pub smoke_next: i32,
    pub smoke_left_wagon: i32,
    pub smoke_right_wagon: i32,
    pub smoke_loot_done: bool,
    pub smoke_rested: bool,
    pub delay_kind: i32,
    pub delay_wagons: i32,
    pub director_pressure: i32,
    pub backpack_spawned: bool,
    pub boss_spawned: bool,
    pub boss_dead: bool,
    pub last_wagon_type: i32,
    pub last_wagon_theme: i32,
    pub used_events: HashSet<String>,
    pub used_notes: HashSet<usize>,
    pub grace_t: f32,
    pub hit_stop_t: f32,
    pub shake_t: f32,
    pub turn_t: f32,
    pub screen_flash_t: f32,
    pub screen_flash_color: u32,
    pub screen_anim_t: f32,
    pub hint_anim_t: f32,
    pub last_obj: String,
    pub anim: String,
    pub anim_t: f32,
    pub anim_dur: f32,

    // UI state: button feedback, note scroll, journal tabs, dialogue typewriter, sound cue
    pub pressed_id: Option<String>,
    pub bounce_id: Option<String>,
    pub pressed_btn_style: u8,
    pub btn_press_t: f32,
    pub btn_bounce_t: f32,
    pub btn_flash_t: f32,
    pub queued_btn_id: Option<String>,
    pub queued_btn_t: f32,
    pub note_anim: f32,
    pub note_closing: bool,
    pub note_title: String,
    pub note_body: String,
    pub journal_tab: usize,
    pub journal_page_anim: f32,
    pub active_npc_comp: i32,
    pub dialogue_text: String,
    pub dialogue_chars: f32,
    pub dialogue_asked_hint: bool,
    pub dialogue_dark_truth: bool,
    pub settings_ver_taps: u8,
    pub audit_unlocked: bool,
    pub sound_cue_t: f32,
    pub sound_cue_dir: i32,
    pub sound_cue_color: u32,
    pub sound_cue_label: String,

    // Turn-based combat (VATS)
    pub c_enemy_idx: Option<usize>,
    pub c_enemy_loc: i32,
    pub c_phase: u8, // 0 menu, 1 VATS aim, 2 skills, 3 items, 4 player anim, 5 enemy turn, 6 settle
    pub c_t: f32,
    pub c_turn: i32,
    pub c_intent: u8, // 0 strike, 1 heavy, 2 guard
    pub c_stun: i32,
    pub c_blind: i32,
    pub c_dodge_buff: i32,
    pub c_adren: i32,
    pub c_vamp: i32,
    pub c_leg_slow: i32,
    pub c_arm_weak: i32,
    pub c_listen: bool,
    pub c_guard_up: bool,
    pub c_enemy_guard: bool,
    pub c_flee_fail: bool,
    pub c_pressure: f32,
    pub c_log: String,
    pub c_last_part: i32,
    pub c_last_crit: bool,
    pub c_last_hit: bool,

    // Adaptive screamers (N33)
    pub active_screamer: i32,
    pub last_screamer: i32,
    pub screamer_t: f32,
    pub screamer_cd: f32,
    pub screamer_count: i32,
    pub screamer_cost: String,

    // Outputs & telemetry
    pub floats: Vec<FloatText>,
    pub particles: Vec<Particle>,
    pub ripples: Vec<Ripple>,
    pub flying_icons: Vec<FlyingIcon>,
    pub sounds: Vec<String>,
    pub vibrate_ms: i32,
    pub avg_frame_ms: f32,
    pub cold_start_ms: u64,
    pub spawned_normal_by_band: [i32; 4],
    pub wagons_by_band: [i32; 4],
    pub combats_started: i32,
    pub combats_won: i32,
    pub combats_fled: i32,
    pub film_dark_sec: f32,
    pub film_developed: bool,

    // V1-V20 systems & expanded variety (1.0+16)
    pub mutated_returnees: Vec<MutatedEnemy>,
    pub known_true_names: HashSet<usize>,
    pub companion: Option<Companion>,
    pub companions_saved: i32,
    pub companions_lost: i32,
    pub dog_active: bool,
    pub dog_fed: bool,
    pub dog_lost: bool,
    pub dog_x: f32,
    pub dog_warn_t: f32,
    pub dog_met_once: bool,
    pub ticket_holes: u8,
    pub ticket_torn: bool,
    pub ticket_forged: bool,
    pub coal: i32,
    pub chalk_uses: i32,
    pub key_ring: Vec<KeyItem>,
    pub mirror_lie_known: bool,
    pub photos_compared: i32,
    pub radio_listened: i32,
    pub luggage_opened: i32,
    pub sleep_debt: f32,
    pub microsleep_t: f32,
    pub dream_wagon_done: bool,
    pub loco_hp: f32,
    pub loco_favor: i32,
    pub loco_turn: i32,
    pub loco_log: String,
    pub ng_plus: bool,
    pub coupling: bool,
    pub coupling_next_wagon: i32,
    pub coupling_back_wagon: i32,
    pub gust_t: f32,
    pub gust_active: bool,
    pub uncoupled_wagons: i32,
    pub emergency_brakes: i32,
    pub silence_wagon_placed: bool,
    pub noise_rings: Vec<(f32, f32, f32, f32)>,
    pub shadow_active: bool,
    pub shadow_x: f32,
    pub shadow_duel_done: bool,
    pub npc_arc_idx: usize,
    pub boss_mod_idx: usize,
    pub c_enemy_pressure: f32,
    pub c_passive_streak: i32,
    pub last_weapon_anim: u8,
}

impl Game {
    pub fn new(meta: Meta, seed: u64) -> Self {
        Self {
            rng: Rng::new(seed),
            meta,
            state: State::Menu,
            prev_state: State::Menu,
            has_active_run: false,
            save_dirty: false,
            instant_transitions: false,
            scenario: 0,
            wagons: HashMap::new(),
            wagon: 20,
            comp: -1,
            last_comp: 0,
            px: 500.0,
            display_px: 500.0,
            facing: 1,
            last_facing: 1,
            hp: 100.0,
            sanity: 100.0,
            stamina: 100.0,
            battery: 85.0,
            disp_hp: 100.0,
            ghost_hp: 100.0,
            disp_sanity: 100.0,
            disp_battery: 85.0,
            disp_stamina: 100.0,
            food: 1,
            med: 1,
            batteries: 1,
            bandages: 1,
            adrenaline: 0,
            sedative: 0,
            vamp_serum: 0,
            ammo: 0,
            keys: 0,
            weapon: String::new(),
            weapon_dmg: 10,
            weapon_dur: 0,
            gun: false,
            coat: 0,
            gloves: 0,
            boots: 0,
            tool: String::new(),
            flashlight: true,
            hidden: false,
            door_locked: false,
            barricaded: false,
            memories: 0,
            wagons_passed: 0,
            start_wagon: 20,
            tickets_earned: 0,
            message: String::new(),
            banner: String::new(),
            msg_t: 0.0,
            banner_t: 0.0,
            time: 0.0,
            current_event: None,
            ending_choice: false,
            true_ending: false,
            end_title: String::new(),
            end_text: String::new(),
            won: false,
            m_wagon: 30,
            m_loc: -1,
            m_x: 110.0,
            m_state: M_COOLDOWN,
            m_facing: -1,
            m_cooldown: 54.0,
            m_state_t: 0.0,
            m_warn_dur: 9.0,
            m_walk_phase: 0.0,
            m_enter_t: 0.0,
            m_check_t: 0.0,
            m_checked: false,
            m_warned: false,
            m_leaving: false,
            m_appearances: 0,
            m_dodge_count: 0,
            m_move_blend: 0.0,
            last_warn_lead_sec: 0.0,
            noise: 0.0,
            muzzle_t: 0.0,
            hurt_t: 0.0,
            listen_t: 0.0,
            walk_t: 0.0,
            attack_t: 0.0,
            attack_dur: 0.42,
            attack_offset_x: 0.0,
            dest_x: -1.0,
            dest_action: false,
            pending_attack: false,
            pending_target: TargetKind::None,
            pending_target_idx: -1,
            moving: false,
            move_t: 0.0,
            vx: 0.0,
            visual_tilt: 0.0,
            step_dust_t: 0.0,
            step_sfx_t: 0.0,
            move_blend: 0.0,
            idle_timer: 0.0,
            glance_t: 0.0,
            glance_dir: -1,
            dodge_t: 0.0,
            dodge_cd: 0.0,
            dodge_dir: 1,
            dodge_ghost_x: 500.0,
            block_t: 0.0,
            cam_x: 0.0,
            hide_blend: 0.0,
            hide_dir: 0,
            hide_start_x: 245.0,
            breath_reserve: 100.0,
            holding_breath: false,
            breath_phase: 0.0,
            breath_exhaust_t: 0.0,
            flash_draw_t: 0.0,
            flash_draw_dir: 0,
            pickup_blend: 0.0,
            pickup_kind: String::new(),
            pickup_src_x: 500.0,
            rest_t: 0.0,
            suicide_t: 0.0,
            le_flash_t: 0.0,
            skill_anim_id: "",
            skill_anim_t: 0.0,
            door_open_t: 0.0,
            door_open_idx: -1,
            door_anim_t: 0.0,
            door_anim_dur: 0.56,
            door_anim_kind: -1,
            door_anim_target: 0,
            locked_rattle_t: 0.0,
            locked_rattle_idx: -1,
            anomaly_pulse_t: 0.0,
            anomaly_door_t: 0.0,
            anomaly_door_idx: -1,
            transition_t: 0.0,
            transition_label: String::new(),
            weather: W_SNOW,
            weather_t: 36.0,
            station_flash_t: 0.0,
            cold: 0.0,
            hunger: 0.0,
            bleeding: false,
            limp: false,
            hurt_hand: false,
            bleed_particle_t: 0.0,
            breath_vapor_t: 0.0,
            fear_hide_count: 0,
            fear_rush_count: 0,
            fear_light_sec: 0.0,
            fear_hide_warned: false,
            fear_rush_warned: false,
            fear_light_warned: false,
            living_train_t: 18.0,
            pass_trust: 0,
            pass_fear: 0,
            pass_grudge: 0,
            helped_count: 0,
            stole_count: 0,
            abandoned_count: 0,
            hid_total_count: 0,
            most_hidden_wagon: -1,
            kept_light_off_sec: 0.0,
            quiet_moment_t: 0.0,
            last_death_lesson: String::new(),
            wagon_visited_any_comp: false,
            smoking: false,
            smoke_next: -1,
            smoke_left_wagon: 0,
            smoke_right_wagon: 0,
            smoke_loot_done: false,
            smoke_rested: false,
            delay_kind: 0,
            delay_wagons: 0,
            director_pressure: 0,
            backpack_spawned: false,
            boss_spawned: false,
            boss_dead: false,
            last_wagon_type: -1,
            last_wagon_theme: -1,
            used_events: HashSet::new(),
            used_notes: HashSet::new(),
            grace_t: 0.0,
            hit_stop_t: 0.0,
            shake_t: 0.0,
            turn_t: 0.0,
            screen_flash_t: 0.0,
            screen_flash_color: 0xFFFFFFFF,
            screen_anim_t: 0.3,
            hint_anim_t: 0.0,
            last_obj: String::new(),
            anim: String::new(),
            anim_t: 0.0,
            anim_dur: 1.0,
            pressed_id: None,
            bounce_id: None,
            pressed_btn_style: 0,
            btn_press_t: 0.0,
            btn_bounce_t: 0.0,
            btn_flash_t: 0.0,
            queued_btn_id: None,
            queued_btn_t: 0.0,
            note_anim: 0.0,
            note_closing: false,
            note_title: String::new(),
            note_body: String::new(),
            journal_tab: 0,
            journal_page_anim: 0.0,
            active_npc_comp: -1,
            dialogue_text: String::new(),
            dialogue_chars: 0.0,
            dialogue_asked_hint: false,
            dialogue_dark_truth: false,
            settings_ver_taps: 0,
            audit_unlocked: false,
            sound_cue_t: 0.0,
            sound_cue_dir: 0,
            sound_cue_color: 0xFFE8B34B,
            sound_cue_label: String::new(),
            c_enemy_idx: None,
            c_enemy_loc: -1,
            c_phase: 0,
            c_t: 0.0,
            c_turn: 1,
            c_intent: 0,
            c_stun: 0,
            c_blind: 0,
            c_dodge_buff: 0,
            c_adren: 0,
            c_vamp: 0,
            c_leg_slow: 0,
            c_arm_weak: 0,
            c_listen: false,
            c_guard_up: false,
            c_enemy_guard: false,
            c_flee_fail: false,
            c_pressure: 0.0,
            c_log: String::new(),
            c_last_part: -1,
            c_last_crit: false,
            c_last_hit: false,
            active_screamer: -1,
            last_screamer: -1,
            screamer_t: 0.0,
            screamer_cd: 42.0,
            screamer_count: 0,
            screamer_cost: String::new(),
            floats: Vec::new(),
            particles: Vec::new(),
            ripples: Vec::new(),
            flying_icons: Vec::new(),
            sounds: Vec::new(),
            vibrate_ms: 0,
            avg_frame_ms: 0.0,
            cold_start_ms: 0,
            spawned_normal_by_band: [0; 4],
            wagons_by_band: [0; 4],
            combats_started: 0,
            combats_won: 0,
            combats_fled: 0,
            film_dark_sec: 0.0,
            film_developed: false,
            mutated_returnees: Vec::new(),
            known_true_names: HashSet::new(),
            companion: None,
            companions_saved: 0,
            companions_lost: 0,
            dog_active: false,
            dog_fed: false,
            dog_lost: false,
            dog_x: 420.0,
            dog_warn_t: 0.0,
            dog_met_once: false,
            ticket_holes: 0,
            ticket_torn: false,
            ticket_forged: false,
            coal: 0,
            chalk_uses: 3,
            key_ring: Vec::new(),
            mirror_lie_known: false,
            photos_compared: 0,
            radio_listened: 0,
            luggage_opened: 0,
            sleep_debt: 0.0,
            microsleep_t: 0.0,
            dream_wagon_done: false,
            loco_hp: 120.0,
            loco_favor: 0,
            loco_turn: 0,
            loco_log: String::new(),
            ng_plus: false,
            coupling: false,
            coupling_next_wagon: 0,
            coupling_back_wagon: 0,
            gust_t: 0.0,
            gust_active: false,
            uncoupled_wagons: 0,
            emergency_brakes: 0,
            silence_wagon_placed: false,
            noise_rings: Vec::new(),
            shadow_active: false,
            shadow_x: 680.0,
            shadow_duel_done: false,
            npc_arc_idx: 0,
            boss_mod_idx: 0,
            c_enemy_pressure: 0.0,
            c_passive_streak: 0,
            last_weapon_anim: 0,
        }
    }

    pub fn theme_def(&self) -> &'static content::ThemeDef {
        let th = self.cur().map(|w| w.theme).unwrap_or(0);
        &content::THEME_DEFS[th.min(content::THEME_DEFS.len() - 1)]
    }

    pub fn is_silence_wagon(&self) -> bool {
        self.cur().map(|w| w.theme == 22).unwrap_or(false)
    }

    pub fn add_key(&mut self, tooth: u8, name: impl Into<String>) {
        self.key_ring.push(KeyItem { name: name.into(), tooth: tooth % 4, bent: false });
        self.keys = self.key_ring.len() as i32;
    }

    pub fn sync_keys(&mut self) {
        self.keys = self.key_ring.len() as i32;
    }

    /// Consumes a key for a locked door tooth. Returns Ok(()) on unlock, Err(true) if a wrong key bent/broke, Err(false) if no keys.
    pub fn try_use_key(&mut self, door_tooth: u8) -> Result<(), bool> {
        if let Some(pos) = self.key_ring.iter().position(|k| k.tooth == door_tooth && !k.bent) {
            self.key_ring.remove(pos);
            self.sync_keys();
            return Ok(());
        }
        if !self.key_ring.is_empty() {
            if self.rng.next_f32() < 0.65 {
                self.key_ring.remove(0);
                self.sync_keys();
                return Ok(());
            } else {
                let broke = self.key_ring[0].bent;
                if broke {
                    self.key_ring.remove(0);
                } else {
                    self.key_ring[0].bent = true;
                }
                self.sync_keys();
                return Err(true);
            }
        }
        if self.keys > 0 {
            self.keys -= 1;
            return Ok(());
        }
        Err(false)
    }

    pub fn learn_true_name(&mut self, idx: usize) {
        let i = idx % content::TRUE_NAMES.len();
        if self.known_true_names.insert(i) {
            let nm = content::TRUE_NAMES[i];
            self.float_text(self.px, 240.0, format!("ИМЯ: {}", nm), 0xFFFFD166);
            self.msg(format!("Ты узнал истинное имя: «{}» (уязвимость в бою!).", nm));
            self.meta.add_learned_hint(&format!("Имя «{}» ослабляет врага в бою.", nm));
        }
    }

    pub fn emit_noise(&mut self, wx: f32, wy: f32, amt: f32) {
        let mult = if self.is_silence_wagon() { 2.0 } else { 1.0 };
        self.noise = (self.noise + amt * mult).clamp(0.0, 4.0);
        if self.is_silence_wagon() || amt >= 0.8 {
            self.noise_rings.push((wx, wy, 0.0, 0.95));
            if self.noise_rings.len() > 14 {
                self.noise_rings.remove(0);
            }
        }
    }

    pub fn sc(&self) -> &'static content::Scenario {
        &content::SCENARIOS[self.scenario.min(4)]
    }

    pub fn cur(&self) -> Option<&Wagon> {
        self.wagons.get(&self.wagon)
    }

    pub fn cur_mut(&mut self) -> Option<&mut Wagon> {
        self.wagons.get_mut(&self.wagon)
    }

    pub fn difficulty(wagon_num: i32) -> f32 {
        ((WAGONS + 1 - wagon_num) as f32 / WAGONS as f32).clamp(0.0, 1.0)
    }

    pub fn night_depth(&self) -> f32 {
        Self::difficulty(self.wagon)
    }

    pub fn min_px(&self) -> f32 {
        if self.comp < 0 && !self.smoking { MIN_CORR_PX } else { MIN_PX }
    }

    pub fn max_px(&self) -> f32 {
        if self.comp < 0 && !self.smoking { MAX_CORR_PX } else { MAX_PX }
    }

    pub fn center_world_x(&self) -> f32 {
        if self.comp < 0 && !self.smoking { WORLD_W * 0.5 } else { 500.0 }
    }

    pub fn layout_hide_x(&self) -> f32 {
        match self.cur().map(|w| w.layout).unwrap_or(0) {
            1 | 2 => 760.0,
            3 => 500.0,
            _ => 245.0,
        }
    }

    pub fn layout_exit_x(&self) -> f32 {
        match self.cur().map(|w| w.layout).unwrap_or(0) {
            1 | 2 => 120.0,
            _ => EXIT_X,
        }
    }

    pub fn layout_window_x(&self) -> f32 {
        match self.cur().map(|w| w.layout).unwrap_or(0) {
            3 => 220.0,
            _ => 560.0,
        }
    }

    pub fn atk_bonus(&self) -> i32 {
        content::GEAR_COATS[self.coat.min(2)].atk
            + content::GEAR_GLOVES[self.gloves.min(2)].atk
            + content::GEAR_BOOTS[self.boots.min(2)].atk
            + if self.meta.chosen_keepsake == 0 { 3 } else { 0 }
    }

    pub fn def_bonus(&self) -> i32 {
        content::GEAR_COATS[self.coat.min(2)].def
            + content::GEAR_GLOVES[self.gloves.min(2)].def
            + content::GEAR_BOOTS[self.boots.min(2)].def
    }

    pub fn luck(&self) -> i32 {
        2 + self.meta.upgrades[3]
            + content::GEAR_COATS[self.coat.min(2)].luck
            + content::GEAR_GLOVES[self.gloves.min(2)].luck
            + content::GEAR_BOOTS[self.boots.min(2)].luck
            + if self.meta.chosen_keepsake == 1 { 2 } else { 0 }
    }

    pub fn cold_res(&self) -> f32 {
        (content::GEAR_COATS[self.coat.min(2)].cold_res
            + content::GEAR_GLOVES[self.gloves.min(2)].cold_res
            + content::GEAR_BOOTS[self.boots.min(2)].cold_res)
            .clamp(0.0, 0.85)
    }

    pub fn noise_mult(&self) -> f32 {
        content::GEAR_COATS[self.coat.min(2)].noise_mult
            * content::GEAR_GLOVES[self.gloves.min(2)].noise_mult
            * content::GEAR_BOOTS[self.boots.min(2)].noise_mult
    }

    pub fn where_str(&self) -> String {
        if self.smoking {
            format!("курилка у вагона {}", self.wagon)
        } else if self.comp >= 0 {
            format!("вагон {}, купе {}", self.wagon, self.comp + 1)
        } else {
            format!("вагон {}", self.wagon)
        }
    }

    pub fn msg(&mut self, s: impl Into<String>) {
        self.message = s.into();
        self.msg_t = 3.8;
    }

    pub fn banner(&mut self, s: impl Into<String>) {
        self.banner = s.into();
        self.banner_t = 3.2;
    }

    pub fn set_state(&mut self, next: State) {
        if self.state != next {
            self.state = next;
            self.screen_anim_t = 0.26;
        }
    }

    pub fn set_anim(&mut self, kind: impl Into<String>, dur: f32) {
        self.anim = kind.into();
        self.anim_t = dur;
        self.anim_dur = dur.max(0.01);
    }

    pub fn sfx(&mut self, id: &str) {
        if !id.is_empty() && self.sounds.len() < 20 {
            self.sounds.push(id.to_string());
        }
    }

    pub fn float_text(&mut self, x: f32, y: f32, text: impl Into<String>, color: u32) {
        self.floats.push(FloatText { x, y, t: 1.25, max_t: 1.25, text: text.into(), color });
        if self.floats.len() > 14 {
            self.floats.remove(0);
        }
    }

    pub fn burst(&mut self, x: f32, y: f32, color: u32, n: usize) {
        for _ in 0..n {
            let vx = (self.rng.next_f32() - 0.5) * 260.0;
            let vy = -self.rng.next_f32() * 190.0 - 30.0;
            let sz = 3.5 + self.rng.next_f32() * 2.5;
            self.particles.push(Particle { x, y, vx, vy, t: 0.55, max_t: 0.55, size: sz, color });
        }
        if self.particles.len() > 95 {
            let drain = self.particles.len() - 95;
            self.particles.drain(0..drain);
        }
    }

    pub fn add_ripple(&mut self, x: f32, y: f32, color: u32) {
        self.ripples.push(Ripple { x, y, t: 0.30, max_t: 0.30, color });
        if self.ripples.len() > 8 {
            self.ripples.remove(0);
        }
    }

    pub fn snap_camera(&mut self) {
        if self.comp < 0 && !self.smoking {
            self.cam_x = (self.display_px - 640.0).clamp(0.0, WORLD_W - 1280.0);
        } else {
            self.cam_x = 0.0;
        }
    }

    pub fn on_button_down_visual(&mut self, id: &str, style: u8, disabled: bool) {
        self.pressed_id = Some(id.to_string());
        self.pressed_btn_style = style;
        self.btn_press_t = 0.09;
        self.btn_flash_t = 0.14;
        if disabled {
            self.sfx("no");
            self.vibrate_ms = self.vibrate_ms.max(12);
        } else {
            self.sfx(if style == 2 { "ui" } else { "ui_soft" });
            self.vibrate_ms = self.vibrate_ms.max(if style == 1 || style == 2 { 24 } else { 14 });
        }
    }

    pub fn on_button_up_visual(&mut self) {
        if let Some(id) = self.pressed_id.take() {
            self.bounce_id = Some(id);
            self.btn_bounce_t = 0.18;
        }
    }

    pub fn sync_audio(&self, synth: &mut SoundSynth) {
        synth.muted = self.meta.muted;
        synth.music_vol = self.meta.music_vol.clamp(0.0, 1.0);
        synth.sfx_vol = self.meta.sfx_vol.clamp(0.0, 1.0);
        synth.in_game = matches!(
            self.state,
            State::Play | State::Combat | State::Dialogue | State::Event | State::Note | State::Suicide
        );
        synth.paused = matches!(self.state, State::Pause | State::Settings | State::Backpack);
        synth.in_combat = self.state == State::Combat;
        synth.train_stopped = self.state == State::End && self.won;
        synth.in_comp = self.comp >= 0;
        synth.in_smoking = self.smoking;
        synth.hidden = self.hidden;
        synth.sanity = self.sanity;
        synth.weather = self.weather;
        synth.night_depth = self.night_depth();
        synth.quiet_moment = self.quiet_moment_t > 0.0;
        synth.combat_pressure = self.c_pressure;
        synth.screamer_active = self.active_screamer >= 0 && self.screamer_t > 0.0;
        let mut app = self.monster_warning_level();
        if !self.smoking && self.m_wagon == self.wagon && self.m_state >= M_ENTER && self.m_state != M_LEAVE {
            app = app.max(if self.m_state == M_WINDUP || self.m_state == M_PUNCH { 1.0 } else { 0.85 });
        }
        if let Some(w) = self.cur() {
            if w.has_light_entity && w.light_entity_comp == self.comp && !w.light_entity_defeated {
                app = app.max((w.light_entity_stage as f32 * 0.36).min(1.0));
            }
            synth.silence_anomaly = self.state == State::Play && w.anomaly == 0;
        } else {
            synth.silence_anomaly = false;
        }
        synth.theme_amb = self.cur().map(|w| w.theme as u8).unwrap_or(0);
        synth.in_coupling = self.coupling;
        synth.in_locomotive = self.state == State::Locomotive;
        if self.is_silence_wagon() && self.state == State::Play {
            synth.silence_anomaly = true;
        }
        if self.state == State::Suicide {
            app = 1.0;
        }
        synth.approach_intensity = app.clamp(0.0, 1.0);
        synth.warn_hush = self.state == State::Play && !self.smoking && self.m_state == M_WARNING && self.m_state_t < 2.2;
    }

    pub fn monster_distance(&self) -> i32 {
        (self.m_wagon - self.wagon).abs()
    }

    pub fn monster_warning_level(&self) -> f32 {
        if self.smoking || self.wagon == self.start_wagon {
            return 0.0;
        }
        if self.m_state == M_WARNING {
            return (1.0 - self.m_state_t / self.m_warn_dur.max(0.5)).clamp(0.05, 1.0);
        }
        if self.m_wagon == self.wagon && self.m_state >= M_ENTER && self.m_state != M_LEAVE {
            return 1.0;
        }
        0.0
    }

    pub fn detection_chance(&self) -> f32 {
        let mut c = 0.65f32;
        if !self.flashlight || self.battery <= 0.0 {
            c -= 0.35;
        }
        if self.hidden {
            c -= 0.28;
        }
        if self.holding_breath {
            c -= 0.25;
        }
        if self.noise > 1.5 {
            c += 0.25;
        }
        if self.meta.controller_memory == 1 {
            c += 0.08;
        }
        if self.ticket_forged {
            c -= 0.10;
        }
        if self.cur().map(|w| w.theme == 21).unwrap_or(false) {
            c += 0.08; // V1 platzkart tight hiding penalty
        }
        c += (self.meta.upgrades[1] as f32) * -0.05;
        // Breathing QTE sweet spot (25..80% reserve) gives cleanest stealth
        if self.holding_breath && self.breath_reserve >= 25.0 && self.breath_reserve <= 80.0 {
            c -= 0.08;
        }
        c.clamp(0.05, 0.96)
    }

    pub fn director(&self) -> i32 {
        if self.hp < 40.0 || self.sanity < 35.0 || self.battery < 22.0 {
            -1
        } else if self.hp > 78.0 && self.sanity > 70.0 && (self.food + self.med) >= 3 {
            1
        } else {
            0
        }
    }

    pub fn start_run(&mut self) {
        self.scenario = self.rng.next_usize(5);
        self.start_wagon = 16 + self.rng.next_i32(15); // 16..30
        self.wagon = self.start_wagon;
        self.wagons.clear();
        self.used_events.clear();
        self.used_notes.clear();
        self.comp = -1;
        self.last_comp = 0;
        self.px = 520.0;
        self.display_px = 520.0;
        self.facing = 1;
        self.last_facing = 1;
        self.hp = 100.0;
        self.sanity = 100.0;
        self.stamina = 100.0;
        self.battery = 85.0 + (self.meta.upgrades[0] as f32 * 5.0).min(15.0);
        self.disp_hp = self.hp;
        self.ghost_hp = self.hp;
        self.disp_sanity = self.sanity;
        self.disp_battery = self.battery;
        self.disp_stamina = self.stamina;
        self.food = 1 + (self.meta.upgrades[2] > 0) as i32;
        self.med = 1;
        self.batteries = 1 + (self.meta.upgrades[2] > 1) as i32;
        self.bandages = 1;
        self.adrenaline = 1;
        self.sedative = 0;
        self.vamp_serum = 0;
        self.ammo = 0;
        self.keys = 0;
        self.weapon = String::new();
        self.weapon_dmg = 10;
        self.weapon_dur = 0;
        self.gun = false;
        self.coat = 0;
        self.gloves = 0;
        self.boots = 0;
        self.tool.clear();
        self.flashlight = true;
        self.hidden = false;
        self.hide_blend = 0.0;
        self.hide_dir = 0;
        self.holding_breath = false;
        self.breath_reserve = 100.0;
        self.breath_exhaust_t = 0.0;
        self.door_locked = false;
        self.barricaded = false;
        self.memories = 0;
        self.wagons_passed = 0;
        self.tickets_earned = 0;
        self.won = false;
        self.ending_choice = false;
        self.true_ending = false;
        self.current_event = None;
        self.smoking = false;
        self.cold = 0.0;
        self.hunger = 0.0;
        self.bleeding = false;
        self.limp = false;
        self.hurt_hand = false;
        self.fear_hide_count = 0;
        self.fear_rush_count = 0;
        self.fear_light_sec = 0.0;
        self.fear_hide_warned = false;
        self.fear_rush_warned = false;
        self.fear_light_warned = false;
        self.pass_trust = 0;
        self.pass_fear = 0;
        self.pass_grudge = 0;
        self.helped_count = 0;
        self.stole_count = 0;
        self.abandoned_count = 0;
        self.hid_total_count = 0;
        self.most_hidden_wagon = -1;
        self.kept_light_off_sec = 0.0;
        self.quiet_moment_t = 0.0;
        self.backpack_spawned = false;
        self.boss_spawned = false;
        self.boss_dead = false;
        self.last_wagon_type = -1;
        self.last_wagon_theme = -1;
        self.noise = 0.0;
        self.delay_kind = 0;
        self.delay_wagons = 0;
        self.grace_t = 8.0;
        self.m_state = M_COOLDOWN;
        self.m_cooldown = 56.0;
        self.m_wagon = WAGONS.min(self.start_wagon + 2);
        self.m_loc = -1;
        self.m_x = 110.0;
        self.m_appearances = 0;
        self.m_dodge_count = 0;
        self.active_screamer = -1;
        self.screamer_t = 0.0;
        self.screamer_cd = 45.0;
        self.screamer_count = 0;
        self.spawned_normal_by_band = [0; 4];
        self.wagons_by_band = [0; 4];
        self.combats_started = 0;
        self.combats_won = 0;
        self.combats_fled = 0;
        self.film_dark_sec = 0.0;
        self.film_developed = false;
        self.mutated_returnees.clear();
        self.known_true_names.clear();
        self.companion = None;
        self.companions_saved = 0;
        self.companions_lost = 0;
        self.dog_active = false;
        self.dog_fed = false;
        self.dog_lost = false;
        self.dog_x = 420.0;
        self.dog_warn_t = 0.0;
        self.dog_met_once = false;
        self.ticket_holes = 0;
        self.ticket_torn = false;
        self.ticket_forged = false;
        self.coal = 0;
        self.chalk_uses = 3;
        self.key_ring.clear();
        self.mirror_lie_known = false;
        self.photos_compared = 0;
        self.radio_listened = 0;
        self.luggage_opened = 0;
        self.sleep_debt = 0.0;
        self.microsleep_t = 0.0;
        self.dream_wagon_done = false;
        self.loco_hp = 120.0;
        self.loco_favor = 0;
        self.loco_turn = 0;
        self.loco_log.clear();
        self.ng_plus = self.meta.wins > 0;
        self.coupling = false;
        self.gust_t = 0.0;
        self.gust_active = false;
        self.uncoupled_wagons = 0;
        self.emergency_brakes = 0;
        self.silence_wagon_placed = false;
        self.noise_rings.clear();
        self.shadow_active = false;
        self.shadow_x = 680.0;
        self.shadow_duel_done = false;
        self.npc_arc_idx = 0;
        self.boss_mod_idx = self.rng.next_usize(content::BOSS_MODIFIERS.len());
        self.c_enemy_pressure = 0.0;
        self.c_passive_streak = 0;
        self.c_enemy_idx = None;
        self.c_phase = 0;
        self.has_active_run = true;
        self.save_dirty = true;
        self.gen_wagon(self.start_wagon);
        self.snap_camera();
        self.set_state(State::Intro);
        self.sfx("door");
    }

    pub fn gen_wagon(&mut self, num: i32) {
        if self.wagons.contains_key(&num) {
            return;
        }
        let mut w = Wagon::new(num);
        let mut wt = self.rng.next_usize(content::WAGON_TYPES.len());
        if wt as i32 == self.last_wagon_type {
            wt = (wt + 1) % content::WAGON_TYPES.len();
        }
        w.wagon_type = wt;
        self.last_wagon_type = wt as i32;

        // Pick among 22 normal themes; force Silence Wagon (22, V19) once in W7..14 and Dream Wagon (23, V16) when sleep_debt >= 55
        let mut th = if num != self.start_wagon && !self.dream_wagon_done && self.sleep_debt >= 55.0 && num <= self.start_wagon - 3 {
            self.dream_wagon_done = true;
            23
        } else if !self.silence_wagon_placed && num != self.start_wagon && (7..=14).contains(&num) && (num == 8 || self.rng.next_f32() < 0.35) {
            self.silence_wagon_placed = true;
            22
        } else {
            let mut t = self.rng.next_usize(22);
            if t as i32 == self.last_wagon_theme {
                t = (t + 1) % 22;
            }
            t
        };
        if th == 23 && self.last_wagon_theme == 23 { th = 0; }
        w.theme = th;
        self.last_wagon_theme = th as i32;
        w.layout = ((num.unsigned_abs() as usize + th) % 4) as u8;
        w.mood = self.rng.next_usize(content::WAGON_MOODS.len());
        w.light = self.rng.next_usize(content::WAGON_LIGHT.len());
        w.lock_tooth = self.rng.next_i32(4) as u8;
        for c in 0..COMPS {
            w.comp_lock_tooth[c] = ((num.unsigned_abs() as usize + c) % 4) as u8;
            w.window_stage[c] = (self.rng.next_i32(3)) as u8;
            w.has_photo[c] = self.rng.next_f32() < 0.22;
            w.tea_state[c] = match th {
                3 | 13 | 17 => if self.rng.next_f32() < 0.35 { 2 } else if self.rng.next_f32() < 0.45 { 3 } else { 0 }, // V15 drugged tea risk in dining/morgue/lab
                _ => if self.rng.next_f32() < 0.30 { 1 } else if self.rng.next_f32() < 0.45 { 3 } else { 0 },
            };
        }
        // V9 interior weather derived from theme & outer weather
        w.inner_weather = match th {
            1 => 2, // creeping frost
            2 => 1, // leaking rain
            5 | 19 => 3, // heat shimmer
            16 => 5, // steam fog
            23 => 4, // dream snow drift
            _ => if self.weather == W_RAIN && self.rng.next_f32() < 0.45 { 1 }
                 else if self.weather == W_SNOW && self.rng.next_f32() < 0.40 { 4 }
                 else { 0 },
        };
        // V11 mirror: honest everywhere except named "Кривое зеркало 4-го вагона" or circus!
        w.mirror_lying = num == 4 || th == 8;
        // V14 luggage kind: 0 normal, 1 breathing, 2 ticking, 3 npc-claimed
        w.luggage_kind = match self.rng.next_i32(10) {
            0..=4 => 0,
            5 | 6 => 1,
            7 | 8 => 2,
            _ => 3,
        };
        // V5 rare dog passenger encounter (~25% per run, guaranteed once if sleeper/platzkart/mail at W14)
        if !self.dog_met_once && !self.dog_lost && num != self.start_wagon
            && ((num == 14 && (th == 0 || th == 4 || th == 21)) || self.rng.next_f32() < 0.08)
        {
            self.dog_active = true;
            self.dog_met_once = true;
            self.dog_x = (self.px - 90.0).max(MIN_CORR_PX);
        }

        let mut pool: Vec<usize> = (0..content::COMP_DECOR.len()).collect();
        self.rng.shuffle(&mut pool);
        for c in 0..COMPS {
            w.decor[c] = pool[c % pool.len()];
            w.sign[c] = (w.decor[c] + c * 3) % content::COMP_SIGNS.len();
            w.passenger[c] = (w.decor[c] + c * 5) % content::COMP_PASSENGER.len();
            w.door_damage[c] = self.rng.next_i32(4) as u8;
            w.comp_action[c] = ((w.decor[c] + c) % 6) as u8;
        }

        // Banded NPC density (platzkart V1 is crowded with 3-4 NPCs!)
        let band = if num >= 26 { 0 } else if num >= 16 { 1 } else if num >= 6 { 2 } else { 3 };
        let npc_count = if th == 21 { 3 + self.rng.next_usize(2) } else if band <= 1 { 2 + self.rng.next_usize(2) } else { 1 + self.rng.next_usize(2) };
        let mut npc_slots: Vec<usize> = (0..COMPS).collect();
        self.rng.shuffle(&mut npc_slots);
        for n in 0..npc_count.min(COMPS) {
            let slot = npc_slots[n];
            w.npc_idx[slot] = self.rng.next_i32(4);
        }

        let d = Self::difficulty(num);
        let press = self.director();
        self.director_pressure = press;
        if num != self.start_wagon && (th == 7 || self.rng.next_f32() < 0.28 + d * 0.18) {
            w.fuse_broken = th != 7;
            let locked_n = if th == 7 { 3 + self.rng.next_usize(2) } else { 1 + self.rng.next_usize(2) };
            for k in 0..locked_n {
                let ci = (num.unsigned_abs() as usize + k * 3) % COMPS;
                w.comp_locked[ci] = true;
            }
        }
        if num != self.start_wagon && self.rng.next_f32() < 0.25 + d * 0.42 {
            let a = self.rng.next_usize(content::ANOMALIES.len());
            w.anomaly = a as i32;
            self.meta.seen_wagon_type[a] = true;
        }
        w.locked = num > 1 && num != self.start_wagon && (th == 7 || self.rng.next_f32() < 0.18 + d * 0.24);
        let sc_chance = if self.meta.chosen_keepsake == 4 { 0.42 } else { 0.24 };
        w.shortcut = (self.meta.runs >= 2 || self.meta.chosen_keepsake == 4) && self.rng.next_f32() < sc_chance;

        // Banded monster spawn director (N30 + rebalanced for 1.0+16)
        let mut enemies = match band {
            0 => if self.rng.next_f32() < 0.45 { 1 } else { 0 },
            1 => {
                let mut c = if self.rng.next_f32() < 0.35 { 2 } else { 1 };
                if num % 5 == 0 { c = 0; }
                c
            }
            2 => {
                let mut c = if self.rng.next_f32() < 0.55 { 2 } else { 1 };
                if num % 4 == 0 { c = 0; }
                c
            }
            _ => if self.rng.next_f32() < 0.45 { 3 } else { 2 },
        };
        if th == 10 || th == 23 { enemies = enemies.min(1); } // chapel & dream calmer
        if press > 0 && band >= 1 && self.rng.next_f32() < 0.30 { enemies += 1; }
        if press < 0 && enemies > 0 && self.rng.next_f32() < 0.45 { enemies -= 1; }
        enemies = enemies.clamp(0, 3);
        if num == self.start_wagon { enemies = 0; }
        self.wagons_by_band[band] += 1;
        self.spawned_normal_by_band[band] += enemies;

        for _ in 0..enemies {
            let roll = self.rng.next_i32(10);
            let (loc, mut ex, kind, sleeping, disguised, on_rack) = if roll < 3 {
                (-1, 950.0 + self.rng.next_i32(1850) as f32, 0u8, false, false, false)
            } else if roll < 5 {
                (-1, 1020.0 + self.rng.next_i32(1780) as f32, 3u8, false, false, true)
            } else if roll < 8 {
                (Self::unlocked_comp_for(&w, &mut self.rng), 255.0, 1u8, true, false, false)
            } else {
                let uc = Self::unlocked_comp_for(&w, &mut self.rng);
                if uc >= 0 { w.npc_idx[uc as usize] = -1; }
                (uc, 590.0, 2u8, false, true, false)
            };
            // Assign 1 of 7 distinct combat roles (Stalker, Ambusher, Blocker, Thrower, Swarm, Tank, Mimic)
            let role = if disguised || (th == 15 && self.rng.next_f32() < 0.45) {
                ROLE_MIMIC
            } else {
                match self.rng.next_i32(12) {
                    0..=2 => ROLE_STALKER,
                    3 | 4 => ROLE_AMBUSHER,
                    5 | 6 => ROLE_BLOCKER,
                    7 => ROLE_THROWER,
                    8 | 9 => ROLE_SWARM,
                    _ => ROLE_TANK,
                }
            };
            let rd = &content::ENEMY_ROLES[role as usize];
            let mut hp_e = (26.0 + d * 32.0 + if press > 0 { 5.0 } else { 0.0 }) * rd.hp_mul;
            let mut dmg_e = (8.0 + d * 9.0) * rd.dmg_mul;
            let spd_e = (46.0 + d * 38.0) * rd.spd_mul * if th == 12 { 0.82 } else { 1.0 }; // V1 greenhouse spores slow enemies!
            for prev in &w.enemies {
                if prev.loc == loc && (prev.x - ex).abs() < 84.0 {
                    ex = (ex + 96.0).min(if loc < 0 { MAX_CORR_PX - 80.0 } else { 860.0 });
                }
            }
            let mut en = Enemy::new(loc, ex, hp_e, spd_e, dmg_e);
            en.kind = kind;
            en.role = role;
            en.sleeping = sleeping;
            en.disguised = disguised || role == ROLE_MIMIC;
            en.on_rack = on_rack;
            // V3: ~40% of mid/late enemies carry a true name
            if d > 0.25 && self.rng.next_f32() < 0.45 {
                let base_n = self.scenario.min(4) * 4;
                en.true_name_idx = (base_n + self.rng.next_usize(4)) as i32;
            }
            // V1 Lab spawns occasional mutated enemies
            if th == 17 && self.rng.next_f32() < 0.45 {
                en.scar_level = 1;
                hp_e *= 1.12;
                dmg_e *= 1.12;
                en.hp = hp_e; en.max_hp = hp_e; en.dmg = dmg_e;
            }
            en.attack_variant = self.rng.next_i32(3) as u8;
            en.anim_state = if sleeping || en.disguised || on_rack { E_IDLE } else { E_APPEAR };
            en.state_t = if sleeping || en.disguised || on_rack { 0.0 } else { 0.65 };
            en.facing = if ex > self.px { -1 } else { 1 };
            w.enemies.push(en);
        }

        // V2: spawn any mutated returnee scheduled for this wagon or earlier!
        let mut ready = Vec::new();
        self.mutated_returnees.retain(|m| {
            if num <= m.spawn_wagon { ready.push(m.clone()); false } else { true }
        });
        for m in ready {
            let mut en = Enemy::new(-1, 1450.0 + self.rng.next_i32(900) as f32, 38.0 + d * 28.0, 56.0 + d * 26.0, (11.0 + d * 9.0) * 1.18);
            en.role = m.role;
            en.scar_level = m.scar_level.saturating_add(1).min(3);
            en.missing_limb = m.missing_limb;
            en.carrying_item = m.carrying_item;
            en.true_name_idx = m.true_name_idx;
            en.anim_state = E_IDLE;
            w.enemies.push(en);
        }

        // Adaptive scenario boss once near the locomotive (wagons 3..5)
        if !self.boss_spawned && !self.boss_dead && (3..=5).contains(&num) && num != self.start_wagon {
            self.boss_spawned = true;
            let bd = &content::BOSSES[self.scenario.min(4)];
            let mut boss = Enemy::new(-1, 2100.0, bd.hp, 66.0, bd.dmg);
            boss.kind = 4;
            boss.role = ROLE_BOSS;
            boss.is_boss = true;
            boss.boss_mod_idx = self.boss_mod_idx as i32;
            boss.true_name_idx = (self.scenario.min(4) * 4) as i32;
            boss.facing = -1;
            boss.anim_state = E_IDLE;
            w.enemies.push(boss);
        }

        // Loot placement across physically plausible spots (N9, N11, N20, N27 + V1 theme loot!)
        let loot_chance = 0.44 + if press < 0 { 0.16 } else { 0.0 } - if press > 0 { 0.06 } else { 0.0 }
            + if matches!(th, 3 | 4 | 6 | 14 | 17 | 20) { 0.12 } else { 0.0 };
        let kinds: &[&str] = match th {
            3 => &["food", "food", "battery", "sedative", "weapon"],
            6 => &["med", "bandage", "med", "sedative", "battery"],
            14 => &["weapon", "ammo", "bandage", "food", "gun"],
            17 => &["vamp", "adren", "sedative", "med", "battery"],
            20 => &["coat", "gloves", "boots", "weapon", "key", "battery"],
            _ => &["battery", "food", "med", "weapon", "battery", "food", "bandage", "adren", "sedative"],
        };
        let spots = [
            (LootSpot::UnderBed, if w.layout == 1 || w.layout == 2 { 760.0 } else if w.layout == 3 { 500.0 } else { 245.0 }),
            (LootSpot::UpperBerth, if w.layout == 1 || w.layout == 2 { 760.0 } else if w.layout == 3 { 500.0 } else { 255.0 }),
            (LootSpot::Table, if w.layout == 3 { 230.0 } else { 520.0 }),
            (LootSpot::Luggage, 660.0),
            (LootSpot::Window, if w.layout == 3 { 210.0 } else { 580.0 }),
            (LootSpot::Corner, if w.layout == 1 || w.layout == 2 { 340.0 } else { 735.0 }),
        ];
        for c in 0..COMPS {
            if self.rng.next_f32() < loot_chance {
                let (spot, sx) = spots[self.rng.next_usize(spots.len())];
                let mut l = Loot::new(c as i32, sx, kinds[self.rng.next_usize(kinds.len())]);
                l.spot = spot;
                w.loot.push(l);
            }
            if self.rng.next_f32() < 0.14 {
                let (spot, sx) = spots[self.rng.next_usize(spots.len())];
                let mut l = Loot::new(c as i32, sx, if self.rng.next_bool() { "memory" } else { "film" });
                l.spot = spot;
                if l.kind == "film" {
                    l.photosensitive = true;
                } else {
                    l.dark_only = self.rng.next_f32() < 0.45;
                }
                w.loot.push(l);
            }
            if self.rng.next_f32() < 0.05 + d * 0.03 {
                let mut l = Loot::new(c as i32, 340.0 + self.rng.next_i32(360) as f32, if self.gun { "ammo" } else { "gun" });
                l.spot = LootSpot::Luggage;
                w.loot.push(l);
            }
            if self.rng.next_f32() < 0.08 {
                let gear_k = ["coat", "gloves", "boots"][self.rng.next_usize(3)];
                let mut l = Loot::new(c as i32, 420.0 + self.rng.next_i32(280) as f32, gear_k);
                l.spot = LootSpot::UpperBerth;
                w.loot.push(l);
            }
        }
        // Corridor finds
        if self.rng.next_f32() < 0.78 {
            let mut l = Loot::new(-1, 680.0 + self.rng.next_i32(2040) as f32, kinds[self.rng.next_usize(kinds.len())]);
            l.spot = LootSpot::Floor;
            w.loot.push(l);
        }
        if w.anomaly == 2 {
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            w.loot.push(Loot::new(uc, 440.0, if self.rng.next_bool() { "med" } else { "battery" }));
        }
        // Improvised tool (#18)
        if self.rng.next_f32() < 0.55 {
            let tools = ["bottle", "belt", "rod", "glass"];
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            let mut l = Loot::new(uc, 340.0 + self.rng.next_i32(360) as f32, tools[self.rng.next_usize(tools.len())]);
            l.spot = LootSpot::Table;
            w.loot.push(l);
        }
        // Universal light-toggle entity (N16) in ~35% of non-start wagons
        if num != self.start_wagon && self.rng.next_f32() < 0.35 {
            w.has_light_entity = true;
            w.light_entity_comp = Self::unlocked_comp_for(&w, &mut self.rng);
        }
        // Memory of the train (#8)
        for k in 0..3 {
            if self.meta.chalk_wagons[k] == num && self.meta.chalk_comps[k] >= 0 && (self.meta.chalk_comps[k] as usize) < COMPS {
                let ci = self.meta.chalk_comps[k] as usize;
                w.chalk[ci] = true;
                w.old_chalk[ci] = true;
            }
        }
        if self.meta.dropped_wagon == num && !self.meta.dropped_kind.is_empty() {
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            w.loot.push(Loot::new(uc, 460.0, self.meta.dropped_kind.clone()));
        }
        if num == self.start_wagon && self.meta.last_death_wagon > 0 && !self.backpack_spawned {
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            w.loot.push(Loot::new(uc, 500.0, "backpack"));
            self.backpack_spawned = true;
        }
        // Ensure every locked vestibule door always has an obtainable key before it!
        if w.locked || th == 7 {
            Self::ensure_locked_key(&mut w, &mut self.rng);
        }
        // V1: Mail/Library/Boiler guaranteed theme bonuses
        if th == 19 {
            let mut l = Loot::new(-1, 1400.0, "coal");
            l.spot = LootSpot::Floor;
            w.loot.push(l);
        }
        if th == 11 {
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            w.loot.push(Loot::new(uc, 520.0, "memory"));
        }
        if th == 4 {
            let uc = Self::unlocked_comp_for(&w, &mut self.rng);
            w.loot.push(Loot::new(uc, 620.0, "key"));
        }
        self.wagons.insert(num, w);
    }

    fn unlocked_comp_for(w: &Wagon, rng: &mut Rng) -> i32 {
        for _ in 0..16 {
            let c = rng.next_usize(COMPS);
            if !w.comp_locked[c] {
                return c as i32;
            }
        }
        for c in 0..COMPS {
            if !w.comp_locked[c] {
                return c as i32;
            }
        }
        0
    }

    fn ensure_locked_key(w: &mut Wagon, rng: &mut Rng) {
        if w.loot.iter().any(|l| !l.taken && l.kind == "key" && (l.comp < 0 || !w.comp_locked[l.comp as usize])) {
            return;
        }
        let c = Self::unlocked_comp_for(w, rng);
        let mut l = Loot::new(c, 360.0 + rng.next_i32(280) as f32, "key");
        l.spot = LootSpot::Table;
        w.loot.push(l);
    }

    pub fn enter_smoking(&mut self, next: i32) {
        self.smoking = true;
        self.smoke_next = next;
        self.smoke_left_wagon = self.wagon;
        self.smoke_right_wagon = next;
        self.smoke_rested = false;
        self.smoke_loot_done = false;
        self.comp = -1;
        self.px = 500.0;
        self.display_px = 500.0;
        self.facing = 1;
        self.vx = 0.0;
        self.cam_x = 0.0;
        self.hidden = false;
        self.hide_blend = 0.0;
        self.hide_dir = 0;
        self.holding_breath = false;
        self.door_locked = false;
        self.barricaded = false;
        self.m_state = M_COOLDOWN;
        // Rebalance fix: do NOT reset Controller cooldown back to 40s on every vestibule crossing!
        self.m_cooldown = self.m_cooldown.max(14.0);
        self.m_loc = -1;
        self.m_leaving = false;
        self.quiet_moment_t = 6.0;
        self.transition_t = 0.45;
        self.transition_label = "КУРИЛКА · ТИХАЯ ЗОНА".to_string();
        self.banner("Курилка. Здесь безопасно. Можно передохнуть.");
        self.sfx("tea");
        self.save_dirty = true;
    }

    pub fn enter_wagon(&mut self, num: i32) {
        if num <= 0 {
            self.locomotive();
            return;
        }
        self.smoking = false;
        self.coupling = false;
        // V4: Companion stays for exactly 1 wagon then leaves safely with reward
        if let Some(comp) = self.companion.take() {
            if comp.alive && num != comp.origin_wagon {
                self.companions_saved += 1;
                let kt = self.rng.next_i32(4) as u8;
                let kn = content::KEY_NAMES[self.rng.next_usize(content::KEY_NAMES.len())];
                self.add_key(kt, kn);
                self.sanity = (self.sanity + 8.0).min(100.0);
                self.msg(format!("{} попрощался у двери и оставил тебе ключ.", comp.name));
            }
        }
        // V16: skipping rest across wagons builds sleep debt
        if self.wagon != num {
            self.sleep_debt = (self.sleep_debt + 9.0).clamp(0.0, 100.0);
        }
        self.wagon = num;
        self.comp = -1;
        self.gen_wagon(num);
        if self.cur().map(|w| w.theme == 23).unwrap_or(false) {
            self.sleep_debt = 0.0;
            self.banner("ВАГОН СНА — собран из твоей вины");
        }
        if self.cur().map(|w| w.theme == 22).unwrap_or(false) {
            self.banner("ВАГОН ТИШИНЫ — звук виден кругами, Он слышит ×2");
        }
        if let Some(w) = self.wagons.get_mut(&num) {
            w.visited = true;
        }
        if num < self.start_wagon {
            self.meta.stamps[0] = true;
        }
        self.hidden = false;
        self.hide_blend = 0.0;
        self.hide_dir = 0;
        self.holding_breath = false;
        self.door_locked = false;
        self.barricaded = false;
        self.wagon_visited_any_comp = false;
        if self.delay_wagons > 0 {
            self.delay_wagons -= 1;
            if self.delay_wagons == 0 {
                if self.delay_kind > 0 {
                    let s = content::DELAYED_GOOD[self.scenario.min(4)];
                    self.sanity = (self.sanity + 12.0).min(100.0);
                    self.food += 1;
                    self.open_note("Эхо выбора", s);
                } else if self.delay_kind < 0 {
                    let s = content::DELAYED_BAD[self.scenario.min(4)];
                    self.sanity = (self.sanity - 10.0).max(0.0);
                    self.m_cooldown = (self.m_cooldown - 18.0).max(8.0);
                    self.open_note("Эхо выбора", s);
                }
                self.delay_kind = 0;
            }
        }
        let th = self.cur().map(|w| w.theme).unwrap_or(0);
        self.transition_t = 0.45;
        self.transition_label = format!("ВАГОН {} · {}", num, content::CARRIAGE_THEMES[th].to_uppercase());
        self.save_dirty = true;
    }

    pub fn trigger_event(&mut self) {
        let mut cands: Vec<&'static EventDef> = Vec::new();
        for ev in &content::SCENARIO_EVENTS[self.scenario.min(4)] {
            if !self.used_events.contains(ev.title) {
                cands.push(ev);
            }
        }
        for ev in &content::COMMON_EVENTS {
            if !self.used_events.contains(ev.title) {
                cands.push(ev);
            }
        }
        if cands.is_empty() {
            return;
        }
        let ev = cands[self.rng.next_usize(cands.len())];
        self.used_events.insert(ev.title.to_string());
        self.current_event = Some(ev);
        self.ending_choice = false;
        self.event_t_reset();
        self.set_state(State::Event);
        self.sfx("scroll");
    }

    fn event_t_reset(&mut self) {
        self.moving = false;
        self.vx = 0.0;
        self.dest_x = -1.0;
    }

    pub fn apply_effect(&mut self, code: &str) {
        for tok in code.split_whitespace() {
            if let Some(pos) = tok.find(|c| c == '+' || c == '-') {
                let k = &tok[..pos];
                let val: i32 = tok[pos..].parse().unwrap_or(0);
                match k {
                    "hp" => self.hp = (self.hp + val as f32).clamp(1.0, 100.0),
                    "san" => self.sanity = (self.sanity + val as f32).clamp(0.0, 100.0),
                    "bat" => self.battery = (self.battery + val as f32).clamp(0.0, 100.0),
                    "food" => self.food = (self.food + val).max(0),
                    "med" => self.med = (self.med + val).max(0),
                    "ammo" => self.ammo = (self.ammo + val).max(0),
                    "key" => self.keys = (self.keys + val).max(0),
                    "noise" => self.noise = (self.noise + val as f32).max(0.0),
                    "monster" => self.m_cooldown = (self.m_cooldown - val as f32 * 14.0).clamp(6.0, 90.0),
                    "memory" => if val > 0 { self.gain_memory(); },
                    "ticket" => self.tickets_earned += val.max(0),
                    "delay" => {
                        self.delay_kind = val.signum();
                        self.delay_wagons = 2 + self.rng.next_i32(2);
                    }
                    _ => {}
                }
            }
        }
    }

    pub fn choose_event(&mut self, idx: usize) {
        if self.state != State::Event {
            return;
        }
        if self.ending_choice {
            if self.true_ending {
                self.finish_true_ending(idx);
            } else {
                self.finish_ending(idx);
            }
            return;
        }
        let Some(ev) = self.current_event else {
            self.set_state(State::Play);
            return;
        };
        let eff = if idx == 0 { ev.ea } else { ev.eb };
        if eff.contains("key-1") && self.keys <= 0 {
            self.sfx("no");
            self.msg("Нужен ключ! Найди его в открытых купе.");
            return;
        }
        if eff.contains("food-1") && self.food <= 0 {
            self.sfx("no");
            self.msg("У тебя нет еды для обмена.");
            return;
        }
        self.apply_effect(eff);
        if eff.contains("key-1") && self.keys <= 0 {
            let w_num = self.wagon;
            if let Some(w) = self.wagons.get_mut(&w_num) {
                if w.locked && !w.unlocked {
                    Self::ensure_locked_key(w, &mut self.rng);
                }
            }
        }
        if idx == 0 { self.helped_count += 1; } else { self.stole_count += 1; }
        self.sfx("pickup");
        self.vibrate_ms = 26;
        self.current_event = None;
        self.set_state(State::Play);
        self.msg("Выбор сделан. Поезд запомнил.");
        self.save_dirty = true;
    }

    pub fn gain_memory(&mut self) {
        self.memories += 1;
        let idx = self.scenario.min(4);
        self.meta.truth[idx] = (self.meta.truth[idx] + 1).min(5);
        let san_gain = 4.0 + if self.meta.chosen_keepsake == 1 { 4.0 } else { 0.0 };
        self.sanity = (self.sanity + san_gain).min(100.0);
        let mem_idx = ((self.memories - 1).max(0) as usize) % 5;
        let txt = self.sc().memories[mem_idx];
        self.float_text(self.px, 260.0, "+ПАМЯТЬ", 0xFFFFD166);
        self.open_note("Воспоминание", txt);
        self.save_dirty = true;
    }

    pub fn true_ending_unlocked(&self) -> bool {
        self.meta.truth.iter().all(|&t| t >= 3)
    }

    pub fn assembled_wagon_zero_text(&self) -> String {
        format!(
            "Ты открываешь дверь ВАГОНА 0.\n\nПоезд собрал твою историю из обломков:\n• Помог пассажирам: {}\n• Украл / отнял: {}\n• Прятался в темноте: {} раз\n• Скримеров пережил: {}\n• Выиграно боёв: {}\n\nВсе пять лиц в окнах — одно лицо. Твоё.",
            self.helped_count, self.stole_count, self.hid_total_count, self.screamer_count, self.combats_won
        )
    }

    pub fn wagon_zero(&mut self) {
        if !self.true_ending_unlocked() {
            self.sfx("no");
            self.msg("Нужно минимум 3 фрагмента правды в каждой из 5 историй.");
            return;
        }
        self.ending_choice = true;
        self.true_ending = true;
        self.meta.stamps[5] = true;
        self.current_event = Some(&content::COMMON_EVENTS[0]);
        self.set_state(State::Event);
    }

    pub fn locomotive(&mut self) {
        self.smoking = false;
        self.coupling = false;
        self.ending_choice = false;
        self.true_ending = false;
        self.loco_hp = 120.0;
        self.loco_favor = if self.coal > 0 { 1 } else { 0 } + if self.companions_saved > 0 { 1 } else { 0 };
        self.loco_turn = 1;
        self.loco_log = "Локомотив дышит горячим паром. Он ждёт твоего хода.".to_string();
        self.set_state(State::Locomotive);
        self.sfx("loco_breath");
    }

    pub fn locomotive_handle(&mut self, id: &str) {
        if self.state != State::Locomotive { return; }
        self.loco_turn += 1;
        match id {
            "loco_feed" => {
                if self.coal > 0 {
                    self.coal -= 1;
                    self.loco_favor += 2;
                    self.loco_log = "Уголь гудит в топке. Пар стал теплее (+2 доверия).".into();
                } else if self.food > 0 {
                    self.food -= 1;
                    self.loco_favor += 1;
                    self.loco_log = "Ты бросил паёк в жар — топка приняла (+1 доверия).".into();
                } else {
                    self.sanity = (self.sanity - 8.0).max(4.0);
                    self.loco_favor += 1;
                    self.loco_log = "Нечем кормить — отдал частичку памяти (+1 доверия).".into();
                }
                self.sfx("loco_furnace");
                self.vibrate_ms = 40;
                if self.loco_favor >= 3 {
                    self.finish_ending(3); // Bargain ending
                }
            }
            "loco_bargain" => {
                if self.ticket_holes >= 3 || self.memories >= 2 {
                    self.loco_favor += 2;
                    self.loco_log = "«Твой билет уже оплачен». Давление падает.".into();
                    self.sfx("loco_bargain");
                    if self.loco_favor >= 3 {
                        self.finish_ending(0); // Accept / Stop ending
                    }
                } else {
                    self.loco_favor += 1;
                    self.loco_log = "Машина слушает, но требует ещё дыр в билете или памяти.".into();
                    self.sfx("loco_breath");
                }
            }
            "loco_strike" => {
                let d = 24.0 + self.weapon_dmg as f32 * 0.9 + self.atk_bonus() as f32;
                self.loco_hp = (self.loco_hp - d).max(0.0);
                self.hp = (self.hp - 8.0).max(1.0);
                self.shake_t = 0.25;
                self.sfx("hit");
                self.vibrate_ms = 65;
                self.loco_log = format!("Удар по топке (-{} прочности локомотива, пар обжёг тебя -8 ЗД).", d as i32);
                if self.loco_hp <= 0.0 {
                    self.finish_ending(4); // Destroy / Rebel ending
                }
            }
            "loco_punch" => {
                // V6 final ticket hole choice
                self.ticket_holes = 5;
                self.sfx("ticket_punch");
                self.finish_ending(if self.true_ending_unlocked() { 0 } else if self.stole_count > self.helped_count { 2 } else { 1 });
            }
            "loco_stop" => {
                self.sfx("brake_screech");
                self.finish_ending(if self.helped_count >= self.stole_count { 0 } else { 1 });
            }
            _ => {}
        }
    }

    pub fn finish_ending(&mut self, idx: usize) {
        self.won = true;
        self.ending_choice = false;
        self.current_event = None;
        self.end_title = match idx {
            3 => "СДЕЛКА С ТОПКОЙ",
            4 => "СЛОМАННЫЙ ПАРОВОЗ",
            _ => "ЛОКОМОТИВ",
        }.to_string();
        let sc = self.sc();
        self.end_text = match idx {
            0 => sc.ending_accept,
            1 => sc.ending_escape,
            2 => sc.ending_stay,
            3 => sc.ending_bargain,
            _ => sc.ending_destroy,
        }.to_string();
        if self.companions_saved > 0 {
            self.end_text.push_str(&format!("\n\nСпасённых попутчиков: {}.", self.companions_saved));
        }
        if self.companions_lost > 0 {
            self.end_text.push_str(&format!("\nПогибших попутчиков: {}.", self.companions_lost));
        }
        if self.dog_active && !self.dog_lost {
            self.end_text.push_str("\nСобака сошла на перрон рядом с тобой.");
        }
        self.end_text.push_str("\n\nОткрыта Новая Игра+: следующий пассажир.");
        self.meta.ng_plus_runs += 1;
        self.settle_run(true);
        self.set_state(State::End);
        self.sfx("victory");
    }

    pub fn finish_true_ending(&mut self, _idx: usize) {
        self.won = true;
        self.ending_choice = false;
        self.current_event = None;
        self.end_title = "ВАГОН 0".to_string();
        self.end_text = self.assembled_wagon_zero_text();
        self.meta.stamps[5] = true;
        self.settle_run(true);
        self.set_state(State::End);
        self.sfx("victory");
    }

    fn derive_lesson(cause: &str) -> &'static str {
        if cause.contains("Рассудок") {
            "Держи рассудок выше нуля: свет, чай у самовара, курилка и седативное спасут."
        } else if cause.contains("Контролёр") {
            "Когда фонарь мигает синим — у тебя 7–10 секунд: гаси свет и прячься под полку."
        } else if cause.contains("Кровотечение") {
            "Останавливай кровь бинтом или лекарством сразу после боя."
        } else {
            "В бою целься в руки/ноги врага и не забывай про защиту для восстановления сил."
        }
    }

    pub fn die(&mut self, cause: &str) {
        if self.state == State::End {
            return;
        }
        let lesson = Self::derive_lesson(cause).to_string();
        self.won = false;
        self.c_enemy_idx = None;
        self.end_title = "ПОЕЗД ИДЁТ ДАЛЬШЕ".to_string();
        self.last_death_lesson = lesson.clone();
        self.end_text = format!(
            "Причина: {}\nМесто: {} из {}.\n\nУрок в журнал:\n{}",
            cause, self.where_str(), WAGONS, lesson
        );
        self.meta.last_death_wagon = self.wagon;
        self.meta.last_death_scenario = self.scenario as i32;
        self.meta.lost_food = self.food.min(2);
        self.meta.lost_med = self.med.min(1);
        self.meta.lost_bat = (self.battery / 3.0) as i32;
        self.meta.add_learned_hint(&lesson);
        if !self.tool.is_empty() {
            self.meta.dropped_wagon = self.wagon;
            self.meta.dropped_kind = self.tool.clone();
        } else if self.food > 0 {
            self.meta.dropped_wagon = self.wagon;
            self.meta.dropped_kind = "food".to_string();
        }
        self.meta.player_handwriting = format!("Я дошёл до вагона {}. {}", self.wagon, lesson);
        if self.fear_hide_count >= self.fear_rush_count && self.fear_hide_count >= 2 {
            self.meta.controller_memory = 1;
        } else if self.fear_rush_count >= 2 {
            self.meta.controller_memory = 2;
        } else if self.fear_light_sec >= 60.0 {
            self.meta.controller_memory = 3;
        }
        self.settle_run(false);
        self.set_anim("death", 1.2);
        self.set_state(State::End);
        self.sfx("death");
    }

    fn settle_run(&mut self, win: bool) {
        self.has_active_run = false;
        self.save_dirty = true;
        self.meta.runs += 1;
        if win {
            self.meta.wins += 1;
            self.meta.scenario_win[self.scenario.min(4)] = true;
        } else {
            self.meta.deaths += 1;
        }
        self.meta.keepsake[self.scenario.min(4)] = true;
        self.tickets_earned += self.wagons_passed + self.memories * 2 + if win { 20 } else { 0 };
        self.meta.tickets += self.tickets_earned;
    }

    pub fn loot_name(k: &str) -> &'static str {
        match k {
            "battery" => "батарейки",
            "food" => "еда",
            "med" => "лекарство",
            "bandage" => "бинт",
            "adren" => "адреналин",
            "sedative" => "седативное",
            "vamp" => "сыворотка",
            "key" => "ключ",
            "weapon" => "оружие",
            "gun" => "пистолет",
            "ammo" => "патроны",
            "memory" => "фрагмент",
            "film" => "плёнка",
            "bottle" => "бутылка",
            "belt" => "ремень",
            "rod" => "штанга",
            "glass" => "осколок",
            "coat" => "пальто",
            "gloves" => "перчатки",
            "boots" => "ботинки",
            "backpack" => "рюкзак",
            "ticket" => "билет",
            "coal" => "уголь",
            "chalk" => "мел",
            _ => "предмет",
        }
    }

    pub fn tool_name(k: &str) -> &'static str {
        match k {
            "bottle" => "Бутылка",
            "belt" => "Ремень",
            "rod" => "Штанга",
            "glass" => "Осколок",
            _ => "—",
        }
    }

    pub fn nearest_enemy_idx(&self) -> Option<usize> {
        let w = self.cur()?;
        let mut best: Option<(usize, f32)> = None;
        for (i, e) in w.enemies.iter().enumerate() {
            if e.dead || e.loc != self.comp || e.sleeping || e.on_rack {
                continue;
            }
            let d = (e.x - self.px).abs();
            if best.map(|(_, bd)| d < bd).unwrap_or(true) {
                best = Some((i, d));
            }
        }
        best.map(|(i, _)| i)
    }

    pub fn nearest_enemy_dist(&self) -> f32 {
        let Some(w) = self.cur() else { return 9999.0 };
        let Some(i) = self.nearest_enemy_idx() else { return 9999.0 };
        (w.enemies[i].x - self.px).abs()
    }

    pub fn enemy_here(&self) -> bool {
        self.cur()
            .map(|w| w.enemies.iter().any(|e| !e.dead && e.loc == self.comp))
            .unwrap_or(false)
    }

    pub fn combat_active(&self) -> bool {
        if self.smoking || self.hidden || self.hide_dir != 0 {
            return false;
        }
        let d = self.nearest_enemy_dist();
        let reach = content::find_weapon(&self.weapon).reach;
        d <= reach + 55.0
    }

    pub fn resolve_target(&self) -> Target {
        let mut t = Target::default();
        if self.state != State::Play {
            return t;
        }
        if self.hide_dir > 0 {
            t.kind = TargetKind::HideToggle; t.label = "ОТМЕНА".into(); t.style = 1; return t;
        }
        if self.hide_dir < 0 {
            t.kind = TargetKind::HideToggle; t.label = "ВЫЛЕЗТИ".into(); t.style = 1; return t;
        }
        if self.hidden {
            t.kind = TargetKind::HideToggle; t.label = "ВЫЛЕЗТИ".into(); t.style = 1; return t;
        }
        // V18: Exterior swaying coupling between wagons (strictly <= 3 buttons!)
        if self.coupling {
            t.kind = TargetKind::CouplingCross;
            t.label = if self.gust_active { "ПОРЫВ!" } else { "ПЕРЕЙТИ" }.into();
            t.style = if self.gust_active { 2 } else { 1 };
            return t;
        }
        if self.smoking {
            if self.px >= 700.0 {
                t.kind = TargetKind::SmokeRight; t.x = 840.0;
                t.label = format!("ВАГОН {}", self.smoke_right_wagon); t.style = 1; return t;
            }
            if self.px <= 300.0 {
                t.kind = TargetKind::SmokeLeft; t.x = 160.0;
                t.label = format!("ВАГОН {}", self.smoke_left_wagon); t.style = 0; return t;
            }
            t.kind = TargetKind::SmokeRest; t.x = 500.0;
            t.label = if self.smoke_rested { "ПЕРЕДЫХ" } else { "ОТДОХНУТЬ" }.into();
            t.style = 3; return t;
        }
        // Combat ALWAYS has priority over doors/windows/items (#33)
        if self.combat_active() {
            let idx = self.nearest_enemy_idx().unwrap_or(0) as i32;
            t.kind = TargetKind::Combat;
            t.idx = idx;
            t.style = 2;
            t.label = if self.gun && self.ammo > 0 && self.nearest_enemy_dist() > 165.0 {
                "ВЫСТРЕЛ"
            } else {
                "АТАКА"
            }
            .into();
            return t;
        }
        let Some(w) = self.cur() else { return t };
        if self.comp >= 0 {
            let ci = self.comp as usize;
            let exit_x = self.layout_exit_x();
            // Standing directly at the compartment exit door always exposes ExitComp over distant loot
            if (self.px - exit_x).abs() < 95.0 {
                let closer_loot = w.loot.iter().any(|l| {
                    !l.taken && l.comp == self.comp && !(l.dark_only && self.flashlight && self.battery > 0.0) && (l.x - self.px).abs() < 55.0
                });
                if !closer_loot {
                    t.kind = TargetKind::ExitComp; t.x = exit_x; t.label = "ВЫЙТИ".into(); t.style = 3; return t;
                }
            }
            // Generous loot pickup (N27: dark-only items hidden while light ON)
            let mut best_l: Option<(&Loot, f32)> = None;
            for l in &w.loot {
                if l.taken || l.comp != self.comp || (l.dark_only && self.flashlight && self.battery > 0.0) {
                    continue;
                }
                let d = (l.x - self.px).abs();
                if d < 185.0 && best_l.map(|(_, bd)| d < bd).unwrap_or(true) {
                    best_l = Some((l, d));
                }
            }
            if let Some((l, _)) = best_l {
                t.kind = TargetKind::Loot; t.x = l.x; t.style = 1;
                t.label = format!("ВЗЯТЬ");
                return t;
            }
            if (self.px - exit_x).abs() < 190.0 {
                t.kind = TargetKind::ExitComp; t.x = exit_x; t.label = "ВЫЙТИ".into(); t.style = 3; return t;
            }
            for (ei, e) in w.enemies.iter().enumerate() {
                if !e.dead && e.loc == self.comp && e.sleeping && (self.px - self.layout_hide_x()).abs() < 170.0 {
                    t.kind = TargetKind::BunkLurker; t.idx = ei as i32; t.x = self.layout_hide_x();
                    t.label = "ПОЛКА".into(); t.style = 2; return t;
                }
            }
            if w.npc_idx[ci] >= 0 && (self.px - 640.0).abs() < 185.0 {
                t.kind = TargetKind::Npc; t.idx = ci as i32; t.x = 640.0;
                t.label = "ГОВОРИТЬ".into(); t.style = 3; return t;
            }
            let hide_x = self.layout_hide_x();
            if (self.px - hide_x).abs() < 155.0 {
                t.kind = TargetKind::Hide; t.x = hide_x; t.label = "СПРЯТАТЬСЯ".into(); t.style = 1; return t;
            }
            if !w.tea_done[ci] && (self.px - 455.0).abs() < 155.0 {
                t.kind = TargetKind::Tea; t.x = 455.0;
                t.label = if w.tea_state[ci] == 3 && w.npc_idx[ci] >= 0 { "УГОСТИТЬ" } else { "ЧАЙ" }.into();
                t.style = if w.tea_state[ci] == 2 { 2 } else { 3 }; return t;
            }
            if w.has_photo[ci] && w.photo_views[ci] < 2 && (self.px - 360.0).abs() < 135.0 {
                t.kind = TargetKind::Photo; t.x = 360.0;
                t.label = if w.photo_views[ci] == 0 { "ФОТО" } else { "ФОТО x2" }.into();
                t.style = 1; return t;
            }
            if !w.comp_action_done[ci] && (self.px - 520.0).abs() < 165.0 {
                t.kind = TargetKind::CompAct; t.x = 520.0;
                t.label = ["ОБЫСК", "ОСМОТР", "ЗАГАДКА", "ПОМОЩЬ", "ПРОВЕР.", "СЛЕД"][w.comp_action[ci] as usize % 6].into();
                t.style = 1; return t;
            }
            let wx = self.layout_window_x();
            if (self.px - wx).abs() < 220.0 {
                t.kind = if w.window_checked[ci] { TargetKind::Note } else { TargetKind::Window };
                t.x = wx;
                t.label = if w.window_checked[ci] { "ЗАПИСКА" } else { "ОКНО" }.into();
                t.style = 1; return t;
            }
            t.kind = TargetKind::Rest; t.x = hide_x; t.label = "ОТДЫХ".into();
            t.style = 3; t.disabled = w.rested[ci];
            return t;
        }
        // Corridor (0..3200)
        if self.bleeding && self.tool == "belt" {
            t.kind = TargetKind::ToolBelt; t.label = "ПЕРЕВЯЗ.".into(); t.style = 1; return t;
        }
        if self.m_wagon == self.wagon && self.m_loc == -1 && self.m_state >= M_ENTER && self.tool == "bottle" {
            t.kind = TargetKind::ToolBottle; t.label = "БРОСИТЬ".into(); t.style = 1; return t;
        }
        if self.px >= RIGHT_EXIT_X - 185.0
            && (RIGHT_EXIT_X - self.px).abs() <= (self.px - DOOR_X[COMPS - 1]).abs()
        {
            t.kind = TargetKind::RightExit; t.x = RIGHT_EXIT_X - 25.0;
            t.label = if self.wagon == 1 { "ЛОКОМ." } else if w.locked && !w.unlocked { "ОТКРЫТЬ" } else { "ВПЕРЁД" }.into();
            t.style = if w.locked && !w.unlocked { 2 } else { 1 }; return t;
        }
        if self.px <= LEFT_EXIT_X + 185.0
            && (self.px - LEFT_EXIT_X).abs() <= (DOOR_X[0] - self.px).abs()
        {
            t.kind = TargetKind::LeftExit; t.x = LEFT_EXIT_X + 25.0;
            t.label = if self.wagon < WAGONS { "НАЗАД" } else { "ТУПИК" }.into();
            t.disabled = self.wagon >= WAGONS; return t;
        }
        // During Controller warning/chase, prioritize an adjacent unlocked door over corridor loot/props.
        if self.m_state == M_WARNING || (self.m_wagon == self.wagon && self.m_state >= M_ENTER && self.m_state != M_LEAVE) {
            for (i, &dx) in DOOR_X.iter().enumerate() {
                if !w.comp_locked[i] && (dx - self.px).abs() < 75.0 {
                    t.kind = TargetKind::Door; t.idx = i as i32; t.x = dx;
                    t.label = format!("ВОЙТИ {}", i + 1); t.style = 1;
                    return t;
                }
            }
        }
        // Corridor loot
        let mut best_cl: Option<(&Loot, f32)> = None;
        for l in &w.loot {
            if l.taken || l.comp != -1 || (l.dark_only && self.flashlight && self.battery > 0.0) {
                continue;
            }
            let d = (l.x - self.px).abs();
            if d < 155.0 && best_cl.map(|(_, bd)| d < bd).unwrap_or(true) {
                best_cl = Some((l, d));
            }
        }
        if let Some((l, _)) = best_cl {
            t.kind = TargetKind::Loot; t.x = l.x; t.label = "ВЗЯТЬ".into(); t.style = 1; return t;
        }
        // V5: Dog passenger feed prompt
        if self.dog_active && !self.dog_lost && !self.dog_fed && self.food > 0 && (self.px - self.dog_x).abs() < 120.0 {
            t.kind = TargetKind::Dog; t.x = self.dog_x; t.label = "ПЁС +ЕДА".into(); t.style = 3; return t;
        }
        // Corridor interactables between doors (N31 + N21 #2 + V11 mirror + V12 radio + V14 luggage)
        if !self.flashlight && !w.dark_wall_read && (self.px - DARK_WALL_X).abs() < 110.0 {
            t.kind = TargetKind::DarkWall; t.x = DARK_WALL_X; t.label = "НАДПИСЬ".into(); t.style = 1; return t;
        }
        if self.flashlight && !w.mirror_read && (self.px - DARK_WALL_X).abs() < 105.0 {
            t.kind = TargetKind::Mirror; t.x = DARK_WALL_X; t.label = "ЗЕРКАЛО".into(); t.style = 1; return t;
        }
        if !w.radio_heard && (self.px - RADIO_CORR_X).abs() < 110.0 {
            t.kind = TargetKind::Radio; t.x = RADIO_CORR_X; t.label = "РАДИО".into(); t.style = 1; return t;
        }
        if w.theme == 19 && !w.coal_taken && (self.px - KETTLE_CORR_X).abs() < 105.0 {
            t.kind = TargetKind::BoilerCoal; t.x = KETTLE_CORR_X; t.label = "УГОЛЬ".into(); t.style = 1; return t;
        }
        if w.fuse_broken && !w.fuse_fixed && (self.px - FUSE_X).abs() < 115.0 {
            t.kind = TargetKind::Fuse; t.x = FUSE_X; t.label = "ЩИТОК".into(); t.style = 1; return t;
        }
        if w.shortcut && self.wagon > 1 && (self.px - SHORTCUT_X).abs() < 110.0 {
            t.kind = TargetKind::Shortcut; t.x = SHORTCUT_X; t.label = "ПЕРЕХОД".into(); t.style = 3; return t;
        }
        if !w.corr_kettle_done && (self.px - KETTLE_CORR_X).abs() < 95.0 {
            t.kind = TargetKind::CorrKettle; t.x = KETTLE_CORR_X; t.label = "КИПЯТОК".into(); t.style = 3; return t;
        }
        if !w.corr_cubby_done && (self.px - CUBBY_CORR_X).abs() < 95.0 {
            t.kind = TargetKind::CorrCubby; t.x = CUBBY_CORR_X; t.label = "ШКАФ".into(); t.style = 1; return t;
        }
        if !w.corr_luggage_done && (self.px - LUGGAGE_CORR_X).abs() < 95.0 {
            t.kind = TargetKind::CorrLuggage; t.x = LUGGAGE_CORR_X;
            t.label = match w.luggage_kind { 1 => "ДЫШИТ?", 2 => "ТИКАЕТ?", 3 => "ЧУЖОЙ", _ => "БАГАЖ" }.into();
            t.style = if w.luggage_kind > 0 { 2 } else { 1 }; return t;
        }
        if !w.corr_berth_done && (self.px - BERTH_CORR_X).abs() < 95.0 {
            t.kind = TargetKind::CorrBerth; t.x = BERTH_CORR_X; t.label = "ДИВАН".into(); t.style = 3; return t;
        }
        // Nearest of 8 real doors
        let mut best_d: Option<(usize, f32)> = None;
        for (i, &dx) in DOOR_X.iter().enumerate() {
            let d = (dx - self.px).abs();
            if d < 165.0 && best_d.map(|(_, bd)| d < bd).unwrap_or(true) {
                best_d = Some((i, d));
            }
        }
        if let Some((i, _)) = best_d {
            t.kind = TargetKind::Door; t.idx = i as i32; t.x = DOOR_X[i];
            if w.comp_locked[i] && !w.knocked[i] {
                t.label = "СТУЧАТЬ".into(); t.style = 1;
            } else if w.comp_locked[i] {
                t.label = if self.keys > 0 { "КЛЮЧ" } else { "ВЗЛОМ" }.into(); t.style = 2;
            } else {
                t.label = format!("ВОЙТИ {}", i + 1); t.style = 1;
            }
            return t;
        }
        t
    }

    pub fn main_action_label(&self) -> String {
        self.resolve_target().label
    }
    pub fn main_action_style(&self) -> u8 {
        self.resolve_target().style
    }
    pub fn main_action_available(&self) -> bool {
        let t = self.resolve_target();
        t.kind != TargetKind::None && !t.disabled
    }

    /// Secondary button (strictly keeping ≤3 buttons total in PLAY!).
    /// Context: Breath-hold while hidden; Hide when near bunk (N27 separates Hide from Take!);
    /// Rest when in comp & calm; else Flashlight toggle (with draw/holster anim).
    pub fn sec_button_label(&self) -> String {
        if self.coupling { return "ОТЦЕПИТЬ".into(); }
        if self.hide_dir > 0 { return "ОТМЕНА".into(); }
        if self.hidden {
            if self.breath_exhaust_t > 0.0 { return "ВОЗДУХ!".into(); }
            return if self.holding_breath { "ВЫДОХ".into() } else { "ЗАДЕРЖ.".into() };
        }
        if self.comp >= 0 && !self.smoking {
            let t = self.resolve_target();
            if t.kind == TargetKind::Loot && (self.px - self.layout_hide_x()).abs() < 165.0 {
                return "СПРЯТАТЬСЯ".into();
            }
        }
        if self.battery <= 0.0 && self.batteries > 0 {
            return "БАТАРЕЯ".into();
        }
        if self.flashlight { "СВЕТ ВЫКЛ".into() } else { "ФОНАРЬ".into() }
    }

    pub fn sec_button_style(&self) -> u8 {
        if self.coupling { return 2; }
        if self.hidden {
            return if self.breath_exhaust_t > 0.0 { 2 } else if self.holding_breath { 3 } else { 1 };
        }
        if self.battery <= 0.0 && self.batteries > 0 { return 1; }
        if self.flashlight { 1 } else { 0 }
    }

    pub fn sec_button_disabled(&self) -> bool {
        if self.coupling { return false; }
        if self.hidden && self.breath_exhaust_t > 0.0 { return true; }
        !self.hidden && self.battery <= 0.0 && self.batteries <= 0 && !self.flashlight
    }

    pub fn press_secondary(&mut self) {
        if self.state != State::Play { return; }
        if self.coupling { self.coupling_uncouple(); return; }
        if self.hidden { self.hold_breath(); return; }
        if self.hide_dir > 0 { self.hide_dir = -1; self.sfx("ui_soft"); return; }
        if self.comp >= 0 && !self.smoking {
            let t = self.resolve_target();
            if t.kind == TargetKind::Loot && (self.px - self.layout_hide_x()).abs() < 165.0 {
                self.hide();
                return;
            }
        }
        self.toggle_flashlight();
    }

    pub fn move_hero(&mut self, dir: i32, dt: f32) {
        if self.state != State::Play || self.hidden || self.hide_dir != 0 || self.door_anim_t > 0.0 || self.rest_t > 0.0 || dir == 0 {
            return;
        }
        let dir = if dir > 0 { 1 } else { -1 };
        if dir != self.facing {
            self.last_facing = self.facing;
            self.facing = dir;
            self.turn_t = 0.22;
        }
        let base_sp = if self.comp < 0 && !self.smoking { 350.0 } else { 290.0 };
        let sprint = self.stamina > 25.0 && self.m_wagon == self.wagon && self.m_state >= M_ENTER;
        let theme_spd = if self.cur().map(|w| w.theme == 2).unwrap_or(false) { 0.80 } else { 1.0 }; // V1 flooded wading
        let sp = if sprint { 435.0 } else { base_sp } * if self.limp { 0.72 } else { 1.0 } * theme_spd;
        let prev = self.px;
        self.px = (self.px + dir as f32 * sp * dt).clamp(self.min_px(), self.max_px());
        let moved = (self.px - prev).abs();
        self.vx = if dt > 0.0001 { (self.px - prev) / dt } else { 0.0 };
        self.moving = moved > 0.01;
        self.move_t = 0.12;
        self.walk_t += moved / 54.0;
        self.visual_tilt = dir as f32 * 3.2;
        if sprint && moved > 0.0 {
            self.stamina = (self.stamina - dt * 11.0).max(0.0);
        }
        let flood_n = if self.cur().map(|w| w.theme == 2).unwrap_or(false) { 0.35 } else { 0.0 };
        let spore_n = if self.cur().map(|w| w.theme == 12).unwrap_or(false) { 0.65 } else { 1.0 };
        self.noise = (self.noise + dt * (0.45 + flood_n) * self.noise_mult() * spore_n * if self.is_silence_wagon() { 1.8 } else { 1.0 }).clamp(0.0, 4.0);
        self.step_sfx_t -= dt;
        if self.step_sfx_t <= 0.0 && moved > 0.1 {
            self.step_sfx_t = if sprint { 0.25 } else { 0.36 };
            let sfx_id = self.theme_def().step_sfx;
            self.sfx(sfx_id);
            if self.is_silence_wagon() {
                self.noise_rings.push((self.px, 632.0, 0.0, 0.90));
                if self.noise_rings.len() > 14 { self.noise_rings.remove(0); }
            }
        }
        self.step_dust_t -= dt;
        if self.step_dust_t <= 0.0 && moved > 0.1 {
            self.step_dust_t = 0.22;
            self.particles.push(Particle {
                x: self.px - dir as f32 * 14.0,
                y: 634.0,
                vx: -dir as f32 * 24.0,
                vy: -22.0,
                t: 0.42,
                max_t: 0.42,
                size: 4.0,
                color: 0x88CFC7B8,
            });
        }
    }

    pub fn clear_moving(&mut self) {
        self.moving = false;
        self.vx = 0.0;
    }

    pub fn action(&mut self) {
        if self.state != State::Play { return; }
        if self.door_anim_t > 0.0 {
            self.queued_btn_id = Some("action".into());
            self.queued_btn_t = 0.45;
            return;
        }
        let t = self.resolve_target();
        match t.kind {
            TargetKind::HideToggle => self.hide(),
            TargetKind::CouplingCross => self.coupling_cross(),
            TargetKind::Mirror => self.inspect_mirror(),
            TargetKind::Radio => self.listen_radio(),
            TargetKind::Dog => self.feed_dog(),
            TargetKind::Photo => self.inspect_photo(self.comp.max(0) as usize),
            TargetKind::BoilerCoal => {
                if let Some(w) = self.cur_mut() { w.coal_taken = true; }
                self.coal += 2;
                self.sfx("pickup");
                self.float_text(KETTLE_CORR_X, 340.0, "+2 УГОЛЬ", 0xFFFF9E5E);
                self.msg("Набрал угля для топки локомотива.");
            }
            TargetKind::SmokeRight => {
                let nxt = if self.smoke_right_wagon > 0 { self.smoke_right_wagon } else { self.smoke_next };
                if nxt <= 1 && self.wagon == 1 { self.locomotive(); } else { self.start_door_scene(4, nxt); }
            }
            TargetKind::SmokeLeft => {
                let nxt = self.smoke_left_wagon.max(1);
                self.start_door_scene(5, nxt);
            }
            TargetKind::SmokeRest => self.smoke_rest(),
            TargetKind::Combat => {
                if let Some(ei) = self.nearest_enemy_idx() {
                    Combat::enter(self, ei, true);
                }
            }
            TargetKind::Loot => {
                if (self.px - t.x).abs() > 82.0 && !self.instant_transitions {
                    self.go_to_target(t.x, TargetKind::Loot, -1);
                    return;
                }
                self.take_nearest_loot_at(t.x);
            }
            TargetKind::ExitComp => {
                let ex = self.layout_exit_x();
                if (self.px - ex).abs() > 82.0 && !self.instant_transitions {
                    self.go_to_target(ex, TargetKind::ExitComp, -1);
                    return;
                }
                self.start_door_scene(1, self.last_comp as i32);
            }
            TargetKind::Hide => self.hide(),
            TargetKind::BunkLurker => self.check_bunk_lurker(t.idx as usize),
            TargetKind::Npc => self.open_dialogue(t.idx as usize),
            TargetKind::Tea => self.drink_tea(),
            TargetKind::CompAct => self.do_comp_action(),
            TargetKind::Window => self.inspect_window(),
            TargetKind::Note => self.read_note(),
            TargetKind::Rest => self.rest_in_room(),
            TargetKind::ToolBelt | TargetKind::ToolBottle => self.use_tool(),
            TargetKind::RightExit => {
                if (self.px - RIGHT_EXIT_X).abs() > 110.0 && !self.instant_transitions {
                    self.go_to_target(RIGHT_EXIT_X - 25.0, TargetKind::RightExit, -1);
                    return;
                }
                let (locked, l_tooth) = self.cur().map(|w| (w.locked && !w.unlocked, w.lock_tooth)).unwrap_or((false, 0));
                if locked {
                    match self.try_use_key(l_tooth) {
                        Ok(()) => {
                            if let Some(w) = self.cur_mut() { w.unlocked = true; }
                            self.sfx("lock");
                            self.float_text(RIGHT_EXIT_X - 60.0, 320.0, "ОТКРЫТО", 0xFF7FE692);
                            self.msg("Ключ провернулся. Путь вперёд открыт.");
                        }
                        Err(true) => {
                            self.sfx("key_snap");
                            self.emit_noise(RIGHT_EXIT_X - 60.0, 500.0, 1.0);
                            self.msg("Чужой зуб! Ключ погнулся — найди подходящий.");
                        }
                        Err(false) => {
                            self.locked_rattle_t = 0.45;
                            self.locked_rattle_idx = COMPS as i32;
                            self.sfx("door_locked");
                            self.msg("Тамбур заперт. Найди ключ в открытых купе.");
                        }
                    }
                    return;
                }
                if self.wagon == 1 {
                    self.locomotive();
                } else {
                    self.start_door_scene(2, self.wagon - 1);
                }
            }
            TargetKind::LeftExit => {
                if self.wagon >= WAGONS {
                    self.sfx("no");
                    self.msg("Дальше тупик — состав кончается.");
                    return;
                }
                self.start_door_scene(3, self.wagon + 1);
            }
            TargetKind::Fuse => self.repair_fuse(),
            TargetKind::Shortcut => {
                let nxt = (self.wagon - 2).max(1);
                self.sfx("door");
                self.enter_wagon(nxt);
                self.px = 140.0; self.display_px = 140.0; self.facing = 1; self.snap_camera();
                self.banner(format!("Служебный переход в вагон {}!", nxt));
            }
            TargetKind::DarkWall => {
                if let Some(w) = self.cur_mut() { w.dark_wall_read = true; }
                let clue = content::DARK_WALL_CLUES[(self.wagon.unsigned_abs() as usize) % content::DARK_WALL_CLUES.len()];
                self.sanity = (self.sanity + 5.0).min(100.0);
                self.open_note("Надпись в темноте", clue);
            }
            TargetKind::CorrBerth => {
                if let Some(w) = self.cur_mut() { w.corr_berth_done = true; }
                self.stamina = (self.stamina + 24.0).min(100.0);
                self.cold = (self.cold - 12.0).max(0.0);
                self.sfx("rest_sigh");
                self.float_text(BERTH_CORR_X, 340.0, "+24 СИЛ", 0xFF9FE4D6);
                self.msg("Присел на минутку на жёсткий диван. Дыхание ровнее.");
            }
            TargetKind::CorrKettle => {
                if let Some(w) = self.cur_mut() { w.corr_kettle_done = true; }
                self.cold = (self.cold - 35.0).max(0.0);
                self.sanity = (self.sanity + 8.0).min(100.0);
                self.hp = (self.hp + 6.0).min(100.0);
                self.sfx("tea");
                self.float_text(KETTLE_CORR_X, 340.0, "ТЕПЛО +6 ЗД", 0xFFFFD166);
                self.msg("Кипяток из титана обжигает ладони. Дрожь уходит.");
            }
            TargetKind::CorrCubby => {
                let th = self.cur().map(|w| w.theme).unwrap_or(0);
                if let Some(w) = self.cur_mut() { w.corr_cubby_done = true; }
                let roll = self.rng.next_i32(4);
                if th == 4 && !self.ticket_forged {
                    self.ticket_forged = true;
                    self.float_text(CUBBY_CORR_X, 340.0, "ШТАМП ПОДДЕЛАН", 0xFFFFD166);
                    self.msg("В почтовом ящике штемпель — −10% шанс обнаружения!");
                } else if roll == 0 {
                    self.batteries += 1;
                    self.float_text(CUBBY_CORR_X, 340.0, "+БАТАРЕЯ", 0xFFFFD166);
                    self.msg("В шкафу проводника нашлась запасная батарейка!");
                } else if roll == 1 {
                    self.bandages += 1;
                    self.float_text(CUBBY_CORR_X, 340.0, "+БИНТ", 0xFF7FE692);
                    self.msg("В шкафу проводника лежал чистый бинт.");
                } else if roll == 2 {
                    self.chalk_uses += 2;
                    self.float_text(CUBBY_CORR_X, 340.0, "+2 МЕЛ", 0xFFA8DCFF);
                    self.msg("Кусок белого мела для меток на дверях (V7).");
                } else {
                    let tooth = self.cur().map(|w| w.lock_tooth).unwrap_or(0);
                    let kn = content::KEY_NAMES[self.rng.next_usize(content::KEY_NAMES.len())];
                    self.add_key(tooth, kn);
                    self.float_text(CUBBY_CORR_X, 340.0, "+КЛЮЧ", 0xFFFFD166);
                    self.msg("В ящике висел чужой ключ с биркой.");
                }
                self.sfx("pickup");
            }
            TargetKind::CorrLuggage => self.open_luggage_v14(),
            TargetKind::Door => {
                let di = t.idx as usize;
                if (self.px - DOOR_X[di]).abs() > 78.0 && !self.instant_transitions {
                    self.go_to_target(DOOR_X[di], TargetKind::Door, t.idx);
                    return;
                }
                let (locked, knocked, c_tooth) = self.cur().map(|w| (w.comp_locked[di], w.knocked[di], w.comp_lock_tooth[di])).unwrap_or((false, false, 0));
                if locked && !knocked {
                    self.knock_door(di);
                } else if locked {
                    match self.try_use_key(c_tooth) {
                        Ok(()) => {
                            if let Some(w) = self.cur_mut() { w.comp_locked[di] = false; }
                            self.sfx("lock");
                            self.float_text(DOOR_X[di], 320.0, "ОТКРЫТО", 0xFF7FE692);
                            self.start_door_scene(0, di as i32);
                        }
                        Err(true) => {
                            self.sfx("key_snap");
                            self.msg("Ключ не подошёл и погнулся. Попробуй взлом без ключа.");
                        }
                        Err(false) => {
                            self.pick_lock(di);
                        }
                    }
                } else {
                    self.try_screamer("door");
                    self.start_door_scene(0, di as i32);
                }
            }
            TargetKind::None => {
                self.explain_disabled("action");
            }
        }
    }

    fn go_to_target(&mut self, tx: f32, kind: TargetKind, idx: i32) {
        self.dest_x = tx.clamp(self.min_px(), self.max_px());
        self.dest_action = true;
        self.pending_attack = false;
        self.pending_target = kind;
        self.pending_target_idx = idx;
    }

    pub fn go_to(&mut self, x: f32, act: bool) {
        if self.state == State::Play && !self.hidden && self.door_anim_t <= 0.0 {
            self.pending_attack = false;
            self.dest_x = x.clamp(self.min_px(), self.max_px());
            self.dest_action = act;
            self.pending_target = TargetKind::None;
            self.pending_target_idx = -1;
        }
    }

    fn start_door_scene(&mut self, kind: i32, target: i32) {
        if self.instant_transitions {
            self.complete_door_scene(kind, target);
            return;
        }
        self.door_anim_kind = kind;
        self.door_anim_target = target;
        self.door_anim_t = self.door_anim_dur;
        self.door_open_idx = if kind == 0 { target } else if kind == 1 { self.last_comp as i32 } else { -1 };
        self.door_open_t = 0.52;
        self.dest_x = -1.0;
        self.pending_attack = false;
        self.vx = 0.0;
        self.set_anim("door", self.door_anim_dur);
        self.sfx("door");
    }

    fn complete_door_scene(&mut self, kind: i32, target: i32) {
        match kind {
            0 => {
                let ci = (target as usize).min(COMPS - 1);
                self.comp = ci as i32;
                self.last_comp = ci;
                let ex = self.layout_exit_x();
                self.px = if ex < 300.0 { 220.0 } else { 790.0 };
                self.display_px = self.px;
                self.facing = if ex < 300.0 { 1 } else { -1 };
                self.vx = 0.0;
                self.cam_x = 0.0;
                self.hide_blend = 0.0;
                self.hide_dir = 0;
                self.holding_breath = false;
                self.breath_exhaust_t = 0.0;
                self.wagon_visited_any_comp = true;
                self.transition_t = 0.35;
                self.transition_label = format!("КУПЕ {} · ВАГОН {}", ci + 1, self.wagon);
                if self.meta.verbs[3] && self.chalk_uses > 0 {
                    let already = self.cur().map(|w| w.chalk[ci]).unwrap_or(false);
                    if !already {
                        self.chalk_uses -= 1;
                        if let Some(w) = self.cur_mut() { w.chalk[ci] = true; w.chalk_forged[ci] = false; }
                        self.meta.remember_chalk(self.wagon, ci);
                        self.sfx("chalk_scrape");
                    }
                }
                let (old_ch, just_left, has_npc, ev_done, tea_done, has_le) = match self.cur() {
                    Some(w) => (
                        w.old_chalk[ci], w.just_left[ci], w.npc_idx[ci] >= 0,
                        w.comp_event_done[ci], w.tea_done[ci],
                        w.has_light_entity && !w.light_entity_defeated && w.light_entity_comp == ci as i32,
                    ),
                    None => (false, false, false, true, true, false),
                };
                if has_le {
                    self.banner("Холодно. Пахнет озоном — попробуй щёлкнуть фонарём.");
                } else if old_ch {
                    self.banner(format!("Купе {}. Твоя старая метка мелом.", ci + 1));
                } else if just_left {
                    self.banner(format!("Купе {}. Полка ещё тёплая.", ci + 1));
                } else {
                    self.banner(format!("Купе {}. Выход у двери.", ci + 1));
                }
                if !self.enemy_here() && !tea_done && self.quiet_moment_t <= 0.0 && !has_le {
                    self.quiet_moment_t = 5.5;
                    self.sfx("hum");
                }
                if !ev_done {
                    if let Some(w) = self.cur_mut() { w.comp_event_done[ci] = true; }
                    if !has_npc && !has_le && self.rng.next_f32() < 0.28 {
                        self.trigger_event();
                    }
                }
                self.save_dirty = true;
            }
            1 => {
                self.comp = -1;
                self.px = DOOR_X[self.last_comp.min(COMPS - 1)];
                self.display_px = self.px;
                self.facing = 1;
                self.vx = 0.0;
                self.door_locked = false;
                self.barricaded = false;
                self.m_leaving = false;
                self.holding_breath = false;
                self.breath_exhaust_t = 0.0;
                self.snap_camera();
                self.transition_t = 0.35;
                self.transition_label = format!("КОРИДОР · ВАГОН {}", self.wagon);
                self.door_open_idx = self.last_comp as i32;
                self.door_open_t = 0.45;
                self.save_dirty = true;
            }
            2 => {
                let next_w = self.wagon - 1;
                if next_w <= 0 || !self.wagons.get(&next_w).map(|w| w.visited).unwrap_or(false) {
                    self.wagons_passed += 1;
                }
                // V18: every 3rd wagon crossing steps through the windy exterior coupling!
                if next_w > 0 && self.wagon % 3 == 0 && !self.instant_transitions {
                    self.coupling = true;
                    self.coupling_next_wagon = next_w;
                    self.coupling_back_wagon = self.wagon;
                    self.gust_t = 3.2;
                    self.gust_active = false;
                    self.px = 500.0; self.display_px = 500.0; self.facing = 1; self.cam_x = 0.0;
                    self.sfx("coupling_wind");
                    self.banner("СЦЕПКА — переходи между порывами ветра!");
                } else {
                    self.enter_smoking(next_w);
                }
            }
            3 => self.enter_smoking(self.wagon + 1),
            4 => {
                let n = if self.smoke_right_wagon > 0 { self.smoke_right_wagon } else { self.smoke_next };
                self.enter_wagon(n);
                self.px = 140.0; self.display_px = 140.0; self.facing = 1; self.vx = 0.0; self.snap_camera();
            }
            5 => {
                let n = if self.smoke_left_wagon > 0 { self.smoke_left_wagon } else { self.wagon };
                self.enter_wagon(n);
                self.px = RIGHT_EXIT_X - 110.0; self.display_px = self.px; self.facing = -1; self.vx = 0.0; self.snap_camera();
            }
            _ => {}
        }
    }

    pub fn take_nearest_loot_at(&mut self, tx: f32) {
        let cur_comp = self.comp;
        let Some(w) = self.cur_mut() else { return };
        let mut found: Option<usize> = None;
        for (i, l) in w.loot.iter().enumerate() {
            if !l.taken && l.comp == cur_comp && (l.x - tx).abs() < 40.0 {
                found = Some(i);
                break;
            }
        }
        let Some(idx) = found else { return };
        let kind = w.loot[idx].kind.clone();
        let lx = w.loot[idx].x;
        let ruined = w.loot[idx].ruined;
        w.loot[idx].taken = true;

        self.vibrate_ms = 30;
        self.set_anim("pickup", 0.52);
        self.sfx("pickup");
        self.pickup_blend = 0.48;
        self.pickup_kind = kind.clone();
        self.pickup_src_x = lx;
        let sx0 = if self.comp < 0 && !self.smoking { lx - self.cam_x } else { lx / 1000.0 * 1280.0 };
        self.flying_icons.push(FlyingIcon { sx: sx0, sy: 500.0, ex: 1170.0, ey: 42.0, t: 0.0, dur: 0.55, kind: kind.clone() });
        self.float_text(lx, 415.0, format!("+ {}", Self::loot_name(&kind)), 0xFF9FE4D6);
        self.burst(lx, 515.0, 0xFFE8B34B, 10);

        match kind.as_str() {
            "battery" => {
                if self.battery < 40.0 {
                    self.battery = (self.battery + 45.0).min(100.0);
                    self.msg("Свежие батарейки (+45%).");
                } else {
                    self.batteries += 1;
                    self.msg("Батарейки в запас (+1).");
                }
            }
            "food" => { self.food += 1; self.msg("Еда убрана в сумку."); }
            "med" => { self.med += 1; self.msg("Лекарство убрано в сумку."); }
            "bandage" => { self.bandages += 1; self.msg("Бинт. Пригодится в бою."); }
            "adren" => { self.adrenaline += 1; self.msg("Адреналин. Рывок в бою."); }
            "sedative" => { self.sedative += 1; self.msg("Седативное: возвращает рассудок."); }
            "vamp" => { self.vamp_serum += 1; self.msg("Сыворотка: лечит ударами в бою."); }
            "key" => {
                let tooth = self.cur().map(|w| w.lock_tooth).unwrap_or(0);
                let nm = content::KEY_NAMES[self.rng.next_usize(content::KEY_NAMES.len())];
                self.add_key(tooth, nm);
                self.msg(format!("Ключ «{}» (зуб {}).", nm, tooth + 1));
            }
            "coal" => {
                self.coal += 1;
                self.msg("Кусок угля — пригодится в топке локомотива (V17).");
            }
            "chalk" => {
                self.chalk_uses += 2;
                self.msg("Мел (+2) для меток на дверях.");
            }
            "weapon" => {
                let melee_count = 21usize; // fist=0, melee=1..=21, guns=22..=25
                let wdef = &content::WEAPONS[1 + self.rng.next_usize(melee_count)];
                self.weapon = wdef.name.to_string();
                self.weapon_dmg = wdef.dmg;
                self.weapon_dur = wdef.dur;
                self.msg(format!("Находка: {} (урон {}, прочн. {}).", wdef.name, wdef.dmg, wdef.dur));
            }
            "gun" => {
                self.gun = true;
                let gdef = &content::WEAPONS[22 + self.rng.next_usize(4)];
                self.weapon = gdef.name.to_string();
                self.weapon_dmg = gdef.dmg;
                self.weapon_dur = gdef.dur;
                self.ammo += 2 + self.rng.next_i32(3);
                self.msg(format!("{}! Патронов мало.", gdef.name));
            }
            "ammo" => { self.ammo += 1 + self.rng.next_i32(3); self.msg("Патроны."); }
            "coat" => { self.coat = (1 + self.rng.next_usize(2)).min(2); self.msg(format!("Одел: {}.", content::GEAR_COATS[self.coat].name)); }
            "gloves" => { self.gloves = (1 + self.rng.next_usize(2)).min(2); self.msg(format!("Одел: {}.", content::GEAR_GLOVES[self.gloves].name)); }
            "boots" => { self.boots = (1 + self.rng.next_usize(2)).min(2); self.msg(format!("Одел: {}.", content::GEAR_BOOTS[self.boots].name)); }
            "bottle" | "belt" | "rod" | "glass" => {
                self.tool = kind.clone();
                self.msg(format!("Подручное: {}.", Self::tool_name(&kind)));
            }
            "film" => {
                if ruined {
                    self.msg("Плёнка засвечена фонарём — кадр погиб.");
                } else {
                    let txt = content::DARK_FILM_NOTES[self.rng.next_usize(content::DARK_FILM_NOTES.len())];
                    self.gain_memory();
                    self.open_note("Фотоплёнка", txt);
                }
            }
            "memory" => self.gain_memory(),
            "backpack" => {
                self.food += self.meta.lost_food;
                self.med += self.meta.lost_med;
                self.batteries += 1;
                self.battery = (self.battery + self.meta.lost_bat as f32).min(100.0);
                self.msg(format!("Твой прошлый рюкзак из вагона {}!", self.meta.last_death_wagon));
                self.meta.lost_food = 0; self.meta.lost_med = 0; self.meta.lost_bat = 0;
            }
            _ => {}
        }
        self.noise += 0.3 * self.noise_mult();
        self.try_screamer("pickup");
        self.save_dirty = true;
    }

    pub fn hide(&mut self) {
        if self.state != State::Play || self.comp < 0 || self.smoking {
            self.sfx("no");
            self.msg("Прятаться можно под полкой внутри купе.");
            return;
        }
        if self.hidden || self.hide_dir > 0 {
            self.hide_dir = -1;
            self.holding_breath = false;
            self.sfx("ui_soft");
            return;
        }
        self.hide_start_x = self.px;
        self.hide_dir = 1;
        self.dest_x = -1.0;
        self.moving = false;
        self.vx = 0.0;
        self.hid_total_count += 1;
        self.fear_hide_count += 1;
        self.most_hidden_wagon = self.wagon;
        self.sfx("ui");
        self.msg("Лезем под полку… Гаси фонарь и следи за дыханием.");
    }

    /// Finite breath-hold system (#34, N10, N27): never freezes, drains while held, gasps at 0.
    pub fn hold_breath(&mut self) {
        if self.state != State::Play || !self.hidden {
            return;
        }
        if self.breath_exhaust_t > 0.0 {
            self.sfx("no");
            self.float_text(self.px, 465.0, "ЗАДЫХАЕШЬСЯ!", 0xFFFF6B5E);
            self.msg("Дай лёгким набрать воздух!");
            return;
        }
        self.holding_breath = !self.holding_breath;
        if self.holding_breath {
            self.sfx("breath_hold");
            self.float_text(self.px, 470.0, "НЕ ДЫШУ", 0xFF9FE4D6);
        } else {
            self.float_text(self.px, 470.0, "ВЫДОХ", 0xFFD8D0C0);
        }
    }

    pub fn toggle_flashlight(&mut self) {
        if self.state != State::Play { return; }
        if !self.flashlight && self.battery <= 0.0 {
            if self.batteries > 0 {
                self.swap_battery();
                return;
            }
            self.sfx("no");
            self.float_text(self.px, 300.0, "НЕТ ЗАРЯДА", 0xFFFF6E64);
            self.msg("Батарейки сели. В темноте ищи фосфорные метки.");
            return;
        }
        self.flashlight = !self.flashlight;
        self.flash_draw_t = 0.52;
        self.flash_draw_dir = if self.flashlight { 1 } else { -1 };
        self.sfx(if self.flashlight { "flash_draw" } else { "flash_holster" });
        // N21 #9: turning flashlight ON ruins undeveloped photosensitive film in current comp
        if self.flashlight {
            let cur_comp = self.comp;
            let developed = self.film_developed;
            if let Some(w) = self.cur_mut() {
                for l in &mut w.loot {
                    if !l.taken && l.comp == cur_comp && l.photosensitive && !developed {
                        l.ruined = true;
                    }
                }
            }
        }
        self.light_entity_toggle();
    }

    pub fn swap_battery(&mut self) {
        if self.batteries <= 0 { self.explain_disabled("battery"); return; }
        if self.battery >= 95.0 { self.explain_disabled("battery"); return; }
        self.batteries -= 1;
        self.battery = (self.battery + 65.0).min(100.0);
        self.flashlight = true;
        self.flash_draw_t = 0.45;
        self.flash_draw_dir = 1;
        self.sfx("battery");
        self.vibrate_ms = 28;
        self.float_text(self.px, 280.0, "+65% БАТАРЕЯ", 0xFFE8B34B);
        self.msg("Новая батарейка в фонаре.");
    }

    pub fn use_food(&mut self) {
        if self.food <= 0 { self.explain_disabled("food"); return; }
        self.food -= 1;
        self.hp = (self.hp + 18.0).min(100.0);
        self.stamina = (self.stamina + 28.0).min(100.0);
        self.hunger = (self.hunger - 45.0).max(0.0);
        self.sfx("eat");
        self.float_text(self.px, 280.0, "+18 ЗД", 0xFF7FE692);
        self.msg("Еда вернула силы.");
    }

    pub fn use_med(&mut self) {
        if self.med <= 0 { self.explain_disabled("med"); return; }
        self.med -= 1;
        self.hp = (self.hp + 28.0).min(100.0);
        self.bleeding = false; self.limp = false; self.hurt_hand = false;
        self.sfx("med");
        self.float_text(self.px, 280.0, "+28 ЗД · ЛЕЧЕНИЕ", 0xFF7FE692);
        self.msg("Кровь и травмы сняты.");
    }

    pub fn use_sedative(&mut self) {
        if self.sedative <= 0 { self.explain_disabled("sedative"); return; }
        self.sedative -= 1;
        self.sanity = (self.sanity + 32.0).min(100.0);
        self.sfx("med");
        self.float_text(self.px, 280.0, "+32 РАССУДОК", 0xFF9FE4D6);
        self.msg("Шум в голове стихает.");
    }

    pub fn use_tool(&mut self) {
        match self.tool.as_str() {
            "belt" => {
                self.tool.clear();
                self.bleeding = false;
                self.hp = (self.hp + 8.0).min(100.0);
                self.sfx("med");
                self.msg("Ремень стянул рану — кровь остановлена.");
            }
            "bottle" => {
                self.tool.clear();
                self.noise += 1.6;
                self.m_cooldown = (self.m_cooldown + 10.0).min(90.0);
                self.sfx("glass_break");
                self.msg("Разбитая бутылка отвлекла звук в сторону.");
            }
            "rod" | "glass" => {
                let wname = if self.tool == "rod" { "Штанга" } else { "Осколок" };
                let wd = content::find_weapon(wname);
                self.weapon = wd.name.to_string();
                self.weapon_dmg = wd.dmg;
                self.weapon_dur = wd.dur;
                self.tool.clear();
                self.sfx("pickup");
                self.msg(format!("Взял {} в руку.", wd.name));
            }
            _ => self.explain_disabled("tool"),
        }
    }

    pub fn drink_tea(&mut self) {
        let cur_comp = self.comp;
        let (ts, has_npc) = self.cur().map(|w| {
            let ci = cur_comp.max(0) as usize;
            (w.tea_state[ci], w.npc_idx[ci] >= 0)
        }).unwrap_or((0, false));
        if let Some(w) = self.cur_mut() {
            if cur_comp >= 0 { w.tea_done[cur_comp as usize] = true; }
        }
        self.sfx("tea");
        if ts == 2 {
            // V15 drugged/poisoned tea risk in Dining / Morgue / Lab!
            self.cold = (self.cold - 25.0).max(0.0);
            self.hp = (self.hp - 12.0).max(1.0);
            self.sanity = (self.sanity - 10.0).max(0.0);
            self.float_text(self.px, 280.0, "ГОРЬКИЙ! -12 ЗД", 0xFFFF6B5E);
            self.msg("Горький миндаль! В чай что-то подмешали.");
        } else if ts == 3 && has_npc {
            // V15 shared tea builds trust!
            self.pass_trust += 2;
            self.helped_count += 1;
            self.cold = (self.cold - 40.0).max(0.0);
            self.sanity = (self.sanity + 16.0).min(100.0);
            self.hp = (self.hp + 10.0).min(100.0);
            self.quiet_moment_t = 6.0;
            self.float_text(self.px, 280.0, "ЧАЙ ВДВОЁМ +ДОВЕР.", 0xFF7FE692);
            self.msg("Вы молча выпили чай вдвоём. Доверие выросло.");
        } else {
            self.cold = (self.cold - 40.0).max(0.0);
            self.sanity = (self.sanity + 12.0).min(100.0);
            self.hp = (self.hp + 8.0).min(100.0);
            self.quiet_moment_t = 5.0;
            self.float_text(self.px, 280.0, "ЧАЙ +12 РАССУД.", 0xFFFFD166);
            self.msg(if ts == 1 { "Пятно от чая на столе — здесь безопасно." } else { "Горячий чай согревает. Дрожь в руках прошла." });
        }
    }

    // ---------- V1-V20 New World Interactions ----------
    pub fn coupling_cross(&mut self) {
        if !self.coupling { return; }
        let next = self.coupling_next_wagon.max(1);
        if self.gust_active {
            self.hp = (self.hp - 8.0).max(1.0);
            self.cold = (self.cold + 18.0).min(100.0);
            self.limp = self.rng.next_f32() < 0.30;
            self.sfx("hurt");
            self.msg("Порыв ветра швырнул тебя о поручень (-8 ЗД, холод).");
        } else {
            self.sfx("door");
        }
        self.coupling = false;
        self.enter_smoking(next);
    }

    pub fn coupling_uncouple(&mut self) {
        if !self.coupling { return; }
        self.uncoupled_wagons += 1;
        self.emergency_brakes += 1;
        self.stole_count += 1;
        self.sanity = (self.sanity - 12.0).max(4.0);
        if self.dog_active && !self.dog_lost && self.rng.next_f32() < 0.35 {
            self.dog_lost = true;
            self.dog_active = false;
            self.msg("Вагон отцеплен… Собака осталась по ту сторону.");
        } else {
            self.msg("Ты срывал сцепку — хвост ушёл в метель. Он потерял след!");
        }
        self.m_state = M_COOLDOWN;
        self.m_cooldown = 72.0;
        self.m_loc = -1;
        self.sfx("uncouple_clang");
        self.sfx("brake_screech");
        self.vibrate_ms = 120;
        let next = self.coupling_next_wagon.max(1);
        self.coupling = false;
        self.enter_smoking(next);
    }

    pub fn inspect_mirror(&mut self) {
        let (lying, dist) = (self.cur().map(|w| w.mirror_lying).unwrap_or(false), self.monster_distance());
        if let Some(w) = self.cur_mut() { w.mirror_read = true; }
        self.sfx("mirror_chime");
        let text = if lying {
            self.mirror_lie_known = true;
            "«Кривое зеркало» — в нём пусто и тепло… но оно ВРЁТ о расстоянии до Контролёра!"
        } else if dist <= 1 {
            "В латунном зеркале за твоим плечом горит синий фонарь! Он в соседнем вагоне!"
        } else if dist <= 3 {
            "Отражение мутное — Контролёр в паре вагонов позади."
        } else {
            "Зеркало чистое. Позади далеко, пока тихо."
        };
        self.open_note(if lying { "Кривое зеркало" } else { "Зеркало в коридоре" }, text);
    }

    pub fn listen_radio(&mut self) {
        if let Some(w) = self.cur_mut() { w.radio_heard = true; }
        self.radio_listened += 1;
        self.sfx("radio_static");
        self.sfx("radio_chime");
        let sc = self.scenario.min(4);
        let line_idx = if self.wagon <= 3 { 5 }
            else if self.companion.is_some() { 4 }
            else if self.stole_count > self.helped_count { 3 }
            else if self.helped_count >= 2 { 2 }
            else { self.rng.next_usize(2) };
        let body = content::RADIO_BROADCASTS[sc][line_idx];
        // Radio sometimes reveals an enemy True Name (V3)
        if self.rng.next_f32() < 0.40 {
            let off = self.rng.next_usize(4);
            self.learn_true_name(sc * 4 + off);
        }
        self.open_note("Эфир эпохи", body);
    }

    pub fn inspect_photo(&mut self, ci: usize) {
        let Some(w) = self.cur_mut() else { return };
        if ci >= COMPS || !w.has_photo[ci] { return; }
        let v = w.photo_views[ci];
        w.photo_views[ci] = (v + 1).min(2);
        let pair_idx = (self.wagon.unsigned_abs() as usize + ci) % content::PHOTO_PAIRS.len();
        let (first, second) = content::PHOTO_PAIRS[pair_idx];
        self.sfx("page_turn");
        if v == 0 {
            self.open_note("Снимок (1-й взгляд)", first);
        } else {
            self.photos_compared += 1;
            self.sanity = (self.sanity + 4.0).min(100.0);
            self.learn_true_name(self.scenario.min(4) * 4 + (pair_idx % 4));
            self.open_note("Снимок (ИЗМЕНИЛСЯ!)", second);
        }
    }

    pub fn feed_dog(&mut self) {
        if !self.dog_active || self.dog_lost || self.food <= 0 { return; }
        self.food -= 1;
        self.dog_fed = true;
        self.sanity = (self.sanity + 14.0).min(100.0);
        self.quiet_moment_t = 5.0;
        self.sfx("dog_bark");
        self.float_text(self.dog_x, 540.0, "+14 РАС · ВЕРНЫЙ ПЁС", 0xFF7FE692);
        self.msg("Пёс съел сухарь и прижался к ноге. Он предупредит заранее.");
    }

    pub fn open_luggage_v14(&mut self) {
        let lk = self.cur().map(|w| w.luggage_kind).unwrap_or(0);
        if let Some(w) = self.cur_mut() { w.corr_luggage_done = true; }
        self.luggage_opened += 1;
        match lk {
            1 => {
                // Breathing suitcase: spooky, rare reward or sanity hit
                self.sfx("suitcase_breath");
                self.sanity = (self.sanity - 8.0).max(0.0);
                self.vamp_serum += 1;
                self.float_text(LUGGAGE_CORR_X, 340.0, "+СЫВОР. -8 РАС", 0xFFFF6B5E);
                self.msg("Чемодан выдохнул тёплым паром. Внутри — сыворотка.");
            }
            2 => {
                // Ticking suitcase: loud trap or rare gear
                self.sfx("suitcase_tick");
                self.emit_noise(LUGGAGE_CORR_X, 540.0, 1.8);
                self.adrenaline += 1;
                self.float_text(LUGGAGE_CORR_X, 340.0, "+АДРЕНАЛ. ШУМ!", 0xFFFFD166);
                self.msg("Внутри тикал сломанный будильник — звук разнёсся по вагону!");
            }
            3 => {
                // NPC-claimed suitcase: theft price!
                self.stole_count += 1;
                self.pass_grudge += 1;
                self.med += 1;
                self.sfx("pickup");
                self.float_text(LUGGAGE_CORR_X, 340.0, "+ЛЕКАР. +ОБИДА", 0xFFFF9E5E);
                self.msg("Ты забрал чужое лекарство. Пассажиры это запомнят.");
            }
            _ => {
                let roll = self.rng.next_i32(3);
                if roll == 0 {
                    self.food += 1;
                    self.float_text(LUGGAGE_CORR_X, 340.0, "+ЕДА", 0xFF7FE692);
                } else if roll == 1 {
                    self.sedative += 1;
                    self.float_text(LUGGAGE_CORR_X, 340.0, "+СЕДАТИВ.", 0xFF9FE4D6);
                } else {
                    self.tool = "bottle".into();
                    self.float_text(LUGGAGE_CORR_X, 340.0, "+БУТЫЛКА", 0xFFA8DCFF);
                }
                self.sfx("pickup");
                self.msg("В старом чемодане нашлись полезные вещи.");
            }
        }
    }

    pub fn pick_lock(&mut self, di: usize) {
        if self.stamina < 12.0 {
            self.sfx("no");
            self.msg("Мало сил для взлома (нужно 12).");
            return;
        }
        self.stamina -= 12.0;
        self.emit_noise(DOOR_X[di], 480.0, 1.8);
        self.sfx("lockpick_click");
        let chance = 60 + self.luck() * 4;
        if self.rng.next_i32(100) < chance || self.cur().map(|w| w.knocked[di]).unwrap_or(false) {
            if let Some(w) = self.cur_mut() { w.comp_locked[di] = false; }
            self.float_text(DOOR_X[di], 320.0, "ВЗЛОМАНО!", 0xFF7FE692);
            self.msg("Защёлка поддалась громко — заходи!");
            self.start_door_scene(0, di as i32);
        } else {
            self.locked_rattle_t = 0.45;
            self.locked_rattle_idx = di as i32;
            self.msg("Скрежет металла — замок держится, попробуй ещё.");
        }
    }

    pub fn dialogue_recruit_companion(&mut self) {
        if self.companion.is_some() {
            self.dialogue_text = "С тобой уже идёт попутчик.".into();
            self.dialogue_chars = 0.0;
            return;
        }
        if self.pass_trust < 1 {
            self.sfx("no");
            self.dialogue_text = "«Я тебя не знаю. Помоги или угости чаем сначала.»".into();
            self.dialogue_chars = 0.0;
            return;
        }
        let ci = self.active_npc_comp.max(0) as usize;
        let Some(ni) = self.cur().map(|w| w.npc_idx[ci].max(0) as usize) else { return };
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        self.companion = Some(Companion {
            npc_idx: ni,
            sprite_idx: npc.sprite_idx,
            name: npc.name.to_string(),
            hp: 40.0,
            alive: true,
            origin_wagon: self.wagon,
        });
        if let Some(w) = self.cur_mut() { w.npc_idx[ci] = -1; }
        self.active_npc_comp = -1;
        self.sfx("pickup");
        self.set_state(State::Play);
        self.msg(format!("{} идёт с тобой на один вагон!", npc.name));
    }

    pub fn tear_ticket_corner(&mut self) {
        if self.ticket_torn { self.sfx("no"); self.msg("Угол билета уже оторван."); return; }
        self.ticket_torn = true;
        self.m_cooldown = (self.m_cooldown + 25.0).min(90.0);
        self.sfx("page_turn");
        self.msg("Угол билета оторван — Контролёр замедлится на время.");
    }

    pub fn mark_chalk(&mut self) {
        if self.comp < 0 { self.msg("Метки мелом ставят на дверях купе."); return; }
        if self.chalk_uses <= 0 { self.sfx("no"); self.msg("Мел кончился! Ищи в шкафах."); return; }
        let ci = self.comp as usize;
        self.chalk_uses -= 1;
        if let Some(w) = self.cur_mut() { w.chalk[ci] = true; w.chalk_forged[ci] = false; }
        self.meta.remember_chalk(self.wagon, ci);
        self.sfx("chalk_scrape");
        self.msg(format!("Поставлена метка мелом (осталось {}).", self.chalk_uses));
    }

    pub fn smoke_rest(&mut self) {
        self.smoke_rested = true;
        self.hp = (self.hp + 22.0).min(100.0);
        self.sanity = (self.sanity + 24.0).min(100.0);
        self.stamina = 100.0;
        self.cold = 0.0;
        self.bleeding = false;
        self.sleep_debt = (self.sleep_debt - 50.0).max(0.0);
        self.sfx("rest_sigh");
        self.float_text(self.px, 280.0, "ПЕРЕДЫШКА +22 ЗД", 0xFF7FE692);
        self.msg("Тишина курилки восстанавливает силы и сохраняет путь.");
        self.save_dirty = true;
    }

    pub fn rest_block_reason(&self) -> &'static str {
        if self.comp < 0 || self.smoking { return "Отдыхать можно только в купе."; }
        if self.hidden || self.hide_dir != 0 { return "Сначала вылезь из-под полки."; }
        if self.enemy_here() { return "Здесь враг — не до сна."; }
        if self.cur().map(|w| w.rested[self.comp as usize]).unwrap_or(true) { return "В этом купе ты уже отдыхал."; }
        if self.m_wagon == self.wagon && self.m_state >= M_ENTER && self.m_state != M_LEAVE { return "Контролёр рядом!"; }
        ""
    }

    pub fn rest_in_room(&mut self) {
        let why = self.rest_block_reason();
        if !why.is_empty() {
            self.sfx("no");
            self.msg(why);
            return;
        }
        let cur_comp = self.comp as usize;
        if let Some(w) = self.cur_mut() { w.rested[cur_comp] = true; }
        self.stamina = (self.stamina + 45.0).min(100.0);
        self.hp = (self.hp + 12.0).min(100.0);
        self.sanity = (self.sanity + 6.0).min(100.0);
        self.cold = (self.cold - 20.0).max(0.0);
        self.hunger = (self.hunger + 6.0).min(100.0);
        self.sleep_debt = (self.sleep_debt - 45.0).max(0.0);
        self.m_cooldown = (self.m_cooldown - 22.0).max(6.0);
        self.living_train_t = 0.0;
        self.rest_t = 2.4;
        if self.state != State::Play { self.set_state(State::Play); }
        self.sfx("rest_sigh");
        self.float_text(self.px, 300.0, "+45 СИЛ  +12 ЗД", 0xFF9FE4D6);
        self.msg("Ты прилёг на полку. Поезд идёт — Контролёр ближе.");
    }

    pub fn inspect_window(&mut self) {
        if self.comp < 0 { return; }
        let ci = self.comp as usize;
        let anom = self.cur().map(|w| w.anomaly).unwrap_or(-1);
        let stage = self.cur().map(|w| w.window_stage[ci]).unwrap_or(0);
        if let Some(w) = self.cur_mut() {
            w.window_checked[ci] = true;
            w.window_stage[ci] = (w.window_stage[ci] + 1) % 3;
        }
        // V10: windows as second horror screen with causal gradual changes
        let body = if !self.flashlight || anom == 2 || self.sanity < 45.0 {
            self.sanity = (self.sanity - 4.0).max(0.0);
            let idx = (self.wagon.unsigned_abs() as usize + stage as usize + ci) % content::WINDOW_HORROR_V10.len();
            if idx == 8 { self.learn_true_name(self.scenario.min(4) * 4 + (ci % 4)); }
            content::WINDOW_HORROR_V10[idx]
        } else {
            content::WINDOW_INSPECT[self.weather.min(3) as usize]
        };
        self.try_screamer("window");
        self.open_note("За окном", body);
    }

    pub fn read_note(&mut self) {
        let idx = self.rng.next_usize(6);
        self.used_notes.insert(idx);
        let mut body = self.sc().notes[idx].to_string();
        if self.comp >= 0 && self.cur().map(|w| w.note_continued[self.comp as usize]).unwrap_or(false) {
            body.push_str("\n\n");
            body.push_str(content::NOTE_POSTSCRIPTS[self.rng.next_usize(content::NOTE_POSTSCRIPTS.len())]);
        }
        self.open_note("Записка", &body);
    }

    pub fn knock_door(&mut self, di: usize) {
        if let Some(w) = self.cur_mut() { w.knocked[di] = true; }
        self.noise += 1.2 * self.noise_mult();
        self.sfx("door_locked");
        if self.rng.next_f32() < 0.35 {
            if let Some(w) = self.cur_mut() { w.comp_locked[di] = false; }
            self.float_text(DOOR_X[di], 320.0, "ОТКРЫЛИ!", 0xFF7FE692);
            self.msg("Щёлкнула защёлка — кто-то открыл изнутри.");
        } else {
            self.float_text(DOOR_X[di], 320.0, "ТИШИНА", 0xFFFFC95C);
            self.msg("Изнутри молчат. Нужен ключ или ремонт щитка.");
        }
    }

    pub fn repair_fuse(&mut self) {
        if let Some(w) = self.cur_mut() {
            w.fuse_fixed = true;
            for c in 0..COMPS { w.comp_locked[c] = false; }
        }
        self.sfx("lock");
        self.vibrate_ms = 36;
        self.burst(FUSE_X, 420.0, 0xFFFFD87A, 14);
        self.float_text(FUSE_X, 330.0, "СВЕТ ВОССТАНОВЛЕН", 0xFF7FE692);
        self.msg("Щиток щёлкнул — лампы загорелись, замки отпустило.");
    }

    pub fn check_bunk_lurker(&mut self, ei: usize) {
        let should_enter = self.cur_mut().and_then(|w| {
            let e = w.enemies.get_mut(ei)?;
            if e.dead { return None; }
            e.sleeping = false;
            Some(ei)
        });
        if let Some(idx) = should_enter {
            Combat::enter(self, idx, true);
        }
    }

    pub fn do_comp_action(&mut self) {
        if self.comp < 0 { return; }
        let ci = self.comp as usize;
        if let Some(w) = self.cur_mut() { w.comp_action_done[ci] = true; }
        self.sanity = (self.sanity + 4.0).min(100.0);
        self.batteries += if self.rng.next_f32() < 0.35 { 1 } else { 0 };
        self.sfx("pickup");
        self.float_text(self.px, 290.0, "ПРОВЕРЕНО", 0xFF9FE4D6);
        self.msg("Ты обыскал купе и нашёл полезную деталь.");
    }

    pub fn listen(&mut self) {
        // N21 #7: listening in darkness amplifies range & clarity!
        let dark_bonus = !self.flashlight || self.battery <= 0.0;
        self.listen_t = if dark_bonus { 6.0 } else { 3.8 };
        let dist = self.monster_distance();
        let hint = if dist <= 1 {
            "КОНТРОЛЁР ОЧЕНЬ БЛИЗКО!"
        } else if dark_bonus {
            "В темноте слышно далеко: за дверью стук колёс и дыхание."
        } else {
            "Глухой стук за стеной."
        };
        self.record_sound_cue(1, hint, 0xFF9FE4D6, "ui_soft");
        self.msg(hint);
    }

    pub fn lock_door(&mut self) {
        if self.comp < 0 { self.explain_disabled("lock"); return; }
        if !self.meta.verbs[1] && self.tool != "belt" { self.explain_disabled("lock"); return; }
        self.door_locked = !self.door_locked;
        self.sfx("lock");
        self.msg(if self.door_locked { "Дверь купе заперта изнутри." } else { "Дверь отперта." });
    }

    pub fn barricade(&mut self) {
        if self.comp < 0 { self.explain_disabled("barricade"); return; }
        if !self.meta.verbs[4] { self.explain_disabled("barricade"); return; }
        self.barricaded = true;
        self.sfx("barricade");
        self.msg("Дверь забаррикадирована — Он задержится вдвое дольше.");
    }

    pub fn record_sound_cue(&mut self, dir: i32, label: &str, color: u32, sfx_id: &str) {
        self.sound_cue_dir = dir;
        self.sound_cue_label = label.to_string();
        self.sound_cue_color = color;
        self.sound_cue_t = 3.2;
        self.sfx(sfx_id);
    }

    // ---------- Universal Light-Toggle Entity (N16) ----------
    pub fn light_entity_here(&self) -> bool {
        self.cur()
            .map(|w| w.has_light_entity && !w.light_entity_defeated && self.comp >= 0 && w.light_entity_comp == self.comp && !self.smoking)
            .unwrap_or(false)
    }

    fn light_entity_toggle(&mut self) {
        if !self.light_entity_here() {
            return;
        }
        let stage = {
            let Some(w) = self.cur_mut() else { return };
            w.light_entity_stage += 1;
            w.light_entity_idle_t = 0.0;
            w.light_entity_stage
        };
        self.le_flash_t = 0.95;
        self.sfx("light_entity");
        self.vibrate_ms = 42;
        if stage >= 4 {
            if let Some(w) = self.cur_mut() {
                w.light_entity_defeated = true;
                w.light_entity_stage = 0;
            }
            if self.flashlight {
                self.battery = (self.battery - 8.0).max(0.0);
                self.sanity = (self.sanity + 4.0).min(100.0);
                self.screen_flash_t = 0.25;
                self.screen_flash_color = 0x88FFF2C0;
                self.float_text(self.px, 300.0, "СВЕТ ЕГО СЖЁГ", 0xFFFFD166);
                self.msg("Вспышка в упор — силуэт рассыпался в дым.");
            } else {
                let cost = (self.hp - 15.0).max(0.0).min(14.0);
                self.hp -= cost;
                self.sanity = (self.sanity - 12.0).max(4.0);
                self.hurt_t = 0.5;
                self.shake_t = 0.3;
                self.vibrate_ms = 110;
                self.screen_flash_t = 0.2;
                self.screen_flash_color = 0x66AA1111;
                self.float_text(self.px, 300.0, format!("-{} УДАР ИЗ ТЬМЫ", cost as i32), 0xFFFF6E64);
                self.msg("В темноте оно ударило и исчезло.");
            }
        } else if stage == 1 {
            self.msg("Во вспышке мелькнул силуэт у дальней стены…");
        } else if stage == 2 {
            self.msg("Ближе! Оно двигается только между щелчками.");
        } else {
            self.msg("Вплотную! Последний щёлк — пусть фонарь горит!");
        }
    }

    // ---------- Adaptive Non-Lethal Screamers (N33) ----------
    pub fn try_screamer(&mut self, _trigger: &str) -> bool {
        if self.state != State::Play || self.smoking || self.wagon == self.start_wagon
            || self.grace_t > 0.0 || self.screamer_cd > 0.0 || self.quiet_moment_t > 0.0
            || self.cur().map(|w| w.theme == 10).unwrap_or(false) // V1 chapel silences screamers!
        {
            return false;
        }
        let mut chance = 0.14 + Self::difficulty(self.wagon) * 0.10;
        if self.sanity >= 70.0 {
            chance *= 0.5; // N35 high sanity resistance
        }
        if self.rng.next_f32() >= chance {
            return false;
        }
        let mut ok: Vec<&'static str> = Vec::new();
        if self.hp > SAFE_HP + 8.0 { ok.push("hp"); }
        if self.sanity > SAFE_SANITY + 12.0 { ok.push("san"); }
        if self.stamina > SAFE_STAMINA + 14.0 { ok.push("sta"); }
        if ok.is_empty() {
            return false;
        }
        let pick = ok[self.rng.next_usize(ok.len())];
        let mut idx = self.rng.next_usize(content::SCREAMERS.len()) as i32;
        if idx == self.last_screamer && content::SCREAMERS.len() > 1 {
            idx = (idx + 1) % content::SCREAMERS.len() as i32;
        }
        self.last_screamer = idx;
        self.active_screamer = idx;
        self.screamer_t = 1.45;
        self.screamer_cd = 68.0 + self.rng.next_f32() * 48.0;
        self.screamer_count += 1;
        match pick {
            "hp" => {
                self.hp = (self.hp - 6.0).max(SAFE_HP - 1.0);
                self.screamer_cost = "-6 ЗД".into();
            }
            "san" => {
                self.sanity = (self.sanity - 10.0).max(SAFE_SANITY - 1.0);
                self.screamer_cost = "-10 РАССУДОК".into();
            }
            _ => {
                self.stamina = (self.stamina - 14.0).max(SAFE_STAMINA - 1.0);
                self.screamer_cost = "-14 СИЛ".into();
            }
        }
        self.dest_x = -1.0;
        self.pending_attack = false;
        self.moving = false;
        let sc_def = &content::SCREAMERS[idx as usize];
        // V19: Silence Wagon screamers are COMPLETELY silent and shake harder!
        if !self.is_silence_wagon() && !sc_def.sfx.is_empty() {
            self.sfx(sc_def.sfx);
        }
        self.vibrate_ms = 140;
        self.shake_t = if self.is_silence_wagon() { 0.65 } else { 0.4 };
        self.screen_flash_t = 0.18;
        self.screen_flash_color = 0x88FFFFFF;
        self.msg(sc_def.desc);
        true
    }

    // ---------- Zero-Sanity Suicide Sequence (N35) ----------
    pub fn begin_suicide(&mut self) {
        if self.state != State::Play { return; }
        self.hidden = false;
        self.hide_blend = 0.0;
        self.hide_dir = 0;
        self.holding_breath = false;
        self.dest_x = -1.0;
        self.moving = false;
        self.suicide_t = 3.6;
        self.set_state(State::Suicide);
        self.sfx("suicide_bell");
        self.vibrate_ms = 160;
        self.msg("Тишина. За дверью тамбура тебя зовут.");
    }

    // ---------- Branching Dialogue (N6, N13, N21 #5, N35) ----------
    pub fn open_dialogue(&mut self, c_idx: usize) {
        let Some(w) = self.cur() else { return };
        if c_idx >= COMPS || w.npc_idx[c_idx] < 0 { return; }
        let ni = w.npc_idx[c_idx] as usize;
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        self.active_npc_comp = c_idx as i32;
        self.dialogue_asked_hint = false;
        self.dialogue_dark_truth = false;
        self.dialogue_chars = 0.0;
        self.dialogue_text = if self.pass_grudge >= 2 { npc.grudge_line } else { npc.greeting }.to_string();
        if let Some(wm) = self.cur_mut() { wm.npc_talked[c_idx] = true; }
        self.set_state(State::Dialogue);
        self.sfx("scroll");
    }

    pub fn dialogue_ask_hint(&mut self) {
        let Some(w) = self.cur() else { return };
        if self.active_npc_comp < 0 { return; }
        let ci = self.active_npc_comp as usize;
        let ni = w.npc_idx[ci].max(0) as usize;
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        self.dialogue_asked_hint = true;
        self.dialogue_chars = 0.0;
        self.sfx("ui_soft");
        let in_dark = !self.flashlight || self.battery <= 0.0;
        if in_dark && npc.needs_dark_for_truth {
            self.dialogue_dark_truth = true;
            self.dialogue_text = npc.dark_truth_line.to_string();
            self.sanity = (self.sanity + 4.0).min(100.0);
        } else if self.pass_grudge >= 2 {
            self.dialogue_text = npc.grudge_line.to_string();
        } else {
            // 10-beat NPC story arc progression across wagons + V3 True Name hint!
            let sc_i = self.scenario.min(4);
            let beat = content::NPC_ARC_BEATS[sc_i][self.npc_arc_idx % 10];
            if self.cur().map(|w| !w.arc_beat_done[ci]).unwrap_or(false) {
                self.npc_arc_idx = self.npc_arc_idx.saturating_add(1);
                if let Some(wm) = self.cur_mut() { wm.arc_beat_done[ci] = true; }
                if self.npc_arc_idx % 3 == 0 {
                    self.learn_true_name(sc_i * 4 + (ci % 4));
                }
            }
            self.dialogue_text = format!("{}\n{}", npc.hint_line, beat);
            self.sanity = (self.sanity + 3.0).min(100.0);
        }
    }

    pub fn dialogue_trade(&mut self) {
        let ci = self.active_npc_comp as usize;
        let Some((ni, traded)) = self.cur().map(|w| (w.npc_idx[ci].max(0) as usize, w.npc_traded[ci])) else { return };
        if traded {
            self.dialogue_text = "Мы уже обменялись. Береги себя.".into();
            self.dialogue_chars = 0.0;
            self.sfx("no");
            return;
        }
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        let has = if npc.trade_give == "food" { self.food > 0 } else { self.batteries > 0 };
        if !has {
            self.dialogue_text = format!("У тебя нет {}.", if npc.trade_give == "food" { "еды" } else { "батарейки" });
            self.dialogue_chars = 0.0;
            self.sfx("no");
            return;
        }
        if npc.trade_give == "food" { self.food -= 1; } else { self.batteries -= 1; }
        if let Some(w) = self.cur_mut() { w.npc_traded[ci] = true; w.npc_outcome[ci] = 1; }
        self.pass_trust += 1;
        self.helped_count += 1;
        match npc.trade_reward {
            "med" => { self.med += 1; self.bandages += 1; }
            "key" => self.keys += 1,
            "ammo" => self.ammo += 2,
            "ticket" => self.tickets_earned += 3,
            "memory" => self.gain_memory(),
            _ => self.batteries += 1,
        }
        self.dialogue_chars = 0.0;
        self.dialogue_text = format!("«Спасибо, что не прошёл мимо. Держи: {}!»", Self::loot_name(npc.trade_reward));
        self.sfx("pickup");
        self.vibrate_ms = 30;
        self.save_dirty = true;
    }

    pub fn dialogue_threaten(&mut self) {
        let ci = self.active_npc_comp as usize;
        let Some((ni, out)) = self.cur().map(|w| (w.npc_idx[ci].max(0) as usize, w.npc_outcome[ci])) else { return };
        if out == 2 {
            self.dialogue_text = "Забирать больше нечего.".into();
            self.dialogue_chars = 0.0;
            return;
        }
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        if let Some(w) = self.cur_mut() { w.npc_outcome[ci] = 2; }
        self.pass_grudge += 1;
        self.pass_fear += 1;
        self.stole_count += 1;
        self.food += 1;
        self.sanity = (self.sanity - 8.0).max(0.0);
        self.dialogue_chars = 0.0;
        self.dialogue_text = npc.threat_line.to_string();
        self.sfx("hurt");
        self.vibrate_ms = 40;
    }

    pub fn dialogue_insight(&mut self) {
        if self.sanity < 70.0 {
            self.sfx("no");
            self.dialogue_text = "Мысли путаются — нужен ясный рассудок (≥70%).".into();
            self.dialogue_chars = 0.0;
            return;
        }
        let ci = self.active_npc_comp as usize;
        let Some((ni, out)) = self.cur().map(|w| (w.npc_idx[ci].max(0) as usize, w.npc_outcome[ci])) else { return };
        if out == 3 {
            self.dialogue_text = "Он уже сказал всё, что знал.".into();
            self.dialogue_chars = 0.0;
            return;
        }
        let npc = &content::SCENARIO_NPCS[self.scenario.min(4)][ni.min(3)];
        if let Some(w) = self.cur_mut() { w.npc_outcome[ci] = 3; }
        self.pass_trust += 1;
        self.dialogue_chars = 0.0;
        self.dialogue_text = npc.insight_line.to_string();
        self.gain_memory();
    }

    pub fn open_note(&mut self, title: &str, body: &str) {
        if self.state == State::Note { return; }
        self.prev_state = self.state;
        self.note_title = title.to_string();
        self.note_body = body.to_string();
        self.note_anim = 0.0;
        self.note_closing = false;
        self.set_state(State::Note);
        self.sfx("scroll");
    }

    pub fn close_note(&mut self) {
        if self.state == State::Note && !self.note_closing {
            self.note_closing = true;
            self.sfx("page_turn");
        }
    }

    pub fn toggle_pause(&mut self) {
        if matches!(self.state, State::Combat | State::Suicide) {
            return;
        }
        if self.state == State::Play {
            self.prev_state = State::Play;
            self.set_state(State::Pause);
            self.sfx("ui");
            self.save_dirty = true;
        } else if self.state == State::Pause {
            self.set_state(State::Play);
            self.sfx("ui");
        }
    }

    pub fn explain_disabled(&mut self, id: &str) {
        let why = match id {
            "battery" => if self.batteries <= 0 { "Нет запасных батареек." } else { "Батарея и так почти полная." },
            "food" => "Еды нет — ищи в купе.",
            "med" => "Лекарств нет.",
            "sedative" => "Седативного нет.",
            "tool" => "Подручный предмет не найден.",
            "lock" => if self.comp < 0 { "Запирать можно только дверь купе." } else { "Нужен навык «Запирать» или ремень." },
            "barricade" => "Нужен навык «Баррикада» в журнале и купе.",
            "listen" => "Открой навык «Слушать» в журнале.",
            "rest" => self.rest_block_reason(),
            "keepsake" => "Пройди историю, чтобы открыть вещь.",
            "npc_trade" => "Не хватает предмета для обмена.",
            "action" => "Подойди ближе к двери или предмету.",
            "sec" => "Фонарь разряжен и запас пуст.",
            _ => "Сейчас это действие недоступно.",
        };
        self.sfx("no");
        self.msg(why);
    }

    pub fn handle_button(&mut self, id: &str) -> bool {
        if id.is_empty() { return false; }
        if self.state == State::Combat && (id.starts_with("c_") || id.starts_with("sk_") || id.starts_with("it_")) {
            return Combat::handle(self, id);
        }
        if self.state == State::Locomotive && id.starts_with("loco_") {
            self.locomotive_handle(id);
            return true;
        }
        if self.state == State::Play && self.door_anim_t > 0.0 && (id == "action" || id == "sec") {
            self.queued_btn_id = Some(id.to_string());
            self.queued_btn_t = 0.45;
            return true;
        }
        match id {
            "pause" => { self.toggle_pause(); true }
            "resume" => { if self.state == State::Pause { self.toggle_pause(); } true }
            "open_settings" => { self.prev_state = self.state; self.set_state(State::Settings); self.sfx("ui_soft"); true }
            "open_backpack" => { self.prev_state = self.state; self.set_state(State::Backpack); self.sfx("ui_soft"); true }
            "photo" => { self.prev_state = self.state; self.set_state(State::Photo); self.sfx("ui_soft"); true }
            "photo_exit" => { self.set_state(self.prev_state); self.sfx("ui_soft"); true }
            "start" | "retry" => { self.start_run(); true }
            "continue" => {
                if self.has_active_run {
                    if self.cur().is_none() { self.gen_wagon(self.wagon); }
                    self.snap_camera();
                    self.set_state(State::Play);
                    self.banner(format!("Вагон {}", self.wagon));
                }
                true
            }
            "go" => {
                let w = self.wagon;
                self.set_state(State::Play);
                self.enter_wagon(w);
                self.sfx("door");
                true
            }
            "help" => { self.prev_state = self.state; self.set_state(State::Help); true }
            "back" => {
                let next = match self.state {
                    State::Help => if self.prev_state == State::Settings { State::Settings } else { State::Menu },
                    State::Journal | State::Backpack | State::Settings => {
                        match self.prev_state {
                            State::Pause => State::Pause,
                            State::Play => State::Play,
                            _ => State::Menu,
                        }
                    }
                    _ => State::Menu,
                };
                self.set_state(next);
                true
            }
            "menu" => { self.set_state(State::Menu); true }
            "close_note" => { self.close_note(); true }
            "sec" => { self.press_secondary(); true }
            "action" => { self.action(); true }
            "food" => { self.use_food(); true }
            "med" => { self.use_med(); true }
            "sedative" => { self.use_sedative(); true }
            "battery" => { self.swap_battery(); true }
            "tool" => { self.use_tool(); true }
            "rest" => { self.rest_in_room(); true }
            "listen" => { self.listen(); true }
            "lock" => { self.lock_door(); true }
            "barricade" => { self.barricade(); true }
            "mute" => { self.meta.muted = !self.meta.muted; self.save_dirty = true; true }
            "vibrate" => { self.meta.vibrate = !self.meta.vibrate; self.save_dirty = true; true }
            "vol_m_dn" => { self.meta.music_vol = ((self.meta.music_vol - 0.1) * 10.0).round().clamp(0.0, 10.0) / 10.0; self.save_dirty = true; true }
            "vol_m_up" => { self.meta.music_vol = ((self.meta.music_vol + 0.1) * 10.0).round().clamp(0.0, 10.0) / 10.0; self.save_dirty = true; true }
            "vol_s_dn" => { self.meta.sfx_vol = ((self.meta.sfx_vol - 0.1) * 10.0).round().clamp(0.0, 10.0) / 10.0; self.save_dirty = true; true }
            "vol_s_up" => { self.meta.sfx_vol = ((self.meta.sfx_vol + 0.1) * 10.0).round().clamp(0.0, 10.0) / 10.0; self.save_dirty = true; true }
            "ver_tap" => {
                self.settings_ver_taps = self.settings_ver_taps.saturating_add(1);
                if self.settings_ver_taps >= 5 {
                    self.audit_unlocked = true;
                    self.sfx("pickup");
                    self.msg("Скрытый режим аудита разблокирован.");
                }
                true
            }
            "audit" => {
                let rep = crate::audit::SelfAudit::run(self);
                self.open_note("Самопроверка · VAGON 0", &rep.to_ru_text());
                true
            }
            "journal" => {
                self.prev_state = self.state;
                self.journal_page_anim = 0.0;
                self.set_state(State::Journal);
                self.sfx("page_turn");
                true
            }
            "jtab0" | "jtab1" | "jtab2" | "jtab3" => {
                self.journal_tab = (id.as_bytes()[4] - b'0') as usize;
                self.journal_page_anim = 1.0;
                self.sfx("page_turn");
                true
            }
            "npc_ask" => { self.dialogue_ask_hint(); true }
            "npc_trade" => { self.dialogue_trade(); true }
            "npc_threat" => { self.dialogue_threaten(); true }
            "npc_insight" => { self.dialogue_insight(); true }
            "npc_skip" => { self.dialogue_chars = self.dialogue_text.chars().count() as f32; true }
            "npc_recruit" => { self.dialogue_recruit_companion(); true }
            "npc_leave" => { self.active_npc_comp = -1; self.set_state(State::Play); self.sfx("ui_soft"); true }
            "tear_ticket" => { self.tear_ticket_corner(); true }
            "mark_chalk" => { self.mark_chalk(); true }
            "wagon0" => { self.wagon_zero(); true }
            "ev0" => { self.choose_event(0); true }
            "ev1" => { self.choose_event(1); true }
            "ev2" => { self.choose_event(2); true }
            "keepsake" => {
                if !self.meta.keepsake.iter().any(|&k| k) {
                    self.sfx("no");
                    return true;
                }
                for step in 1..=6 {
                    let mut n = self.meta.chosen_keepsake + step;
                    if n > 4 { n = -1; }
                    if n == -1 || self.meta.keepsake[n as usize] {
                        self.meta.chosen_keepsake = n;
                        break;
                    }
                }
                self.save_dirty = true;
                true
            }
            _ => {
                if let Some(rest) = id.strip_prefix("up") {
                    if let Ok(idx) = rest.parse::<usize>() {
                        if idx < 4 {
                            let cost = 5 + self.meta.upgrades[idx] * 5;
                            if self.meta.upgrades[idx] < 3 && self.meta.tickets >= cost {
                                self.meta.tickets -= cost;
                                self.meta.upgrades[idx] += 1;
                                self.sfx("pickup");
                                self.save_dirty = true;
                            } else {
                                self.sfx("no");
                                self.msg(if self.meta.upgrades[idx] >= 3 { "Максимум." } else { "Не хватает обрывков." });
                            }
                            return true;
                        }
                    }
                }
                if let Some(rest) = id.strip_prefix("verb") {
                    if let Ok(idx) = rest.parse::<usize>() {
                        if idx < 5 {
                            let cost = content::VERB_COST[idx];
                            if !self.meta.verbs[idx] && self.meta.tickets >= cost {
                                self.meta.tickets -= cost;
                                self.meta.verbs[idx] = true;
                                self.sfx("pickup");
                                self.save_dirty = true;
                            } else {
                                self.sfx("no");
                                self.msg(if self.meta.verbs[idx] { "Уже открыт." } else { "Не хватает обрывков." });
                            }
                            return true;
                        }
                    }
                }
                false
            }
        }
    }

    pub fn tick(&mut self, dt: f32) {
        let dt = dt.clamp(0.0, 0.05);
        self.time += dt;
        self.msg_t = (self.msg_t - dt).max(0.0);
        self.banner_t = (self.banner_t - dt).max(0.0);
        self.transition_t = (self.transition_t - dt).max(0.0);
        self.grace_t = (self.grace_t - dt).max(0.0);
        self.anim_t = (self.anim_t - dt).max(0.0);
        self.shake_t = (self.shake_t - dt).max(0.0);
        self.turn_t = (self.turn_t - dt).max(0.0);
        self.door_open_t = (self.door_open_t - dt).max(0.0);
        self.screen_flash_t = (self.screen_flash_t - dt).max(0.0);
        self.screen_anim_t = (self.screen_anim_t - dt).max(0.0);
        self.hint_anim_t = (self.hint_anim_t - dt).max(0.0);
        self.locked_rattle_t = (self.locked_rattle_t - dt).max(0.0);
        self.anomaly_pulse_t = (self.anomaly_pulse_t - dt).max(0.0);
        self.anomaly_door_t = (self.anomaly_door_t - dt).max(0.0);
        self.btn_bounce_t = (self.btn_bounce_t - dt).max(0.0);
        self.btn_flash_t = (self.btn_flash_t - dt).max(0.0);
        self.sound_cue_t = (self.sound_cue_t - dt).max(0.0);
        self.station_flash_t = (self.station_flash_t - dt).max(0.0);
        self.quiet_moment_t = (self.quiet_moment_t - dt).max(0.0);
        self.pickup_blend = (self.pickup_blend - dt).max(0.0);
        self.flash_draw_t = (self.flash_draw_t - dt).max(0.0);
        self.le_flash_t = (self.le_flash_t - dt).max(0.0);
        self.skill_anim_t = (self.skill_anim_t - dt).max(0.0);
        self.journal_page_anim = (self.journal_page_anim - dt * 3.8).max(0.0);
        if self.screamer_t > 0.0 {
            self.screamer_t = (self.screamer_t - dt).max(0.0);
            if self.screamer_t <= 0.0 { self.active_screamer = -1; }
        }
        if self.screamer_cd > 0.0 { self.screamer_cd -= dt; }

        if self.state == State::Dialogue {
            let max_c = self.dialogue_text.chars().count() as f32;
            if self.dialogue_chars < max_c {
                let prev_i = self.dialogue_chars as usize;
                self.dialogue_chars = (self.dialogue_chars + dt * 44.0).min(max_c);
                if self.dialogue_chars as usize / 3 > prev_i / 3 {
                    self.sfx("type_tick");
                }
            }
        }

        if self.attack_t > 0.0 {
            self.attack_t = (self.attack_t - dt).max(0.0);
            let p = 1.0 - self.attack_t / self.attack_dur.max(0.01);
            self.attack_offset_x = if p < 0.28 {
                self.facing as f32 * 52.0 * (p / 0.28)
            } else if p < 0.60 {
                self.facing as f32 * 52.0
            } else {
                self.facing as f32 * 52.0 * (1.0 - (p - 0.60) / 0.40)
            };
        } else {
            self.attack_offset_x = 0.0;
        }

        // Smooth bars & floating objects
        self.disp_hp += (self.hp - self.disp_hp) * (dt * 9.0).min(1.0);
        if self.ghost_hp > self.hp { self.ghost_hp = (self.ghost_hp - dt * 22.0).max(self.hp); } else { self.ghost_hp = self.hp; }
        self.disp_sanity += (self.sanity - self.disp_sanity) * (dt * 9.0).min(1.0);
        self.disp_battery += (self.battery - self.disp_battery) * (dt * 9.0).min(1.0);
        self.disp_stamina += (self.stamina - self.disp_stamina) * (dt * 12.0).min(1.0);
        self.display_px += (self.px - self.display_px) * (dt * 20.0).min(1.0);
        if (self.px - self.display_px).abs() < 0.6 { self.display_px = self.px; }
        if self.comp < 0 && !self.smoking {
            let tc = (self.display_px - 640.0).clamp(0.0, WORLD_W - 1280.0);
            self.cam_x += (tc - self.cam_x) * (dt * 9.0).min(1.0);
        } else {
            self.cam_x = 0.0;
        }

        self.floats.retain_mut(|f| { f.t -= dt; f.y -= dt * 52.0; f.t > 0.0 });
        self.ripples.retain_mut(|r| { r.t -= dt; r.t > 0.0 });
        self.flying_icons.retain_mut(|fi| { fi.t += dt; fi.t < fi.dur });
        self.particles.retain_mut(|pt| { pt.t -= dt; pt.x += pt.vx * dt; pt.y += pt.vy * dt; pt.vy += 520.0 * dt; pt.t > 0.0 });

        if self.state == State::Note {
            if self.note_closing {
                self.note_anim -= dt / 0.24;
                if self.note_anim <= 0.0 {
                    self.note_anim = 0.0;
                    self.note_closing = false;
                    let back = if self.prev_state == State::Note { State::Play } else { self.prev_state };
                    self.set_state(back);
                }
            } else {
                self.note_anim = (self.note_anim + dt / 0.26).min(1.0);
            }
        }

        // Smooth enemies physics/blend even in Combat
        if let Some(w) = self.wagons.get_mut(&self.wagon) {
            for e in &mut w.enemies {
                e.flash_t = (e.flash_t - dt).max(0.0);
                e.stagger_t = (e.stagger_t - dt).max(0.0);
                e.lunge_t = (e.lunge_t - dt).max(0.0);
                e.guard_t = (e.guard_t - dt).max(0.0);
                e.blend_t = (e.blend_t - dt).max(0.0);
                if e.dead { e.death_t = (e.death_t - dt).max(0.0); }
                if e.vx.abs() > 1.0 {
                    let b_max = if e.loc < 0 { MAX_CORR_PX } else { MAX_PX };
                    let b_min = if e.loc < 0 { MIN_CORR_PX } else { MIN_PX };
                    e.x = (e.x + e.vx * dt).clamp(b_min, b_max);
                    e.vx *= 0.06f32.powf(dt);
                } else {
                    e.vx = 0.0;
                }
            }
        }

        if self.hit_stop_t > 0.0 { self.hit_stop_t = (self.hit_stop_t - dt).max(0.0); return; }
        if self.state == State::Combat {
            self.c_pressure = self.c_pressure.clamp(0.0, 1.0);
            Combat::tick(self, dt);
            return;
        }
        if self.state == State::Suicide {
            self.suicide_t -= dt;
            if self.suicide_t <= 0.0 {
                self.die(&format!("Рассудок иссяк ({}). Ты открыл дверь в ночь.", self.where_str()));
            }
            return;
        }
        if self.state != State::Play { return; }

        if self.rest_t > 0.0 {
            self.rest_t = (self.rest_t - dt).max(0.0);
            if self.rest_t <= 0.0 { self.msg("Отдых окончен. Иди дальше."); }
            return;
        }

        // Physical hide transition (#5, #35)
        if self.hide_dir != 0 {
            self.hide_blend += self.hide_dir as f32 * (dt / 0.56);
            if self.hide_blend >= 1.0 { self.hide_blend = 1.0; self.hide_dir = 0; self.hidden = true; }
            else if self.hide_blend <= 0.0 { self.hide_blend = 0.0; self.hide_dir = 0; self.hidden = false; }
        }

        // Real breathing cycle (#34, N10, N27)
        self.breath_phase = (self.breath_phase + dt * 1.35) % 6.28318;
        if self.hidden && self.holding_breath {
            self.breath_reserve = (self.breath_reserve - dt * 18.0).max(0.0);
            if self.breath_reserve <= 0.0 {
                self.holding_breath = false;
                self.breath_exhaust_t = 2.4;
                self.noise += 2.6;
                self.shake_t = 0.25;
                self.vibrate_ms = 85;
                self.sfx("breath_panic");
                self.float_text(self.px, 455.0, "ХАА! ВДОХ!", 0xFFFF6B5E);
                self.msg("Воздух кончился — шумный вдох! Он услышал!");
            }
        } else {
            self.breath_exhaust_t = (self.breath_exhaust_t - dt).max(0.0);
            self.breath_reserve = (self.breath_reserve + dt * 26.0).min(100.0);
        }

        if self.move_t > 0.0 {
            self.move_t -= dt;
            if self.move_t <= 0.0 { self.moving = false; self.vx = 0.0; }
        } else {
            self.vx *= 0.04f32.powf(dt);
            self.visual_tilt *= 0.04f32.powf(dt);
        }
        let target_move = if self.moving && !self.hidden && self.hide_dir == 0 { 1.0 } else { 0.0 };
        self.move_blend += (target_move - self.move_blend) * (dt * 6.0).min(1.0);
        if self.move_blend < 0.01 && target_move == 0.0 { self.move_blend = 0.0; }

        if !self.moving && !self.hidden && self.hide_dir == 0 && self.attack_t <= 0.0 {
            self.idle_timer += dt;
            if self.glance_t > 0.0 { self.glance_t = (self.glance_t - dt).max(0.0); }
            else if self.idle_timer > 2.6 && (self.idle_timer % 4.0) < dt * 1.5 {
                self.glance_t = 1.0;
                self.glance_dir = if self.rng.next_bool() { -1 } else { 1 };
            }
        } else {
            self.idle_timer = 0.0;
            self.glance_t = 0.0;
        }

        // Queued button execution (#27)
        if self.queued_btn_t > 0.0 {
            self.queued_btn_t -= dt;
            if self.door_anim_t <= 0.0 && self.hit_stop_t <= 0.0 {
                if let Some(qid) = self.queued_btn_id.take() {
                    self.queued_btn_t = 0.0;
                    self.handle_button(&qid);
                }
            } else if self.queued_btn_t <= 0.0 {
                self.queued_btn_id = None;
            }
        }

        // Door animation completion
        if self.door_anim_t > 0.0 {
            self.door_anim_t -= dt;
            if self.door_anim_t <= 0.0 {
                let k = self.door_anim_kind;
                let tgt = self.door_anim_target;
                self.door_anim_kind = -1;
                self.complete_door_scene(k, tgt);
            }
            return;
        }

        // Auto-walk to target (#31)
        if self.dest_x >= 0.0 && !self.hidden && self.hide_dir == 0 {
            let d = self.dest_x - self.px;
            if d.abs() < 20.0 {
                self.dest_x = -1.0;
                if self.dest_action {
                    self.dest_action = false;
                    self.pending_target = TargetKind::None;
                    self.action();
                }
            } else {
                self.move_hero(if d > 0.0 { 1 } else { -1 }, dt);
            }
        }

        if self.smoking {
            self.sanity = (self.sanity + dt * 2.2).min(100.0);
            self.stamina = (self.stamina + dt * 24.0).min(100.0);
            self.cold = (self.cold - dt * 12.0).max(0.0);
        }

        // Weather cycle (#14)
        self.weather_t -= dt;
        if self.weather_t <= 0.0 {
            self.weather = (self.weather + 1) % 4;
            self.weather_t = 32.0 + self.rng.next_f32() * 18.0;
            if self.weather == W_STATION {
                self.station_flash_t = 2.0;
                self.sfx("bell_distant");
            }
        }

        // Living train (#7 + V7 chalk erasure/forgery!)
        self.living_train_t -= dt;
        if self.living_train_t <= 0.0 && !self.smoking {
            self.living_train_t = 20.0 + self.rng.next_f32() * 12.0;
            let c = self.rng.next_usize(COMPS);
            if c as i32 != self.comp {
                let roll = self.rng.next_i32(4);
                if let Some(w) = self.cur_mut() {
                    match roll {
                        0 => { w.passenger[c] = (w.passenger[c] + 1) % content::COMP_PASSENGER.len(); w.just_left[c] = true; }
                        1 => { w.note_continued[c] = true; }
                        2 => { if w.chalk[c] { w.chalk[c] = false; } else { w.chalk[c] = true; w.chalk_forged[c] = true; } }
                        _ => {}
                    }
                }
            }
        }

        // V18: Exterior coupling wind gust cycle
        if self.coupling {
            self.gust_t -= dt;
            if self.gust_t <= 0.0 {
                self.gust_active = !self.gust_active;
                self.gust_t = if self.gust_active { 1.8 } else { 2.8 + self.rng.next_f32() * 1.4 };
                if self.gust_active { self.sfx("coupling_wind"); }
            }
        }
        // V19: Expanding visible noise rings
        self.noise_rings.retain_mut(|r| { r.2 += dt; r.2 < r.3 });
        // V16: Sleep debt microsleep blink
        self.microsleep_t = (self.microsleep_t - dt).max(0.0);
        if self.sleep_debt >= 40.0 && !self.smoking && self.microsleep_t <= 0.0 && self.rng.next_f32() < dt * 0.08 {
            self.microsleep_t = 0.36;
        }
        // V5: Dog follows hero & warns 3s BEFORE normal Controller warning!
        if self.dog_active && !self.dog_lost && !self.coupling {
            let target_dx = (self.px - self.facing as f32 * 88.0).clamp(self.min_px(), self.max_px());
            self.dog_x += (target_dx - self.dog_x) * (dt * 4.5).min(1.0);
            if self.m_state == M_COOLDOWN && self.m_cooldown < 3.2 && self.dog_warn_t <= 0.0 && !self.smoking {
                self.dog_warn_t = 6.0;
                self.sfx("dog_growl");
                self.float_text(self.dog_x, 520.0, "Р-Р-Р! ОН БЛИЗКО!", 0xFFFFD166);
            }
            self.dog_warn_t = (self.dog_warn_t - dt).max(0.0);
        }
        // V20: Autonomous shadow enters rooms ahead at low sanity (<38)
        self.shadow_active = self.sanity < 38.0 && !self.smoking && !self.coupling;
        if self.shadow_active {
            let target_sx = (self.px + self.facing as f32 * 185.0).clamp(self.min_px(), self.max_px());
            self.shadow_x += (target_sx - self.shadow_x) * (dt * 2.8).min(1.0);
        }

        // Slow honest flashlight battery drain: 0.28%/s (~6.0 min full) down to 0.16%/s (~10.4 min Lv3)
        let anom = self.cur().map(|w| w.anomaly).unwrap_or(-1);
        if self.flashlight && self.battery > 0.0 {
            let rate = (0.28 - self.meta.upgrades[0] as f32 * 0.04) * if anom == 3 { 1.5 } else { 1.0 };
            self.battery = (self.battery - dt * rate).max(0.0);
            if !self.smoking { self.fear_light_sec += dt; }
            if self.battery <= 0.0 {
                self.flashlight = false;
                self.msg(if self.batteries > 0 { "Фонарь сел! Нажми «БАТАРЕЯ»." } else { "Батарейки сели." });
            }
        } else if !self.smoking {
            self.kept_light_off_sec += dt;
            // N21 #9: developing film in dark
            self.film_dark_sec += dt;
            if self.film_dark_sec >= 8.0 { self.film_developed = true; }
        }

        // Body system (#15 + V1 theme physics: frozen, bathhouse, boiler, burnt!)
        let cur_th = self.cur().map(|w| w.theme).unwrap_or(0);
        if !self.smoking {
            if cur_th == 16 {
                self.cold = (self.cold - dt * 8.0).max(0.0); // bathhouse steam warms fast
            } else if cur_th == 19 {
                self.cold = 0.0; // boiler furnace heat
            } else {
                let th_cold_mul = if cur_th == 1 { 1.8 } else { 1.0 }; // frozen V1
                let cold_rate = match self.weather { W_SNOW => 0.56, W_TUNNEL => 0.42, _ => 0.30 } * th_cold_mul * (1.0 - self.cold_res());
                self.cold = (self.cold + dt * cold_rate).min(100.0);
            }
            self.hunger = (self.hunger + dt * 0.20).min(100.0);
            if cur_th == 5 {
                self.stamina = (self.stamina - dt * 1.4).max(0.0); // burnt smoke drains stamina
            }
            if self.cold > 40.0 {
                self.breath_vapor_t -= dt;
                if self.breath_vapor_t <= 0.0 {
                    self.breath_vapor_t = 1.4;
                    self.particles.push(Particle { x: self.px + self.facing as f32 * 24.0, y: 492.0, vx: self.facing as f32 * 20.0, vy: -18.0, t: 0.8, max_t: 0.8, size: 6.0, color: 0x88E6F2FF });
                }
            }
            if self.bleeding {
                self.hp -= dt * 0.35;
                self.bleed_particle_t -= dt;
                if self.bleed_particle_t <= 0.0 {
                    self.bleed_particle_t = 0.75;
                    self.particles.push(Particle { x: self.px, y: 595.0, vx: (self.rng.next_f32() - 0.5) * 18.0, vy: 35.0, t: 0.6, max_t: 0.6, size: 3.6, color: 0xCCAA1E1E });
                }
            }
        }

        // Sanity drain + V1 chapel sanctuary / circus / kids lullaby + N35 lethal zero-sanity check
        let d = Self::difficulty(self.wagon);
        if cur_th == 10 && !self.smoking {
            self.sanity = (self.sanity + dt * 1.2).min(100.0); // V1 chapel sanctuary!
        } else if cur_th == 9 && !self.flashlight && !self.smoking {
            self.sanity = (self.sanity + dt * 0.45).min(100.0); // V1 kids lullaby in dark
        }
        let mut san_drain = (if self.flashlight { 0.07 } else { 0.42 }) + d * 0.18 - self.meta.upgrades[3] as f32 * 0.04;
        if cur_th == 8 { san_drain *= 1.25; } // V1 circus
        if !self.flashlight && self.meta.chosen_keepsake == 2 { san_drain *= 0.75; }
        if self.weather == W_TUNNEL && !self.flashlight { san_drain *= 1.25; }
        if anom == 1 { san_drain *= 1.8; }
        if self.hidden { san_drain += 0.22; }
        if self.smoking || self.quiet_moment_t > 0.0 || cur_th == 10 { san_drain = 0.0; }
        self.sanity = (self.sanity - dt * san_drain.max(0.0)).clamp(0.0, 100.0);
        if self.sanity <= 0.0 && !self.smoking {
            self.begin_suicide();
            return;
        }
        let max_stam = if self.hunger > 65.0 { 74.0 } else { 100.0 };
        let stam_regen = (if anom == 1 { 8.0 } else { 14.0 }) * if self.cold > 55.0 { 0.75 } else { 1.0 } * if cur_th == 1 { 0.75 } else { 1.0 };
        self.stamina = (self.stamina + dt * stam_regen).min(max_stam);
        self.noise = (self.noise - dt * 0.22).clamp(0.0, 4.0);

        if self.hp <= 0.0 {
            let cause = if self.bleeding { format!("Кровотечение ({})", self.where_str()) } else { format!("Раны ({})", self.where_str()) };
            self.die(&cause);
            return;
        }

        // Light entity stage decay
        let cur_comp = self.comp;
        if let Some(w) = self.cur_mut() {
            if w.has_light_entity && !w.light_entity_defeated && w.light_entity_comp == cur_comp && w.light_entity_stage > 0 {
                w.light_entity_idle_t += dt;
                if w.light_entity_idle_t > 12.0 { w.light_entity_idle_t = 0.0; w.light_entity_stage -= 1; }
            }
        }

        // Normal enemies AI -> enters turn-based VATS combat on contact!
        if !self.smoking {
            let mut engage: Option<usize> = None;
            let px = self.px;
            let comp = self.comp;
            let hidden = self.hidden;
            let flash_slow = if self.scenario == 1 { 0.36 } else if self.meta.chosen_keepsake == 3 { 0.45 } else { 0.62 };
            let flash_on = self.flashlight && self.battery > 0.0;
            let noise = self.noise;
            if let Some(w) = self.wagons.get_mut(&self.wagon) {
                for (i, e) in w.enemies.iter_mut().enumerate() {
                    if e.dead || e.loc != comp { continue; }
                    e.atk_cd = (e.atk_cd - dt).max(0.0);
                    if e.sleeping {
                        if (flash_on && (px - e.x).abs() < 220.0) || noise > 2.0 {
                            e.sleeping = false; e.facing = if px >= e.x { 1 } else { -1 }; e.set_anim_state(E_ALERT, 0.7);
                        }
                        continue;
                    }
                    if e.disguised {
                        if (px - e.x).abs() < 150.0 {
                            e.disguised = false; e.facing = if px >= e.x { 1 } else { -1 }; e.set_anim_state(E_ALERT, 0.7);
                        }
                        continue;
                    }
                    if e.on_rack {
                        if (px - e.x).abs() < 230.0 {
                            e.on_rack = false; e.facing = if px >= e.x { 1 } else { -1 }; e.set_anim_state(E_ALERT, 0.7);
                        }
                        continue;
                    }
                    if e.stagger_t > 0.0 { continue; }
                    if hidden {
                        e.set_anim_state(E_SEARCH, 0.5);
                        continue;
                    }
                    let dist = e.x - px;
                    let abs_d = dist.abs();
                    if abs_d <= 78.0 && e.atk_cd <= 0.0 {
                        engage = Some(i);
                        break;
                    }
                    if abs_d < 420.0 {
                        e.set_anim_state(E_WALK, 0.0);
                        let sp = e.speed * if flash_on && abs_d < 280.0 { flash_slow } else { 1.0 };
                        let step = -dist.signum() * (abs_d - 60.0).max(0.0).min(sp * dt);
                        if step.abs() > 0.01 { e.facing = if step > 0.0 { 1 } else { -1 }; }
                        let b_min = if comp < 0 { MIN_CORR_PX } else { MIN_PX };
                        let b_max = if comp < 0 { MAX_CORR_PX } else { MAX_PX };
                        e.x = (e.x + step).clamp(b_min, b_max);
                        e.walk_phase += step.abs() / 52.0;
                    } else {
                        e.set_anim_state(E_IDLE, 0.0);
                    }
                }
            }
            if let Some(ei) = engage {
                Combat::enter(self, ei, false);
                return;
            }
        }

        // Controller (unfightable rare fair event — NEVER enters turn-based combat!)
        self.tick_monster(dt, d);
    }

    fn tick_monster(&mut self, dt: f32, d: f32) {
        if self.grace_t > 0.0 || self.smoking || self.wagon == self.start_wagon || self.quiet_moment_t > 0.0 {
            if self.m_state != M_COOLDOWN && (self.smoking || self.wagon == self.start_wagon) {
                self.m_state = M_COOLDOWN;
                self.m_cooldown = self.m_cooldown.max(45.0);
                self.m_loc = -1;
                self.m_leaving = false;
            }
            return;
        }
        match self.m_state {
            M_COOLDOWN => {
                let speed_up = if self.flashlight { 1.15 } else { 0.80 } + self.noise.clamp(0.0, 4.0) * 0.20;
                self.m_cooldown -= dt * speed_up;
                if self.m_cooldown <= 0.0 {
                    self.m_state = M_WARNING;
                    self.m_warn_dur = (9.8 - d * 2.2).clamp(6.8, 10.5);
                    self.m_state_t = self.m_warn_dur;
                    self.last_warn_lead_sec = self.m_warn_dur;
                    self.m_warned = true;
                    self.sfx("monster_warn");
                    self.record_sound_cue(-1, "ХОЛОД — ОН ИДЁТ!", 0xFFA8DCFF, "monster_warn");
                    self.msg("Фонарь мигает синим! Гаси свет и лезь под полку.");
                }
            }
            M_WARNING => {
                self.m_state_t -= dt;
                if self.m_state_t <= 0.0 {
                    self.m_state = M_ENTER;
                    self.m_wagon = self.wagon;
                    self.m_loc = self.comp;
                    self.m_appearances += 1;
                    self.meta.stamps[3] = true;
                    self.m_x = if self.comp >= 0 {
                        if self.layout_exit_x() < 300.0 { 110.0 } else { 890.0 }
                    } else if self.px > self.center_world_x() {
                        LEFT_EXIT_X + 25.0
                    } else {
                        RIGHT_EXIT_X - 25.0
                    };
                    self.m_facing = if self.px >= self.m_x { 1 } else { -1 };
                    self.m_move_blend = 1.0;
                    self.sfx("door");
                }
            }
            M_ENTER | M_STALK => {
                let sp = (380.0 + d * 48.0) * if self.door_locked { 0.55 } else { 1.0 } * if self.barricaded { 0.45 } else { 1.0 };
                // Physical room separation: Controller must cross doors rather than catching through walls.
                if self.m_loc != self.comp {
                    if self.m_loc == -1 && self.comp >= 0 {
                        let door_x = DOOR_X[(self.comp as usize).min(COMPS - 1)];
                        let dist_d = door_x - self.m_x;
                        if dist_d.abs() > 32.0 {
                            let step = dist_d.signum() * dist_d.abs().min(sp * dt);
                            self.m_x += step;
                            self.m_facing = if step >= 0.0 { 1 } else { -1 };
                            self.m_walk_phase += step.abs() / 54.0;
                            self.m_move_blend = 1.0;
                        } else if self.door_locked || self.barricaded || (self.hidden && !self.flashlight) {
                            self.m_state = M_LEAVE;
                            self.m_leaving = true;
                            self.m_move_blend = 0.0;
                            self.msg("Он подёргал ручку купе… и пошёл дальше.");
                        } else {
                            self.m_loc = self.comp;
                            self.m_x = self.layout_exit_x();
                            self.m_facing = if self.px >= self.m_x { 1 } else { -1 };
                            self.sfx("door");
                        }
                    } else if self.m_loc >= 0 && self.comp == -1 {
                        let exit_x = self.layout_exit_x();
                        let dist_e = exit_x - self.m_x;
                        if dist_e.abs() > 32.0 {
                            let step = dist_e.signum() * dist_e.abs().min(sp * dt);
                            self.m_x += step;
                            self.m_facing = if step >= 0.0 { 1 } else { -1 };
                            self.m_walk_phase += step.abs() / 54.0;
                            self.m_move_blend = 1.0;
                        } else {
                            let prev_c = (self.m_loc as usize).min(COMPS - 1);
                            self.m_loc = -1;
                            self.m_x = DOOR_X[prev_c];
                            self.m_facing = if self.px >= self.m_x { 1 } else { -1 };
                            self.sfx("door");
                        }
                    } else {
                        self.m_state = M_LEAVE;
                        self.m_leaving = true;
                    }
                    return;
                }
                let dist = self.px - self.m_x;
                if dist.abs() > 12.0 {
                    let step = dist.signum() * dist.abs().min(sp * dt);
                    self.m_x += step;
                    self.m_facing = if step >= 0.0 { 1 } else { -1 };
                    self.m_walk_phase += step.abs() / 54.0;
                    self.m_move_blend = 1.0;
                }
                if self.hidden && (self.m_x - self.px).abs() < 120.0 {
                    self.m_state = M_SEARCH;
                    self.m_state_t = 3.2;
                    self.m_move_blend = 0.0;
                } else if !self.hidden && (self.m_x - self.px).abs() < 64.0 {
                    self.m_state = M_WINDUP;
                    self.m_state_t = 0.65;
                    self.m_move_blend = 0.0;
                    self.sfx("windup");
                }
            }
            M_SEARCH => {
                self.m_state_t -= dt;
                self.m_move_blend = 0.0;
                if self.m_state_t <= 0.0 {
                    if self.rng.next_f32() < self.detection_chance() {
                        self.monster_catch();
                    } else {
                        self.m_state = M_LEAVE;
                        self.m_leaving = true;
                        self.msg("Он постоял у полки… и прошёл мимо.");
                    }
                }
            }
            M_WINDUP => {
                self.m_state_t -= dt;
                if self.hidden {
                    self.m_state = M_SEARCH;
                    self.m_state_t = 2.8;
                } else if self.m_state_t <= 0.0 {
                    self.monster_catch();
                }
            }
            M_LEAVE => {
                let exit = if self.m_loc >= 0 { self.layout_exit_x() } else { LEFT_EXIT_X };
                let dist = exit - self.m_x;
                if dist.abs() > 18.0 {
                    let step = dist.signum() * dist.abs().min(320.0 * dt);
                    self.m_x += step;
                    self.m_facing = if step >= 0.0 { 1 } else { -1 };
                    self.m_walk_phase += step.abs() / 54.0;
                    self.m_move_blend = 1.0;
                } else {
                    self.m_state = M_COOLDOWN;
                    self.m_leaving = false;
                    self.m_loc = -1;
                    self.m_cooldown = (66.0 - d * 22.0).max(38.0);
                    self.m_wagon = WAGONS.min(self.wagon + 2);
                    self.sfx("door");
                }
            }
            _ => {
                self.m_state = M_COOLDOWN;
            }
        }
    }

    /// N10 fix: catching the player under the bunk resets ALL hide & breath state cleanly.
    pub fn monster_catch(&mut self) {
        self.hp -= 30.0;
        self.sanity = (self.sanity - 16.0).max(0.0);
        self.ticket_holes = (self.ticket_holes + 1).min(5); // V6 ticket holes!
        self.hurt_t = 0.7;
        self.hidden = false;
        self.hide_blend = 0.0;
        self.hide_dir = 0;
        self.holding_breath = false;
        self.breath_exhaust_t = 0.0;
        self.dest_x = -1.0;
        self.pending_attack = false;
        self.vibrate_ms = 120;
        self.shake_t = 0.35;
        self.screen_flash_t = 0.22;
        self.screen_flash_color = 0x66AA1111;
        self.set_anim("hurt", 0.6);
        self.sfx("monster_catch");
        self.sfx("ticket_punch");
        self.float_text(self.px, 240.0, "-30 ПРОБИЛ БИЛЕТ", 0xFFFF6E64);
        self.msg("Холодно, как речная вода. Он отходит.");
        self.m_state = M_COOLDOWN;
        self.m_leaving = false;
        self.m_checked = false;
        self.m_cooldown = (64.0 - Self::difficulty(self.wagon) * 24.0).max(38.0);
        self.m_wagon = WAGONS.min(self.wagon + 2);
        self.m_loc = -1;
        self.m_x = 110.0;
        if self.hp <= 0.0 {
            self.die(&format!("Контролёр догнал тебя ({}) и пробил билет.", self.where_str()));
        } else if self.sanity <= 0.0 {
            self.begin_suicide();
        }
    }

    // ---------- Serialization: V6 native + V1..V5 legacy migration ----------
    pub fn serialize_run(&self) -> String {
        if !self.has_active_run {
            return String::new();
        }
        let mut fields = vec![
            "V7".to_string(),
            self.scenario.to_string(),
            self.wagon.to_string(),
            self.start_wagon.to_string(),
            self.comp.to_string(),
            format!("{:.1}", self.px),
            self.facing.to_string(),
            format!("{:.1}", self.hp),
            format!("{:.1}", self.sanity),
            format!("{:.1}", self.stamina),
            format!("{:.1}", self.battery),
            self.food.to_string(),
            self.med.to_string(),
            self.batteries.to_string(),
            self.bandages.to_string(),
            self.adrenaline.to_string(),
            self.sedative.to_string(),
            self.vamp_serum.to_string(),
            self.ammo.to_string(),
            self.keys.to_string(),
            enc(&self.weapon),
            self.weapon_dmg.to_string(),
            self.weapon_dur.to_string(),
            if self.gun { "1" } else { "0" }.to_string(),
            self.coat.to_string(),
            self.gloves.to_string(),
            self.boots.to_string(),
            enc(&self.tool),
            if self.flashlight { "1" } else { "0" }.to_string(),
            if self.hidden { "1" } else { "0" }.to_string(),
            if self.smoking { "1" } else { "0" }.to_string(),
            self.smoke_left_wagon.to_string(),
            self.smoke_right_wagon.to_string(),
            self.memories.to_string(),
            self.wagons_passed.to_string(),
            self.tickets_earned.to_string(),
            self.m_wagon.to_string(),
            self.m_state.to_string(),
            format!("{:.1}", self.m_cooldown),
            self.m_appearances.to_string(),
            self.weather.to_string(),
            format!("{:.1}", self.cold),
            format!("{:.1}", self.hunger),
            if self.bleeding { "1" } else { "0" }.to_string(),
            if self.limp { "1" } else { "0" }.to_string(),
            if self.hurt_hand { "1" } else { "0" }.to_string(),
            format!("{:.1}", self.breath_reserve),
            format!("{:.1}", self.cam_x),
            self.helped_count.to_string(),
            self.stole_count.to_string(),
            self.hid_total_count.to_string(),
            self.screamer_count.to_string(),
            self.combats_won.to_string(),
            self.pass_trust.to_string(),
            self.pass_grudge.to_string(),
            if self.boss_spawned { "1" } else { "0" }.to_string(),
            if self.boss_dead { "1" } else { "0" }.to_string(),
        ];
        // Compact current wagon snapshot
        if let Some(w) = self.cur() {
            let mut ws = format!("{},{},{},{},{},{}", w.num, w.theme, w.layout, w.anomaly, w.locked as u8, w.unlocked as u8);
            ws.push('#');
            let es: Vec<String> = w.enemies.iter().map(|e| format!("{}~{:.1}~{:.1}~{:.1}~{:.1}~{:.1}~{}~{}", e.loc, e.x, e.hp, e.max_hp, e.speed, e.dmg, e.dead as u8, e.kind)).collect();
            ws.push_str(&es.join(":"));
            ws.push('#');
            let ls: Vec<String> = w.loot.iter().map(|l| format!("{}~{:.1}~{}~{}~{}~{}", l.comp, l.x, enc(&l.kind), l.taken as u8, l.dark_only as u8, l.spot.to_u8())).collect();
            ws.push_str(&ls.join(":"));
            fields.push(ws);
        } else {
            fields.push("-".into());
        }
        // V7 extra run fields appended cleanly
        fields.push(self.ticket_holes.to_string());
        fields.push(if self.ticket_torn { "1" } else { "0" }.to_string());
        fields.push(if self.ticket_forged { "1" } else { "0" }.to_string());
        fields.push(self.coal.to_string());
        fields.push(self.chalk_uses.to_string());
        fields.push(format!("{:.1}", self.sleep_debt));
        fields.push(if self.dog_active { "1" } else { "0" }.to_string());
        fields.push(if self.dog_fed { "1" } else { "0" }.to_string());
        fields.push(if self.dog_lost { "1" } else { "0" }.to_string());
        fields.push(self.uncoupled_wagons.to_string());
        let tns: Vec<String> = self.known_true_names.iter().map(|v| v.to_string()).collect();
        fields.push(if tns.is_empty() { "-".into() } else { tns.join(",") });
        let kr: Vec<String> = self.key_ring.iter().map(|k| format!("{}~{}~{}", enc(&k.name), k.tooth, k.bent as u8)).collect();
        fields.push(if kr.is_empty() { "-".into() } else { kr.join(";") });
        fields.push(self.boss_mod_idx.to_string());
        fields.push(self.companions_saved.to_string());
        fields.push(self.companions_lost.to_string());
        fields.join("|")
    }

    pub fn restore_run(&mut self, data: &str) -> bool {
        if data.is_empty() { return false; }
        let p: Vec<&str> = data.split('|').collect();
        if p.len() < 12 { return false; }
        if p[0] == "V7" || p[0] == "V6" {
            let is_v7 = p[0] == "V7";
            let g_i = |idx: usize, d: i32| p.get(idx).and_then(|s| s.parse().ok()).unwrap_or(d);
            let g_f = |idx: usize, d: f32| p.get(idx).and_then(|s| s.parse().ok()).unwrap_or(d);
            let g_b = |idx: usize| p.get(idx).map(|&s| s == "1").unwrap_or(false);
            self.scenario = g_i(1, 0).clamp(0, 4) as usize;
            self.wagon = g_i(2, 20).clamp(1, WAGONS);
            self.start_wagon = g_i(3, 20).clamp(1, WAGONS);
            self.comp = g_i(4, -1).clamp(-1, COMPS as i32 - 1);
            self.px = g_f(5, 500.0);
            self.facing = if g_i(6, 1) >= 0 { 1 } else { -1 };
            self.hp = g_f(7, 100.0).clamp(1.0, 100.0);
            self.sanity = g_f(8, 100.0).clamp(0.0, 100.0);
            self.stamina = g_f(9, 100.0).clamp(0.0, 100.0);
            self.battery = g_f(10, 85.0).clamp(0.0, 100.0);
            self.food = g_i(11, 1).max(0);
            self.med = g_i(12, 1).max(0);
            self.batteries = g_i(13, 1).max(0);
            self.bandages = g_i(14, 0).max(0);
            self.adrenaline = g_i(15, 0).max(0);
            self.sedative = g_i(16, 0).max(0);
            self.vamp_serum = g_i(17, 0).max(0);
            self.ammo = g_i(18, 0).max(0);
            self.keys = g_i(19, 0).max(0);
            self.weapon = p.get(20).map(|s| dec(s)).unwrap_or_default();
            self.weapon_dmg = g_i(21, 10).max(8);
            self.weapon_dur = g_i(22, 0).max(0);
            self.gun = g_b(23);
            self.coat = (g_i(24, 0).clamp(0, 2)) as usize;
            self.gloves = (g_i(25, 0).clamp(0, 2)) as usize;
            self.boots = (g_i(26, 0).clamp(0, 2)) as usize;
            self.tool = p.get(27).map(|s| dec(s)).unwrap_or_default();
            self.flashlight = g_b(28);
            self.hidden = g_b(29);
            self.hide_blend = if self.hidden { 1.0 } else { 0.0 };
            self.smoking = g_b(30);
            self.smoke_left_wagon = g_i(31, self.wagon);
            self.smoke_right_wagon = g_i(32, self.wagon);
            self.memories = g_i(33, 0).max(0);
            self.wagons_passed = g_i(34, 0).max(0);
            self.tickets_earned = g_i(35, 0).max(0);
            self.m_wagon = g_i(36, WAGONS);
            self.m_state = g_i(37, 0).clamp(0, 7) as u8;
            self.m_cooldown = g_f(38, 52.0).max(5.0);
            self.m_appearances = g_i(39, 0).max(0);
            self.weather = g_i(40, 0).clamp(0, 3) as u8;
            self.cold = g_f(41, 0.0).clamp(0.0, 100.0);
            self.hunger = g_f(42, 0.0).clamp(0.0, 100.0);
            self.bleeding = g_b(43);
            self.limp = g_b(44);
            self.hurt_hand = g_b(45);
            self.breath_reserve = g_f(46, 100.0).clamp(0.0, 100.0);
            self.cam_x = g_f(47, 0.0);
            self.helped_count = g_i(48, 0).max(0);
            self.stole_count = g_i(49, 0).max(0);
            self.hid_total_count = g_i(50, 0).max(0);
            self.screamer_count = g_i(51, 0).max(0);
            self.combats_won = g_i(52, 0).max(0);
            self.pass_trust = g_i(53, 0);
            self.pass_grudge = g_i(54, 0);
            self.boss_spawned = g_b(55);
            self.boss_dead = g_b(56);
            self.wagons.clear();
            if let Some(&ws) = p.get(57) {
                if ws != "-" && !ws.is_empty() {
                    let parts: Vec<&str> = ws.split('#').collect();
                    if let Some(&hdr) = parts.first() {
                        let hf: Vec<&str> = hdr.split(',').collect();
                        if hf.len() >= 6 {
                            let num = hf[0].parse().unwrap_or(self.wagon);
                            let mut w = Wagon::new(num);
                            w.theme = hf[1].parse().unwrap_or(0usize).min(content::CARRIAGE_THEMES.len() - 1);
                            w.layout = hf[2].parse().unwrap_or(0u8).min(3);
                            w.anomaly = hf[3].parse().unwrap_or(-1);
                            w.locked = hf[4] == "1";
                            w.unlocked = hf[5] == "1";
                            if let Some(&es) = parts.get(1) {
                                for it in es.split(':').filter(|s| !s.is_empty()) {
                                    let ef: Vec<&str> = it.split('~').collect();
                                    if ef.len() >= 8 {
                                        let mut e = Enemy::new(
                                            ef[0].parse().unwrap_or(-1),
                                            ef[1].parse().unwrap_or(500.0),
                                            ef[2].parse().unwrap_or(30.0),
                                            ef[4].parse().unwrap_or(55.0),
                                            ef[5].parse().unwrap_or(10.0),
                                        );
                                        e.max_hp = ef[3].parse().unwrap_or(e.hp);
                                        e.dead = ef[6] == "1";
                                        e.kind = ef[7].parse().unwrap_or(0);
                                        e.is_boss = e.kind == 4;
                                        w.enemies.push(e);
                                    }
                                }
                            }
                            if let Some(&ls) = parts.get(2) {
                                for it in ls.split(':').filter(|s| !s.is_empty()) {
                                    let lf: Vec<&str> = it.split('~').collect();
                                    if lf.len() >= 6 {
                                        let mut l = Loot::new(lf[0].parse().unwrap_or(0), lf[1].parse().unwrap_or(450.0), dec(lf[2]));
                                        l.taken = lf[3] == "1";
                                        l.dark_only = lf[4] == "1";
                                        l.spot = LootSpot::from_u8(lf[5].parse().unwrap_or(0));
                                        w.loot.push(l);
                                    }
                                }
                            }
                            self.wagons.insert(num, w);
                        }
                    }
                }
            }
            if self.cur().is_none() { self.gen_wagon(self.wagon); }
            self.px = self.px.clamp(self.min_px(), self.max_px());
            self.display_px = self.px;
            self.snap_camera();
            self.disp_hp = self.hp; self.ghost_hp = self.hp;
            self.disp_sanity = self.sanity; self.disp_battery = self.battery; self.disp_stamina = self.stamina;
            self.has_active_run = true;
            self.state = State::Menu;
            if is_v7 {
                self.ticket_holes = g_i(58, 0).clamp(0, 5) as u8;
                self.ticket_torn = g_b(59);
                self.ticket_forged = g_b(60);
                self.coal = g_i(61, 0).max(0);
                self.chalk_uses = g_i(62, 3).max(0);
                self.sleep_debt = g_f(63, 0.0).clamp(0.0, 100.0);
                self.dog_active = g_b(64);
                self.dog_fed = g_b(65);
                self.dog_lost = g_b(66);
                self.uncoupled_wagons = g_i(67, 0).max(0);
                self.known_true_names.clear();
                if let Some(&s) = p.get(68) {
                    if s != "-" && !s.is_empty() {
                        for tok in s.split(',') {
                            if let Ok(idx) = tok.parse::<usize>() { self.known_true_names.insert(idx); }
                        }
                    }
                }
                self.key_ring.clear();
                if let Some(&s) = p.get(69) {
                    if s != "-" && !s.is_empty() {
                        for tok in s.split(';') {
                            let kf: Vec<&str> = tok.split('~').collect();
                            if kf.len() >= 3 {
                                self.key_ring.push(KeyItem { name: dec(kf[0]), tooth: kf[1].parse().unwrap_or(0), bent: kf[2] == "1" });
                            }
                        }
                    }
                }
                if !self.key_ring.is_empty() { self.keys = self.key_ring.len() as i32; }
                self.boss_mod_idx = g_i(70, 0).clamp(0, (content::BOSS_MODIFIERS.len() - 1) as i32) as usize;
                self.companions_saved = g_i(71, 0).max(0);
                self.companions_lost = g_i(72, 0).max(0);
            }
            return true;
        }
        // Legacy Java save migration: V1|..V5|
        if matches!(p[0], "V1" | "V2" | "V3" | "V4" | "V5") && p.len() >= 18 {
            let g_i = |idx: usize, d: i32| p.get(idx).and_then(|s| s.parse().ok()).unwrap_or(d);
            let g_f = |idx: usize, d: f32| p.get(idx).and_then(|s| s.parse().ok()).unwrap_or(d);
            self.scenario = g_i(1, 0).clamp(0, 4) as usize;
            self.wagon = g_i(2, 20).clamp(1, WAGONS);
            self.start_wagon = g_i(3, 20).clamp(1, WAGONS);
            self.comp = g_i(4, -1).clamp(-1, COMPS as i32 - 1);
            let raw_px = g_f(5, 500.0);
            self.px = if p[0] == "V1" || p[0] == "V2" || p[0] == "V3" {
                if self.comp < 0 { raw_px * 2.6 } else { raw_px }
            } else {
                raw_px
            };
            self.facing = if g_i(6, 1) >= 0 { 1 } else { -1 };
            self.hp = g_f(7, 100.0).clamp(1.0, 100.0);
            self.sanity = g_f(8, 100.0).clamp(0.0, 100.0);
            self.stamina = g_f(9, 100.0).clamp(0.0, 100.0);
            self.battery = g_f(10, 85.0).clamp(0.0, 100.0);
            self.food = g_i(11, 1).max(0);
            self.med = g_i(12, 1).max(0);
            self.batteries = g_i(13, 1).max(0);
            self.ammo = g_i(14, 0).max(0);
            self.keys = g_i(15, 0).max(0);
            self.wagons.clear();
            self.gen_wagon(self.wagon);
            self.px = self.px.clamp(self.min_px(), self.max_px());
            self.display_px = self.px;
            self.snap_camera();
            self.disp_hp = self.hp; self.ghost_hp = self.hp;
            self.disp_sanity = self.sanity; self.disp_battery = self.battery; self.disp_stamina = self.stamina;
            self.has_active_run = true;
            self.state = State::Menu;
            return true;
        }
        false
    }
}

pub fn enc(s: &str) -> String {
    if s.is_empty() {
        return "-".to_string();
    }
    let mut out = String::with_capacity(s.len() * 2);
    for b in s.as_bytes() {
        use std::fmt::Write;
        let _ = write!(&mut out, "{:02x}", b);
    }
    out
}

pub fn dec(s: &str) -> String {
    if s == "-" || s.is_empty() {
        return String::new();
    }
    let bytes = s.as_bytes();
    if bytes.len() % 2 != 0 {
        return String::new();
    }
    let mut out = Vec::with_capacity(bytes.len() / 2);
    let mut i = 0;
    while i < bytes.len() {
        if let Ok(b) = u8::from_str_radix(&s[i..i + 2], 16) {
            out.push(b);
        } else {
            return String::new();
        }
        i += 2;
    }
    String::from_utf8(out).unwrap_or_default()
}
