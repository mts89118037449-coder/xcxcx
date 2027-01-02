//! Real-time procedural audio synthesizer (22050 Hz mono i16) for VAGON 0.
//! - Continuous dark horror musical ambient across ALL screens (4 crossfading layers:
//!   explore D-minor pad + 8-note motif, calm harmony, escalating approach tritone/sub dread,
//!   and combat ostinato).
//! - Authentic `tuk-chuk-chuk-chuk` rail cadence (`0.00 / 0.13 / 0.44 / 0.57` in 1.48s cycle).
//! - 88 distinct procedural SFX (including per-enemy voices, dog, radio, mirror, lockpick,
//!   chalk, suitcase, coupling wind/brake, living locomotive, shadow, true-name shatter) with
//!   subtle pitch micro-variation, mixed through `tanh`.

use std::f32::consts::TAU;

pub const SAMPLE_RATE: u32 = 22_050;

pub const ALL_SFX: [&str; 88] = [
    "step", "step_metal", "step_water", "step_snow", "door", "door_open", "door_locked",
    "door_slam", "door_slam_heavy", "lock", "barricade", "pickup", "eat", "med", "battery",
    "flash", "flash_draw", "flash_holster", "flash_blind", "ui", "ui_soft", "no", "scroll",
    "page_turn", "type_tick", "hit", "counter", "miss", "block", "dodge", "gun", "hurt",
    "windup", "death", "victory", "gasp", "breath_hold", "breath_panic", "heartbeat",
    "monster_warn", "monster_catch", "ticket_punch", "ticket_punch_wall", "bell_distant",
    "hum", "tea", "rest_sigh", "glass_break", "vats_lock", "vats_crit", "adrenaline", "shove",
    "light_entity", "suicide_bell", "screamer_stinger", "screamer_whisper", "scream_man",
    "scream_bride", "scream_girl", "scream_conductor", "scream_burnt_man",
    "scream_doll_musicbox", "static_burst", "howl_wolf",
    "voice_stalker", "voice_tank", "voice_swarm", "voice_mimic", "voice_thrower", "voice_boss",
    "dog_bark", "dog_growl", "dog_whine", "radio_static", "radio_chime", "mirror_chime",
    "lockpick_click", "key_snap", "chalk_scrape", "suitcase_tick", "suitcase_breath",
    "coupling_wind", "uncouple_clang", "brake_screech", "loco_breath", "loco_furnace",
    "loco_bargain", "truename_shatter",
];

struct Voice {
    kind: &'static str,
    pos: usize,
    len: usize,
    gain: f32,
    freq: f32,
    seed: u32,
}

pub struct SoundSynth {
    sample_idx: u64,
    noise_state: u32,
    pub muted: bool,
    pub music_vol: f32,
    pub sfx_vol: f32,
    pub in_game: bool,
    pub paused: bool,
    pub in_combat: bool,
    pub train_stopped: bool,
    pub in_comp: bool,
    pub in_smoking: bool,
    pub hidden: bool,
    pub sanity: f32,
    pub weather: u8,
    pub night_depth: f32,
    pub quiet_moment: bool,
    pub combat_pressure: f32,
    pub approach_intensity: f32,
    pub screamer_active: bool,
    pub silence_anomaly: bool,
    pub warn_hush: bool,
    pub theme_amb: u8,
    pub in_coupling: bool,
    pub in_locomotive: bool,
    // Smoothed crossfade weights
    w_explore: f32,
    w_calm: f32,
    w_approach: f32,
    w_combat: f32,
    phase_d: f32,
    phase_a: f32,
    phase_f: f32,
    phase_tritone: f32,
    phase_sub: f32,
    phase_motif: f32,
    lp_rail: f32,
    lp_wind: f32,
    voices: Vec<Voice>,
}

impl Default for SoundSynth {
    fn default() -> Self {
        Self::new()
    }
}

impl SoundSynth {
    pub fn new() -> Self {
        Self {
            sample_idx: 0,
            noise_state: 0x1357_9BDF,
            muted: false,
            music_vol: 0.7,
            sfx_vol: 0.9,
            in_game: false,
            paused: false,
            in_combat: false,
            train_stopped: false,
            in_comp: false,
            in_smoking: false,
            hidden: false,
            sanity: 100.0,
            weather: 0,
            night_depth: 0.0,
            quiet_moment: false,
            combat_pressure: 0.0,
            approach_intensity: 0.0,
            screamer_active: false,
            silence_anomaly: false,
            warn_hush: false,
            theme_amb: 0,
            in_coupling: false,
            in_locomotive: false,
            w_explore: 1.0,
            w_calm: 0.0,
            w_approach: 0.0,
            w_combat: 0.0,
            phase_d: 0.0,
            phase_a: 0.0,
            phase_f: 0.0,
            phase_tritone: 0.0,
            phase_sub: 0.0,
            phase_motif: 0.0,
            lp_rail: 0.0,
            lp_wind: 0.0,
            voices: Vec::with_capacity(24),
        }
    }

    #[inline]
    fn rand(&mut self) -> f32 {
        let mut x = self.noise_state;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        self.noise_state = x;
        ((x as i32) as f32) / (i32::MAX as f32)
    }

    pub fn play(&mut self, id: &str) {
        if id.is_empty() {
            return;
        }
        let sfx: &'static str = match ALL_SFX.iter().find(|&&k| k == id) {
            Some(&s) => s,
            None => match id {
                "rattle_prisoner_chains" => "door_locked",
                "gasp_self_corpse" => "gasp",
                "horn_machinist" => "monster_warn",
                "key" => "lock",
                _ => "ui_soft",
            },
        };
        let (dur_s, gain, freq) = match sfx {
            "step" | "step_snow" => (0.11, 0.24, 95.0),
            "step_metal" => (0.13, 0.28, 220.0),
            "step_water" => (0.17, 0.25, 340.0),
            "door" | "door_open" => (0.42, 0.34, 130.0),
            "door_locked" => (0.28, 0.35, 165.0),
            "door_slam" | "door_slam_heavy" => (0.36, 0.56, 72.0),
            "lock" => (0.16, 0.30, 520.0),
            "barricade" => (0.34, 0.38, 110.0),
            "pickup" => (0.22, 0.30, 587.0),
            "eat" => (0.26, 0.26, 260.0),
            "med" => (0.32, 0.28, 440.0),
            "battery" => (0.28, 0.30, 620.0),
            "flash" => (0.09, 0.28, 980.0),
            "flash_draw" => (0.22, 0.24, 340.0),
            "flash_holster" => (0.20, 0.22, 240.0),
            "flash_blind" => (0.44, 0.42, 1380.0),
            "ui" => (0.07, 0.24, 480.0),
            "ui_soft" => (0.06, 0.19, 390.0),
            "no" => (0.18, 0.28, 155.0),
            "scroll" | "page_turn" => (0.24, 0.24, 420.0),
            "type_tick" => (0.035, 0.12, 740.0),
            "hit" => (0.20, 0.50, 140.0),
            "counter" | "vats_crit" => (0.38, 0.56, 320.0),
            "vats_lock" => (0.09, 0.26, 880.0),
            "miss" => (0.18, 0.24, 360.0),
            "block" => (0.22, 0.36, 210.0),
            "dodge" => (0.24, 0.26, 280.0),
            "gun" => (0.42, 0.72, 115.0),
            "hurt" => (0.30, 0.50, 105.0),
            "windup" => (0.34, 0.32, 185.0),
            "death" => (1.35, 0.52, 68.0),
            "victory" => (1.20, 0.42, 293.66),
            "gasp" | "breath_panic" => (0.42, 0.44, 480.0),
            "breath_hold" => (0.26, 0.22, 160.0),
            "heartbeat" => (0.28, 0.40, 56.0),
            "monster_warn" => (0.95, 0.42, 78.0),
            "monster_catch" => (0.78, 0.62, 66.0),
            "ticket_punch" | "ticket_punch_wall" => (0.19, 0.48, 820.0),
            "bell_distant" => (1.10, 0.26, 520.0),
            "hum" => (1.15, 0.16, 196.0),
            "tea" => (0.35, 0.22, 460.0),
            "rest_sigh" => (0.65, 0.24, 220.0),
            "glass_break" => (0.42, 0.52, 1800.0),
            "adrenaline" => (0.48, 0.38, 280.0),
            "shove" => (0.24, 0.42, 120.0),
            "light_entity" => (0.52, 0.42, 1120.0),
            "suicide_bell" => (1.80, 0.48, 196.0),
            "screamer_stinger" => (0.85, 0.64, 587.0),
            "screamer_whisper" => (0.78, 0.42, 920.0),
            "scream_man" => (0.68, 0.58, 310.0),
            "scream_bride" => (0.76, 0.56, 740.0),
            "scream_girl" => (0.72, 0.52, 980.0),
            "scream_conductor" => (0.88, 0.60, 125.0),
            "scream_burnt_man" => (0.74, 0.56, 210.0),
            "scream_doll_musicbox" => (0.85, 0.44, 1046.0),
            "static_burst" => (0.42, 0.48, 2200.0),
            "howl_wolf" => (1.10, 0.40, 390.0),
            "voice_stalker" => (0.48, 0.36, 132.0),
            "voice_tank" => (0.62, 0.48, 74.0),
            "voice_swarm" => (0.40, 0.34, 620.0),
            "voice_mimic" => (0.56, 0.38, 286.0),
            "voice_thrower" => (0.34, 0.36, 390.0),
            "voice_boss" => (0.92, 0.56, 62.0),
            "dog_bark" => (0.24, 0.38, 340.0),
            "dog_growl" => (0.52, 0.34, 92.0),
            "dog_whine" => (0.45, 0.24, 690.0),
            "radio_static" => (0.55, 0.26, 1800.0),
            "radio_chime" => (0.58, 0.28, 523.25),
            "mirror_chime" => (0.62, 0.30, 880.0),
            "lockpick_click" => (0.09, 0.30, 1240.0),
            "key_snap" => (0.22, 0.44, 980.0),
            "chalk_scrape" => (0.24, 0.22, 1650.0),
            "suitcase_tick" => (0.08, 0.28, 1120.0),
            "suitcase_breath" => (0.58, 0.28, 180.0),
            "coupling_wind" => (0.85, 0.34, 240.0),
            "uncouple_clang" => (0.72, 0.62, 148.0),
            "brake_screech" => (0.95, 0.52, 1480.0),
            "loco_breath" => (0.88, 0.44, 64.0),
            "loco_furnace" => (0.66, 0.48, 112.0),
            "loco_bargain" => (0.78, 0.36, 220.0),
            "truename_shatter" => (0.75, 0.56, 784.0),
            _ => (0.14, 0.22, 320.0),
        };
        let len = (dur_s * SAMPLE_RATE as f32) as usize;
        if self.voices.len() >= 20 {
            self.voices.remove(0);
        }
        // Subtle +-5% deterministic pitch variation so repeated footsteps/hits feel alive
        let pitch_j = 0.95 + ((self.rand() * 0.5 + 0.5) * 0.10);
        self.voices.push(Voice {
            kind: sfx,
            pos: 0,
            len: len.max(64),
            gain,
            freq: freq * pitch_j,
            seed: self.noise_state.wrapping_add(17),
        });
    }

    pub fn fill_pcm_i16(&mut self, out: &mut [i16]) {
        if self.muted {
            out.fill(0);
            return;
        }
        let sr = SAMPLE_RATE as f32;
        let inv_sr = 1.0 / sr;
        let duck = if self.paused { 0.40 } else { 1.0 };

        // Music layer targets
        let t_combat = if self.in_combat { 1.0 } else { 0.0 };
        let t_approach = if !self.in_combat { self.approach_intensity } else { 0.25 };
        let t_calm = if self.in_smoking || self.quiet_moment || !self.in_game {
            0.75
        } else {
            0.0
        };
        let t_explore = (1.0 - t_combat * 0.7 - t_approach * 0.55).clamp(0.18, 1.0);
        let smooth = 0.00025;

        // D-minor eerie motif notes (Hz)
        const MOTIF: [f32; 8] = [293.66, 349.23, 329.63, 277.18, 293.66, 233.08, 220.0, 207.65];

        for s in out.iter_mut() {
            let t = self.sample_idx as f32 * inv_sr;
            self.sample_idx = self.sample_idx.wrapping_add(1);

            self.w_explore += (t_explore - self.w_explore) * smooth;
            self.w_calm += (t_calm - self.w_calm) * smooth;
            self.w_approach += (t_approach - self.w_approach) * smooth;
            self.w_combat += (t_combat - self.w_combat) * smooth;

            // --- Continuous dark horror musical ambient ---
            let detune = 1.0 + 0.0025 * (t * 0.37).sin();
            self.phase_d = (self.phase_d + 73.42 * detune * inv_sr) % 1.0; // D2
            self.phase_a = (self.phase_a + 110.0 * inv_sr) % 1.0; // A2
            self.phase_f = (self.phase_f + 174.61 * inv_sr) % 1.0; // F3
            self.phase_tritone = (self.phase_tritone + 103.83 * inv_sr) % 1.0; // G#2 dread tritone
            self.phase_sub = (self.phase_sub + 41.2 * inv_sr) % 1.0; // E1 sub rumble

            let breath_lfo = 0.72 + 0.28 * (t * 0.21).sin();
            let explore_pad = ((self.phase_d * TAU).sin() * 0.42
                + (self.phase_a * TAU).sin() * 0.26
                + (self.phase_f * TAU).sin() * 0.14)
                * breath_lfo;

            // Slow 8-note music box / bowed motif every 2.2s
            let note_idx = ((t / 2.2) as usize) % MOTIF.len();
            let note_t = t % 2.2;
            let motif_env = (1.0 - (-note_t * 14.0).exp()) * (-note_t * 1.4).exp();
            self.phase_motif = (self.phase_motif + MOTIF[note_idx] * inv_sr) % 1.0;
            let motif_sig = ((self.phase_motif * TAU).sin()
                + 0.25 * (self.phase_motif * TAU * 2.0).sin())
                * motif_env
                * 0.18;

            // Calm major-ish harmonic shimmer for smoking room / menu / quiet moments
            let calm_pad = ((self.phase_d * TAU * 2.0).sin() * 0.22
                + (self.phase_f * TAU * 1.5).sin() * 0.14)
                * (0.65 + 0.35 * (t * 0.18).sin());

            // Escalating approach dread (tritone pulse + heartbeat sub)
            let app_rate = 1.6 + self.approach_intensity * 3.8;
            let app_pulse = 0.45 + 0.55 * (t * TAU * app_rate).sin().max(0.0);
            let approach_sig = ((self.phase_tritone * TAU).sin() * 0.42
                + (self.phase_sub * TAU).sin() * 0.48)
                * app_pulse;

            // Turn-based combat ostinato (driving low pulse + dissonant string accent)
            let beat_t = t % 0.42;
            let ost_env = (-beat_t * 11.0).exp();
            let ost_step = ((t / 0.42) as usize) % 4;
            let ost_freq = match ost_step {
                0 => 73.42,
                1 => 73.42,
                2 => 87.31,
                _ => 77.78,
            };
            let combat_sig = ((t * TAU * ost_freq).sin() * 0.55
                + (t * TAU * ost_freq * 2.0).sin() * 0.20)
                * (0.45 + 0.55 * ost_env)
                * (0.75 + 0.25 * self.combat_pressure);

            let mut music = explore_pad * self.w_explore * 0.48
                + motif_sig * self.w_explore
                + calm_pad * self.w_calm * 0.45
                + approach_sig * self.w_approach * (0.28 + 0.45 * self.approach_intensity)
                + combat_sig * self.w_combat * 0.58;
            if self.screamer_active {
                music *= 0.25;
            }
            // Per-theme ambient music flavor (Silence Wagon drops to near-zero sub-whisper; Chapel softens; Locomotive breathes)
            let theme_mul = if self.silence_anomaly {
                0.08
            } else if self.in_coupling {
                0.45
            } else if self.in_locomotive {
                1.18
            } else if self.theme_amb == 10 {
                0.78
            } else {
                1.0
            };
            let overtone = match self.theme_amb {
                1 | 13 => (self.phase_f * TAU * 3.0).sin() * 0.06,          // icy crystalline
                10 => (self.phase_d * TAU * 3.0).sin() * 0.12,              // chapel organ fifth
                19 => (self.phase_sub * TAU * 1.5).sin() * 0.16,            // boiler rumble
                23 => (self.phase_motif * TAU * 0.5).sin() * 0.14,          // dream warble
                _ => 0.0,
            };
            music = (music + overtone * self.w_explore) * self.music_vol * 0.44 * duck * theme_mul;

            // --- Authentic rail clack: tuk-chuk-chuk-chuk (0.00 / 0.13 / 0.44 / 0.57 in 1.48s) ---
            let mut train = 0.0f32;
            if !self.train_stopped && !self.silence_anomaly {
                let n = self.rand();
                let cyc = t % 1.48;
                let mut clack = 0.0f32;
                for &off in &[0.00f32, 0.13, 0.44, 0.57] {
                    let dt = cyc - off;
                    if (0.0..0.065).contains(&dt) {
                        let env = (-dt * 62.0).exp();
                        clack += env * (0.65 * (dt * TAU * 86.0).sin() + 0.35 * n);
                    }
                }
                self.lp_rail += 0.14 * (n - self.lp_rail);
                let rumble = self.lp_rail * (0.14 + 0.06 * self.night_depth + if self.in_locomotive { 0.16 } else { 0.0 });
                let wind_gain = if self.in_coupling {
                    0.38
                } else if self.weather == 2 {
                    0.11
                } else if self.weather == 1 {
                    0.09
                } else {
                    0.06
                };
                self.lp_wind += (if self.weather == 1 || self.in_coupling { 0.24 } else { 0.06 }) * (n - self.lp_wind);
                let hush = if self.warn_hush { 0.32 } else { 1.0 };
                let comp_muffle = if self.in_comp { 0.72 } else { 1.0 };
                train = (clack * 0.22 + rumble + self.lp_wind * wind_gain)
                    * hush
                    * comp_muffle
                    * self.sfx_vol
                    * duck;
            }

            // --- Active SFX voices ---
            let mut v_sum = 0.0f32;
            let mut i = 0;
            while i < self.voices.len() {
                let done = {
                    let v = &mut self.voices[i];
                    let vt = v.pos as f32 * inv_sr;
                    let prog = v.pos as f32 / v.len as f32;
                    let env = (1.0 - prog).max(0.0);
                    v.seed = v.seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                    let vn = ((v.seed as i32) as f32) / (i32::MAX as f32);
                    let sample = match v.kind {
                        "step" | "step_snow" | "step_water" => vn * (-vt * 28.0).exp() * 0.65 + (vt * TAU * v.freq).sin() * (-vt * 38.0).exp() * 0.35,
                        "step_metal" => (vt * TAU * v.freq).sin() * (-vt * 24.0).exp() + 0.4 * vn * (-vt * 30.0).exp(),
                        "door" | "door_open" => (vt * TAU * (v.freq + prog * 42.0)).sin() * env * 0.45 + vn * env * 0.25,
                        "door_slam" | "door_slam_heavy" | "barricade" => (vt * TAU * v.freq * (1.0 - prog * 0.4)).sin() * (-vt * 16.0).exp() + vn * (-vt * 24.0).exp() * 0.55,
                        "gun" => vn * (-vt * 18.0).exp() * 0.85 + (vt * TAU * 85.0 * (1.0 - prog * 0.6)).sin() * (-vt * 14.0).exp() * 0.7,
                        "glass_break" => vn * (-vt * 12.0).exp() * 0.6 + (vt * TAU * (1400.0 + (vn * 900.0))).sin() * (-vt * 14.0).exp() * 0.45,
                        "pickup" | "victory" => ((vt * TAU * v.freq).sin() + 0.5 * (vt * TAU * v.freq * 1.25).sin()) * env * (1.0 - (-vt * 45.0).exp()),
                        "ticket_punch" | "ticket_punch_wall" => (vt * TAU * v.freq * (1.0 - prog * 0.5)).sin() * (-vt * 35.0).exp() + vn * (-vt * 48.0).exp() * 0.65,
                        "heartbeat" => {
                            let b1 = (-vt * 30.0).exp() * (vt * TAU * 56.0).sin();
                            let b2 = if vt > 0.13 { (-(vt - 0.13) * 34.0).exp() * ((vt - 0.13) * TAU * 48.0).sin() * 0.75 } else { 0.0 };
                            b1 + b2
                        }
                        "bell_distant" | "suicide_bell" => ((vt * TAU * v.freq).sin() + 0.55 * (vt * TAU * v.freq * 2.756).sin() + 0.28 * (vt * TAU * v.freq * 5.4).sin()) * (-vt * 2.1).exp(),
                        "screamer_stinger" | "scream_bride" | "scream_girl" | "scream_man" | "scream_burnt_man" | "scream_conductor" => {
                            let f1 = v.freq * (1.0 + 0.18 * (vt * 38.0).sin() - prog * 0.22);
                            let f2 = f1 * 1.414;
                            ((vt * TAU * f1).sin() * 0.55 + (vt * TAU * f2).sin() * 0.40 + vn * 0.35) * (1.0 - (-vt * 120.0).exp()) * env.powf(0.65)
                        }
                        "screamer_whisper" | "gasp" | "breath_panic" | "static_burst" => vn * (0.4 + 0.6 * (vt * 22.0).sin().abs()) * env,
                        "light_entity" => ((vt * TAU * (v.freq - prog * 540.0)).sin() * 0.5 + vn * 0.35) * env,
                        "dog_bark" => ((vt * TAU * (v.freq - prog * 140.0)).sin() * 0.7 + vn * 0.35) * (-vt * 14.0).exp(),
                        "dog_growl" | "voice_tank" | "voice_boss" | "loco_breath" | "loco_furnace" => {
                            let modf = v.freq * (1.0 + 0.12 * (vt * 28.0).sin());
                            ((vt * TAU * modf).sin() * 0.65 + (vt * TAU * modf * 0.5).sin() * 0.35 + vn * 0.28) * env
                        }
                        "brake_screech" => ((vt * TAU * (v.freq + 140.0 * (vt * 9.0).sin())).sin() * 0.55 + vn * 0.45) * env,
                        "uncouple_clang" | "truename_shatter" | "mirror_chime" | "radio_chime" => {
                            ((vt * TAU * v.freq).sin() * 0.5 + (vt * TAU * v.freq * 2.41).sin() * 0.3 + vn * 0.2) * (-vt * 4.2).exp()
                        }
                        "radio_static" | "coupling_wind" | "chalk_scrape" | "suitcase_breath" => {
                            vn * (0.45 + 0.55 * (vt * 14.0).sin().abs()) * env
                        }
                        "lockpick_click" | "key_snap" | "suitcase_tick" => {
                            ((vt * TAU * v.freq).sin() * 0.6 + vn * 0.4) * (-vt * 52.0).exp()
                        }
                        _ => (vt * TAU * (v.freq * (1.0 - prog * 0.18))).sin() * env * (1.0 - (-vt * 80.0).exp()),
                    };
                    v_sum += sample * v.gain;
                    v.pos += 1;
                    v.pos >= v.len
                };
                if done {
                    self.voices.swap_remove(i);
                } else {
                    i += 1;
                }
            }

            let mix = music + train + v_sum * self.sfx_vol * duck;
            let limited = (mix * 1.05).tanh();
            *s = (limited * 32767.0).clamp(-32768.0, 32767.0) as i16;
        }
    }
}
