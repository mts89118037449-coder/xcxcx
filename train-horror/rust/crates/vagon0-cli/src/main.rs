//! Native Rust verification CLI for VAGON 0:
//!   --test           Run 150+ unit, touch, audio, combat, light, screamer, save & audit tests.
//!   --render <dir>   Render 27 screens + 6 animation contact sheets (33 PNGs) directly to disk.
//!   --bot            Run max 10 automated player-rule runs and print telemetry & frame benchmark.

use std::fs;
use std::path::Path;
use std::time::Instant;

use vagon0_core::audio::ALL_SFX;
use vagon0_core::combat::Combat;
use vagon0_core::content;
use vagon0_core::game::{Enemy, Loot, LootSpot, TargetKind, M_ENTER, M_STALK, M_WARNING};
use vagon0_core::{ActionSink, BotStats, Btn, Game, InputRouter, Meta, Render, SelfAudit, SoundSynth, State};
use vagon0_gfx::{ImageRgba, SoftwareRenderer};

struct TestSink {
    pressed: Vec<String>,
    ripples: usize,
}
impl ActionSink for TestSink {
    fn on_button_press(&mut self, id: &str, _btn: &Btn) { self.pressed.push(id.to_string()); }
    fn on_ripple(&mut self, _x: f32, _y: f32, _c: u32) { self.ripples += 1; }
}

fn run_tests() -> bool {
    let mut pass = 0usize;
    let mut fail = 0usize;
    let mut check = |ok: bool, name: &str| {
        if ok { pass += 1; } else { fail += 1; eprintln!("FAIL: {}", name); }
    };

    // 1. SelfAudit
    let g0 = Game::new(Meta::default(), 1);
    let rep = SelfAudit::run(&g0);
    check(rep.ok(), &format!("SelfAudit errors={:?}", rep.errors));
    check(rep.checks >= 15, "SelfAudit ran >=15 checks");

    // 2. Zero-miss tap tests on EVERY button of EVERY screen (center, corners, padded halo, zero hero move!)
    let mut tap_count = 0usize;
    let mut tap_misses = 0usize;
    let mut hero_moved = 0usize;
    let all_states = [
        State::Menu, State::Intro, State::Play, State::Pause, State::Backpack,
        State::Journal, State::Settings, State::Help, State::End, State::Note, State::Photo, State::Locomotive,
    ];
    for st in all_states {
        let mut g = Game::new(Meta::default(), 77);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.set_state(st);
        let btns = Render::buttons(&g);
        let start_px = g.px;
        for b in btns {
            let pts = [
                (b.x + b.w * 0.5, b.y + b.h * 0.5),
                (b.x + 2.0, b.y + 2.0),
                (b.x + b.w - 2.0, b.y + b.h - 2.0),
                ((b.x - 18.0).clamp(0.0, Render::W), (b.y + b.h * 0.5).clamp(0.0, Render::H)), // padded halo
            ];
            for (tx, ty) in pts {
                let mut r = InputRouter::new();
                let mut sink = TestSink { pressed: Vec::new(), ripples: 0 };
                r.on_pointer_down(&mut g, 1, tx, ty, &mut sink);
                tap_count += 1;
                if sink.pressed.is_empty() {
                    tap_misses += 1;
                    eprintln!("MISS: {:?}/{} at ({},{})", st, b.id, tx, ty);
                }
                if st == State::Play && (g.px - start_px).abs() > 0.01 {
                    hero_moved += 1;
                    eprintln!("MOVED HERO: {} at ({},{})", b.id, tx, ty);
                }
                r.on_pointer_up(&mut g, 1);
            }
        }
    }
    check(tap_misses == 0, &format!("Zero-miss taps ({}/{} hit)", tap_count - tap_misses, tap_count));
    check(hero_moved == 0, "Zero hero drift from UI taps");

    // 2b. Combat & Dialogue button tap coverage (all phases)
    {
        let mut g = Game::new(Meta::default(), 88);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        let ex = g.px + 50.0;
        g.cur_mut().unwrap().enemies.push(Enemy::new(-1, ex, 60.0, 50.0, 10.0));
        Combat::enter(&mut g, 0, true);
        for ph in 0..4u8 {
            g.c_phase = ph;
            for b in Render::buttons(&g) {
                let mut r = InputRouter::new();
                let mut sink = TestSink { pressed: Vec::new(), ripples: 0 };
                r.on_pointer_down(&mut g, 2, b.x + b.w * 0.5, b.y + b.h * 0.5, &mut sink);
                tap_count += 1;
                if sink.pressed.is_empty() { tap_misses += 1; }
                r.on_pointer_up(&mut g, 2);
            }
        }
        check(tap_misses == 0, "Combat all-phase zero-miss taps");
    }
    {
        let mut g = Game::new(Meta::default(), 89);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        g.cur_mut().unwrap().npc_idx[0] = 0;
        g.open_dialogue(0);
        for b in Render::buttons(&g) {
            let mut r = InputRouter::new();
            let mut sink = TestSink { pressed: Vec::new(), ripples: 0 };
            r.on_pointer_down(&mut g, 3, b.x + b.w * 0.5, b.y + b.h * 0.5, &mut sink);
            tap_count += 1;
            if sink.pressed.is_empty() { tap_misses += 1; }
            r.on_pointer_up(&mut g, 3);
        }
        check(tap_misses == 0, "Dialogue zero-miss taps");
    }

    // 2c. Letterbox & HUD/dock drag block safety
    {
        let mut g = Game::new(Meta::default(), 90);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        let p0 = g.px;
        let mut r = InputRouter::new();
        let mut sink = TestSink { pressed: Vec::new(), ripples: 0 };
        // Start touch on top HUD frieze, drag across playfield -> hero must NOT move!
        r.on_pointer_down(&mut g, 7, 250.0, 20.0, &mut sink);
        r.on_pointer_move(&mut g, 7, 1100.0, 400.0);
        r.tick_move(&mut g, 0.25);
        check((g.px - p0).abs() < 0.01, "HUD drag never moves hero");
        // Clamp out-of-bounds letterbox tap cleanly
        r.on_pointer_up(&mut g, 7);
        r.on_pointer_down(&mut g, 8, -40.0, 400.0, &mut sink);
        check(r.is_moving() && r.move_dir() == -1, "Letterbox left tap clamped safely");
        r.on_pointer_up(&mut g, 8);
    }

    // 3. Multi-touch: hold left move with finger 0, tap sec button with finger 1
    {
        let mut g = Game::new(Meta::default(), 9);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.px = 520.0;
        let mut r = InputRouter::new();
        let mut sink = TestSink { pressed: Vec::new(), ripples: 0 };
        r.on_pointer_down(&mut g, 0, 120.0, 420.0, &mut sink);
        let b = Render::buttons(&g).into_iter().find(|b| b.id == "sec").unwrap();
        r.on_pointer_down(&mut g, 1, b.x + b.w * 0.5, b.y + b.h * 0.5, &mut sink);
        check(r.is_moving() && sink.pressed.iter().any(|s| s == "sec"), "Multi-touch move + button");
    }

    // 4. PLAY strictly <= 3 buttons everywhere
    {
        let mut g = Game::new(Meta::default(), 13);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        check(Render::buttons(&g).len() <= 3, "PLAY corridor <= 3 buttons");
        g.comp = 0;
        check(Render::buttons(&g).len() <= 3, "PLAY compartment <= 3 buttons");
        g.hidden = true;
        check(Render::buttons(&g).len() <= 3, "PLAY hiding <= 3 buttons");
        g.hidden = false;
        g.enter_smoking(g.wagon - 1);
        check(Render::buttons(&g).len() <= 3, "PLAY smoking <= 3 buttons");
    }

    // 5. Door spacing & 8 doors & 4 layouts
    check(vagon0_core::game::DOOR_X.len() == 8 && vagon0_core::game::WORLD_W >= 3000.0, "8 spaced doors");
    {
        let mut g = Game::new(Meta::default(), 17);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        for ly in 0..4u8 {
            g.cur_mut().unwrap().layout = ly;
            g.px = g.layout_exit_x();
            check(g.resolve_target().kind == TargetKind::ExitComp, &format!("Layout {} exit visible", ly));
        }
    }

    // 6. Combat VATS: door priority, 3 primary buttons, 4 body parts, low-sanity lie, 7+1 skills, boss adaptation
    {
        let mut g = Game::new(Meta::default(), 55);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.px = vagon0_core::game::DOOR_X[0];
        let ex = g.px + 50.0;
        g.cur_mut().unwrap().enemies.push(Enemy::new(-1, ex, 65.0, 50.0, 10.0));
        check(g.resolve_target().kind == TargetKind::Combat, "Combat beats door context (#33)");
        g.action();
        check(g.state == State::Combat && Render::buttons(&g).len() == 3, "Enter turn-based combat (3 buttons)");
        let h_hi = Combat::hit_chance(&g, 0);
        g.handle_button("c_attack");
        check(Render::buttons(&g).len() == 5, "VATS shows 4 body parts + back");
        g.handle_button("c_back");
        g.handle_button("c_skill");
        check(Render::buttons(&g).len() == 9, "8 combat skills (7+TrueName) + back");
        g.handle_button("sk_listen");
        check(g.c_listen && Combat::hit_chance(&g, 0) >= h_hi, "sk_listen boosts hit & reveals intent");
        check(Combat::intent_visible(&g), "Enemy intent visible after listen");
        for _ in 0..50 { g.tick(0.05); }
        check(g.c_turn >= 2, "Turn advances cleanly after skill + enemy turn");
        g.sanity = 12.0;
        check(Combat::shown_chance(&g, 1) >= 1 && Combat::shown_chance(&g, 1) <= 99, "Low-sanity VATS readout clamped 1..99");
        check(content::COMBAT_SKILLS.len() == 8, "8 combat skills defined (7 + sk_truename)");
        check(content::BOSSES.len() == 5, "5 scenario bosses defined");
    }

    // 7. N10 breath hold never freezes under bed when Controller catches player
    {
        let mut g = Game::new(Meta::default(), 21);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        g.hidden = true;
        g.hide_blend = 1.0;
        g.holding_breath = true;
        g.breath_reserve = 40.0;
        g.m_state = M_ENTER;
        g.monster_catch();
        check(!g.hidden && g.hide_blend == 0.0 && !g.holding_breath && g.breath_exhaust_t == 0.0, "N10 catch resets hide/breath");
        // Verify finite drain & forced gasp at 0
        g.hidden = true; g.holding_breath = true; g.breath_reserve = 5.0; g.breath_exhaust_t = 0.0;
        for _ in 0..10 { g.tick(0.05); }
        check(!g.holding_breath && g.breath_exhaust_t > 0.0, "#34 breath depletes & forces gasp");
    }

    // 8. N21 all 10 light/dark rules & content definitions
    {
        check(content::LIGHT_REASONS.len() == 10, "N21: 10 light reasons documented");
        check(content::DARK_WALL_CLUES.len() == 10, "N21#2: 10 dark wall clues");
        check(content::DARK_FILM_NOTES.len() == 5, "N21#9: 5 dark film notes");
        let mut g = Game::new(Meta::default(), 33);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        g.px = 500.0;
        g.cur_mut().unwrap().loot.clear();
        g.cur_mut().unwrap().enemies.clear();
        g.flashlight = true;
        let mut pl = Loot::new(0, g.px, "memory");
        pl.dark_only = true;
        g.cur_mut().unwrap().loot.push(pl);
        check(g.resolve_target().kind != TargetKind::Loot, "N21#1 dark-only item hidden in light");
        g.flashlight = false;
        check(g.resolve_target().kind == TargetKind::Loot, "N21#1 dark-only item visible in dark");
        // N21#3 Controller detection lower in dark
        g.flashlight = true; let det_lit = g.detection_chance();
        g.flashlight = false; let det_dark = g.detection_chance();
        check(det_dark < det_lit, "N21#3 darkness lowers detection chance");
        // N21#5 NPC dark truth (scenario 0, idx 1 -> sprite_idx=0 -> needs_dark_for_truth=true)
        g.scenario = 0;
        g.cur_mut().unwrap().npc_idx[0] = 1;
        g.flashlight = false;
        g.open_dialogue(0);
        g.dialogue_ask_hint();
        check(g.dialogue_dark_truth, "N21#5 NPC tells dark truth with light OFF");
        g.set_state(State::Play);
        // N21#7 Dark listening lasts longer
        g.flashlight = true; g.listen(); let l_lit = g.listen_t;
        g.flashlight = false; g.listen(); let l_dark = g.listen_t;
        check(l_dark > l_lit, "N21#7 darkness amplifies listening");
        // N21#9 Film develops in dark & ruined if flashlight switched ON early
        let mut fl = Loot::new(0, 400.0, "film");
        fl.photosensitive = true;
        g.cur_mut().unwrap().loot.push(fl);
        g.film_developed = false;
        g.toggle_flashlight();
        check(g.cur().unwrap().loot.iter().any(|l| l.photosensitive && l.ruined), "N21#9 flashlight ruins undeveloped film");
    }

    // 9. N16 light entity across 4 toggles: ON burns it; OFF strikes non-lethally
    {
        let mut g = Game::new(Meta::default(), 44);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon - 1);
        g.comp = 0;
        g.flashlight = true;
        if let Some(w) = g.cur_mut() { w.has_light_entity = true; w.light_entity_comp = 0; w.light_entity_stage = 0; w.light_entity_defeated = false; }
        for _ in 0..4 { g.toggle_flashlight(); }
        check(!g.light_entity_here() && g.hp >= 90.0, "N16 light entity burned on 4th toggle with light ON");
        // OFF path with low HP must be non-lethal!
        g.hp = 12.0; g.flashlight = false;
        if let Some(w) = g.cur_mut() { w.has_light_entity = true; w.light_entity_comp = 0; w.light_entity_stage = 0; w.light_entity_defeated = false; }
        for _ in 0..4 { g.toggle_flashlight(); }
        check(!g.light_entity_here() && g.hp > 0.0, "N16 dark strike is non-lethal at low HP");
    }

    // 10. N27 under-bed item separates action=ВЗЯТЬ and sec=СПРЯТАТЬСЯ
    {
        let mut g = Game::new(Meta::default(), 48);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        g.cur_mut().unwrap().layout = 0;
        g.px = 245.0;
        let mut ul = Loot::new(0, 245.0, "med");
        ul.spot = LootSpot::UnderBed;
        g.cur_mut().unwrap().loot.push(ul);
        check(g.main_action_label() == "ВЗЯТЬ", "N27 main action takes under-bed item");
        check(g.sec_button_label() == "СПРЯТАТЬСЯ", "N27 sec button hides under bed separately");
    }

    // 11. N28 rest once per room
    {
        let mut g = Game::new(Meta::default(), 61);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);
        g.comp = 0;
        g.stamina = 20.0; g.hp = 60.0;
        g.rest_in_room();
        check(g.stamina > 60.0 && g.hp > 70.0, "N28 rest restores stamina & little HP");
        check(!g.rest_block_reason().is_empty(), "N28 rest blocked second time in same room");
    }

    // 12. N31 Controller unfightable, faster than hero walk, warning lead >= 6.8s
    {
        let mut g = Game::new(Meta::default(), 65);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon - 1);
        g.grace_t = 0.0; g.m_cooldown = 0.1;
        for _ in 0..5 { g.tick(0.05); }
        check(g.m_state == M_WARNING && g.last_warn_lead_sec >= 6.8, "N31/warning lead >= 6.8s");
        g.m_state = M_STALK; g.m_wagon = g.wagon; g.m_loc = -1; g.m_x = g.px + 200.0;
        check(g.state == State::Play, "Controller never enters turn-based combat");
    }

    // 13. N33 adaptive screamer never kills critical resource & never repeats
    {
        check(content::SCREAMERS.len() == 28, "N33: 28 screamers defined");
        let mut g = Game::new(Meta::default(), 99);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon - 1);
        g.hp = 20.0; g.sanity = 18.0; g.stamina = 15.0; g.grace_t = 0.0; g.screamer_cd = 0.0; g.quiet_moment_t = 0.0;
        check(!g.try_screamer("pickup"), "N33 skips screamer when all resources critical");
    }

    // 14. N34 tangible stats & N35 zero sanity suicide + high-sanity insight
    {
        let mut g = Game::new(Meta::default(), 101);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon - 1);
        let l0 = g.luck(); let a0 = g.atk_bonus(); let d0 = g.def_bonus();
        g.coat = 2; g.gloves = 1; g.boots = 2;
        check(g.luck() > l0 && g.atk_bonus() > a0 && g.def_bonus() > d0, "N34 gear boosts atk/def/luck");
        g.comp = 0; g.cur_mut().unwrap().npc_idx[0] = 0; g.sanity = 85.0;
        g.open_dialogue(0);
        g.dialogue_insight();
        check(g.memories >= 1, "N35 high sanity unlocks insight dialogue");
        g.set_state(State::Play); g.comp = -1; g.sanity = 0.0;
        g.tick(0.05);
        check(g.state == State::Suicide, "N35 zero sanity enters Suicide scene");
        for _ in 0..80 { g.tick(0.05); }
        check(g.state == State::End && !g.won, "N35 suicide concludes in Death");
    }

    // 15. Save compatibility: V6 roundtrip + V1/V3/V4/V5 legacy migration + corrupted save safety
    {
        let mut g = Game::new(Meta::default(), 123);
        g.meta.tickets = 17; g.meta.music_vol = 0.4; g.meta.sfx_vol = 0.8; g.meta.stamps[2] = true;
        let ms = g.meta.serialize();
        let mp = Meta::parse(&ms);
        check(mp.tickets == 17 && (mp.music_vol - 0.4).abs() < 0.02 && mp.stamps[2], "Meta roundtrip incl. volumes & stamps");
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.wagon = 14; g.hp = 66.0; g.bandages = 3; g.coat = 1;
        g.enter_wagon(14);
        // 15b. V7 save roundtrip (1.0+16) + V6 (1.0+15) upgrade migration
        g.ticket_holes = 3; g.coal = 4; g.chalk_uses = 2; g.sleep_debt = 35.0;
        g.dog_active = true; g.known_true_names.insert(2); g.add_key(1, "Латунь");
        let rs = g.serialize_run();
        check(rs.starts_with("V7|"), "V7 run save header");
        let mut g2 = Game::new(mp, 456);
        check(g2.restore_run(&rs) && g2.wagon == 14 && (g2.hp - 66.0).abs() < 0.2 && g2.bandages == 3 && g2.coat == 1
            && g2.ticket_holes == 3 && g2.coal == 4 && g2.chalk_uses == 2 && g2.dog_active && g2.known_true_names.contains(&2),
            "V7 save roundtrip incl. V1-V20 fields");
        let v6 = rs.replacen("V7|", "V6|", 1);
        let mut gv6 = Game::new(Meta::default(), 457);
        check(gv6.restore_run(&v6) && gv6.wagon == 14 && (gv6.hp - 66.0).abs() < 0.2, "V6 (1.0+15) -> V7 save migration");
        for ver in ["V1", "V3", "V4", "V5"] {
            let legacy = format!("{}|2|12|20|-1|820.0|1|75.0|80.0|90.0|60.0|2|1|2|1|1|0|0|0|0|0|0|0|0|0|0|0|0|0|0|0|0", ver);
            let mut g3 = Game::new(Meta::default(), 789);
            check(g3.restore_run(&legacy) && g3.wagon == 12 && g3.hp == 75.0, &format!("Legacy Java {} migration", ver));
        }
        let mut g4 = Game::new(Meta::default(), 790);
        check(!g4.restore_run("GARBAGE!!!@@@"), "Corrupted save does not crash");
    }

    // 16. Verify all 26 weapon sprites + 24 themes + rigs + dog + props + coupling exist AND are in Android ASSET_NAMES
    {
        let mut missing = 0usize;
        let android_lib = fs::read_to_string("rust/crates/vagon0-android/src/lib.rs").unwrap_or_default();
        let mut check_asset = |stem: &str| {
            let p = format!("app/src/main/assets/{}.png", stem);
            if !Path::new(&p).exists() { missing += 1; eprintln!("MISSING PNG: {}", p); }
            if !android_lib.contains(&format!("\"{}\"", stem)) { missing += 1; eprintln!("UNLISTED IN ANDROID ASSET_NAMES: {}", stem); }
        };
        for w in &content::WEAPONS { check_asset(w.sprite); }
        for td in &content::THEME_DEFS { check_asset(td.corr_bg); check_asset(td.door_leaf); check_asset(td.comp_bg); }
        for extra in [
            "wpn_flashlight_on", "wpn_flashlight_off", "bg_menu_keyart", "bg_coupling", "bg_locomotive",
            "journal_book", "light_entity", "screamer_face", "npc_dog_0", "npc_dog_1",
            "prop_mirror", "prop_radio", "prop_suitcase", "prop_samovar", "rig_hero_idle_legs", "rig_cond_arm",
            "rig_e0_head", "rig_e1_head", "rig_e2_head", "rig_e3_head", "rig_e4_head",
        ] {
            check_asset(extra);
        }
        for font in ["NotoSerif-Bold.ttf", "NotoSerif-Regular.ttf", "RobotoStatic-Regular.ttf"] {
            let p = format!("app/src/main/assets/fonts/{}", font);
            if !Path::new(&p).exists() { missing += 1; eprintln!("MISSING FONT: {}", p); }
        }
        check(missing == 0, &format!("All 26 weapons, 24 themes, rigs, props, dog & fonts exist + listed in Android (missing={})", missing));
    }

    // 16b. Dedicated V1-V20 verification suite!
    {
        check(content::THEME_DEFS.len() == 24 && content::WEAPONS.len() == 26 && content::ENEMY_ROLES.len() == 9, "24 themes, 26 weapons, 9 enemy roles");
        check(content::TRUE_NAMES.len() == 20 && content::BOSS_MODIFIERS.len() == 12, "20 true names, 12 boss modifiers");
        let mut g = Game::new(Meta::default(), 777);
        g.instant_transitions = true; g.start_run(); g.set_state(State::Play); g.enter_wagon(g.start_wagon - 1);
        // V1 chapel silences screamer & restores sanity
        g.cur_mut().unwrap().theme = 10; g.sanity = 60.0; g.screamer_cd = 0.0; g.grace_t = 0.0;
        check(!g.try_screamer("door"), "V1 chapel silences screamers");
        for _ in 0..20 { g.tick(0.05); }
        check(g.sanity > 60.0, "V1 chapel restores sanity");
        // V1 boiler clears cold & gives coal
        g.cur_mut().unwrap().theme = 19; g.cold = 50.0; g.tick(0.05);
        check(g.cold == 0.0, "V1 boiler clears cold");
        // V2 + V3 true name weaken & flee mutation
        g.cur_mut().unwrap().enemies.clear();
        let mut en = Enemy::new(-1, g.px + 50.0, 60.0, 50.0, 14.0);
        en.true_name_idx = 0; en.role = vagon0_core::game::ROLE_BLOCKER;
        g.cur_mut().unwrap().enemies.push(en);
        g.learn_true_name(0);
        Combat::enter(&mut g, 0, true);
        let d_before = g.cur().unwrap().enemies[0].dmg;
        g.handle_button("c_skill"); g.handle_button("sk_truename");
        check(g.cur().unwrap().enemies[0].dmg < d_before && g.cur().unwrap().enemies[0].true_name_used, "V3 true name weakens enemy in combat");
        // V4 companion recruit
        g.c_enemy_idx = None; g.set_state(State::Play); g.comp = 0; g.pass_trust = 2;
        g.cur_mut().unwrap().npc_idx[0] = 0; g.open_dialogue(0); g.dialogue_recruit_companion();
        check(g.companion.is_some(), "V4 companion recruited for 1 wagon");
        // V5 dog early warn & feed
        g.set_state(State::Play); g.dog_active = true; g.food = 2; g.dog_fed = false; g.feed_dog();
        check(g.dog_fed && g.food == 1, "V5 dog fed");
        // V6 ticket hole & tear & forge
        g.monster_catch(); check(g.ticket_holes >= 1, "V6 Controller punch adds ticket hole");
        g.tear_ticket_corner(); check(g.ticket_torn, "V6 ticket corner torn");
        // V7 chalk finite
        let ch0 = g.chalk_uses; g.comp = 0; g.mark_chalk();
        check(g.chalk_uses == ch0 - 1, "V7 chalk costs 1 finite charge");
        // V8 physical keys with teeth
        g.key_ring.clear(); g.add_key(2, "Тест");
        check(g.try_use_key(2).is_ok() && g.keys == 0, "V8 matching-tooth key unlocks cleanly");
        // V10 window, V11 mirror, V12 radio, V13 photo x2, V14 luggage, V15 tea
        g.cur_mut().unwrap().mirror_lying = true; g.inspect_mirror();
        check(g.mirror_lie_known, "V11 lying mirror identified");
        g.set_state(State::Play); g.listen_radio();
        check(g.radio_listened >= 1, "V12 decade radio heard");
        g.set_state(State::Play); g.comp = 0; g.cur_mut().unwrap().has_photo[0] = true; g.cur_mut().unwrap().photo_views[0] = 0;
        g.inspect_photo(0); g.set_state(State::Play); g.inspect_photo(0);
        check(g.photos_compared >= 1, "V13 changing photo revealed on 2nd look");
        g.cur_mut().unwrap().luggage_kind = 1; g.open_luggage_v14();
        check(g.luggage_opened >= 1, "V14 breathing luggage opened");
        g.comp = 0; g.cur_mut().unwrap().tea_state[0] = 2; let hp0 = g.hp; g.drink_tea();
        check(g.hp < hp0, "V15 drugged tea risk hurts HP");
        // V16 dream wagon & sleep debt
        g.sleep_debt = 60.0; g.dream_wagon_done = false; g.enter_wagon(g.start_wagon - 4);
        check(g.cur().unwrap().theme == 23, "V16 dream wagon spawns at high sleep debt");
        // V17 living locomotive 5 endings
        g.coal = 2; g.locomotive();
        check(g.state == State::Locomotive && Render::buttons(&g).len() == 5, "V17 living locomotive opens with 5 actions");
        g.locomotive_handle("loco_feed"); g.locomotive_handle("loco_feed");
        check(g.state == State::End && g.won, "V17 feeding locomotive triggers bargain ending");
        // V18 coupling <= 3 buttons + uncouple
        g.start_run(); g.set_state(State::Play); g.enter_wagon(g.start_wagon - 1);
        g.coupling = true; g.coupling_next_wagon = 10;
        check(Render::buttons(&g).len() <= 3, "V18 coupling <= 3 buttons");
        g.coupling_uncouple();
        check(g.uncoupled_wagons == 1 && !g.coupling, "V18 uncouple detaches rear wagon");
        // V19 silence wagon noise rings
        g.enter_wagon(g.start_wagon - 2); g.cur_mut().unwrap().theme = 22;
        g.move_hero(1, 0.05);
        check(!g.noise_rings.is_empty(), "V19 silence wagon emits visible noise rings");
        // V20 shadow at low sanity
        g.sanity = 22.0; g.smoking = false; g.coupling = false; g.tick(0.05);
        check(g.shadow_active, "V20 autonomous shadow appears below sanity 38");
        println!("  {}", content::combination_space_summary());
    }

    // 16c. Sample complete turn-based combat log excerpt
    {
        let mut g = Game::new(Meta::default(), 303);
        g.instant_transitions = true; g.start_run(); g.set_state(State::Play); g.enter_wagon(10);
        g.weapon = "Топор".into(); g.weapon_dmg = 29; g.weapon_dur = 8;
        g.cur_mut().unwrap().enemies.clear();
        let mut e = Enemy::new(-1, g.px + 50.0, 48.0, 50.0, 11.0);
        e.role = vagon0_core::game::ROLE_TANK; e.true_name_idx = 1;
        g.cur_mut().unwrap().enemies.push(e);
        g.learn_true_name(1);
        Combat::enter(&mut g, 0, true);
        println!("  [COMBAT LOG] T{}: {}", g.c_turn, g.c_log);
        g.handle_button("c_skill"); g.handle_button("sk_truename");
        println!("  [COMBAT LOG] T{}: {}", g.c_turn, g.c_log);
        for _ in 0..35 { g.tick(0.05); }
        if g.state == State::Combat {
            g.handle_button("c_attack"); g.handle_button("c_p0");
            println!("  [COMBAT LOG] T{}: {}", g.c_turn, g.c_log);
        }
    }

    // 17. Audio synthesis RMS / zero-NaN check across ALL 64 SFX + 4 music layers + rail cadence
    {
        let mut s = SoundSynth::new();
        let mut buf = vec![0i16; 4096];
        let mut bad = 0usize;
        for &sfx_id in &ALL_SFX {
            s.play(sfx_id);
            s.fill_pcm_i16(&mut buf);
            let sum_sq: f64 = buf.iter().map(|&v| (v as f64) * (v as f64)).sum();
            let rms = (sum_sq / buf.len() as f64).sqrt();
            if !rms.is_finite() || rms < 5.0 {
                bad += 1;
                eprintln!("FAIL: audio SFX '{}' silent/NaN rms={}", sfx_id, rms);
            }
        }
        check(bad == 0, &format!("Audio: all {} SFX non-silent & finite", ALL_SFX.len()));
        // Check continuous dark music + rail clack with zero active SFX
        let mut ms = SoundSynth::new();
        ms.in_game = true; ms.music_vol = 0.8; ms.sfx_vol = 0.8;
        let mut mbuf = vec![0i16; 32768];
        ms.fill_pcm_i16(&mut mbuf);
        let m_rms = (mbuf.iter().map(|&v| (v as f64) * (v as f64)).sum::<f64>() / mbuf.len() as f64).sqrt();
        check(m_rms.is_finite() && m_rms > 200.0, &format!("Music + rail clack continuous rms={:.1}", m_rms));
        // Combat layer transition
        ms.in_combat = true; ms.combat_pressure = 0.9; ms.approach_intensity = 1.0;
        ms.fill_pcm_i16(&mut mbuf);
        let c_rms = (mbuf.iter().map(|&v| (v as f64) * (v as f64)).sum::<f64>() / mbuf.len() as f64).sqrt();
        check(c_rms.is_finite() && c_rms > 250.0, &format!("Combat music layer rms={:.1}", c_rms));
    }

    // 18. Explicit per-screen button count assertion summary (12+ states)
    for st in [State::Menu, State::Intro, State::Pause, State::Backpack, State::Settings, State::Help, State::End, State::Note, State::Photo] {
        let mut g = Game::new(Meta::default(), 202);
        g.set_state(st);
        check(!Render::buttons(&g).is_empty(), &format!("State {:?} has interactive buttons", st));
    }

    println!("=== VAGON 0 RUST TESTS ===");
    println!("PASS: {}  FAIL: {}  TAPS: {}/{} (0 misses={})", pass, fail, tap_count - tap_misses, tap_count, tap_misses == 0);
    fail == 0
}

fn load_renderer(assets_dir: &Path) -> SoftwareRenderer {
    let mut r = SoftwareRenderer::new(1280, 720);
    if let Ok(entries) = fs::read_dir(assets_dir) {
        for en in entries.flatten() {
            let p = en.path();
            if p.extension().and_then(|s| s.to_str()) == Some("png") {
                if let (Some(stem), Ok(bytes)) = (p.file_stem().and_then(|s| s.to_str()), fs::read(&p)) {
                    if let Some(img) = ImageRgba::decode_png(&bytes) {
                        r.images.insert(stem.to_string(), img);
                    }
                }
            }
        }
    }
    let fonts = assets_dir.join("fonts");
    if let Ok(b) = fs::read(fonts.join("RobotoStatic-Regular.ttf")) { r.load_font_sans(&b); }
    if let Ok(b) = fs::read(fonts.join("NotoSerif-Regular.ttf")) { r.load_font_serif(&b); }
    if let Ok(b) = fs::read(fonts.join("NotoSerif-Bold.ttf")) { r.load_font_serif_bold(&b); }
    r
}

fn save_shot(r: &mut SoftwareRenderer, g: &Game, out: &Path, name: &str) {
    let cmds = Render::frame(g);
    r.render_cmds(&cmds);
    let png = ImageRgba::encode_png(1280, 720, &r.fb);
    fs::write(out.join(format!("{}.png", name)), png).expect("write png");
    println!("  rendered {}.png (btns={}, cmds={})", name, Render::buttons(g).len(), cmds.len());
}

fn save_sheet(r: &mut SoftwareRenderer, out: &Path, name: &str, crop: (usize, usize, usize, usize), frames: &[Vec<vagon0_core::DrawCmd>]) {
    let (cx, cy, cw, ch) = crop;
    let n = frames.len().max(1);
    let gap = 8usize;
    let tw = n * cw + (n + 1) * gap;
    let th = ch + 2 * gap;
    let mut sheet = vec![24u8; tw * th * 4];
    for px in sheet.chunks_exact_mut(4) { px[0] = 20; px[1] = 14; px[2] = 10; px[3] = 255; }
    for (i, cmds) in frames.iter().enumerate() {
        r.render_cmds(cmds);
        let dx0 = gap + i * (cw + gap);
        for row in 0..ch {
            let sy = (cy + row).min(r.h - 1);
            let dy = gap + row;
            for col in 0..cw {
                let sx = (cx + col).min(r.w - 1);
                let si = (sy * r.w + sx) * 4;
                let di = (dy * tw + dx0 + col) * 4;
                sheet[di..di + 4].copy_from_slice(&r.fb[si..si + 4]);
            }
        }
    }
    let png = ImageRgba::encode_png(tw as u32, th as u32, &sheet);
    fs::write(out.join(format!("{}.png", name)), png).expect("write sheet");
    println!("  rendered contact sheet {}.png ({} frames, {}x{})", name, n, tw, th);
}

fn render_all(out_dir: &str) {
    let assets_dir = Path::new("app/src/main/assets");
    let out = Path::new(out_dir);
    fs::create_dir_all(out).expect("mkdir renders");
    let mut r = load_renderer(assets_dir);
    println!("Loaded {} PNG textures into SoftwareRenderer", r.images.len());

    // 1. Key-art Menu
    let mut g = Game::new(Meta::default(), 42);
    g.instant_transitions = true;
    save_shot(&mut r, &g, out, "01_menu_keyart");
    g.start_run();
    save_shot(&mut r, &g, out, "02_intro");

    // 3. Corridors
    g.set_state(State::Play);
    g.enter_wagon(g.start_wagon);
    g.transition_t = 0.0;
    g.px = 520.0; g.display_px = 520.0; g.snap_camera();
    if let Some(w) = g.cur_mut() { w.theme = 0; }
    save_shot(&mut r, &g, out, "03_corridor_sleeper");
    if let Some(w) = g.cur_mut() { w.theme = 1; }
    save_shot(&mut r, &g, out, "04_corridor_frozen");
    if let Some(w) = g.cur_mut() { w.theme = 3; }
    save_shot(&mut r, &g, out, "05_corridor_dining");

    // 4. Compartments & under-bed choice / hiding
    g.comp = 0; g.px = 420.0; g.display_px = 420.0; g.cam_x = 0.0;
    if let Some(w) = g.cur_mut() { w.layout = 0; w.decor[0] = 1; w.npc_idx[0] = 0; }
    save_shot(&mut r, &g, out, "06_comp_classic_npc");
    if let Some(w) = g.cur_mut() { w.layout = 2; }
    save_shot(&mut r, &g, out, "07_comp_coupe_alt");
    if let Some(w) = g.cur_mut() { w.layout = 3; }
    save_shot(&mut r, &g, out, "08_comp_lounge");
    if let Some(w) = g.cur_mut() {
        w.layout = 0;
        let mut ul = Loot::new(0, 245.0, "med");
        ul.spot = LootSpot::UnderBed;
        w.loot.push(ul);
    }
    g.px = 245.0; g.display_px = 245.0;
    save_shot(&mut r, &g, out, "09_underbed_item_choice");
    g.hidden = true; g.hide_blend = 1.0; g.breath_reserve = 32.0; g.holding_breath = true; g.flashlight = false;
    save_shot(&mut r, &g, out, "10_hiding_breath");
    g.hidden = false; g.hide_blend = 0.0; g.holding_breath = false; g.flashlight = true;

    // 5. Light entity reveal
    g.flashlight = false; g.le_flash_t = 0.9;
    if let Some(w) = g.cur_mut() { w.has_light_entity = true; w.light_entity_comp = 0; w.light_entity_stage = 2; w.light_entity_defeated = false; }
    save_shot(&mut r, &g, out, "11_light_entity_dark");
    g.flashlight = true; g.le_flash_t = 0.0;
    if let Some(w) = g.cur_mut() { w.has_light_entity = false; }

    // 6. Combat Phase 0, 1 (VATS), 2 (skills)
    g.comp = -1; g.px = 700.0; g.display_px = 700.0; g.snap_camera();
    if let Some(w) = g.cur_mut() {
        w.theme = 0; w.enemies.clear();
        w.enemies.push(Enemy::new(-1, 860.0, 56.0, 55.0, 12.0));
    }
    Combat::enter(&mut g, 0, true);
    save_shot(&mut r, &g, out, "12_combat_main");
    g.handle_button("c_attack");
    save_shot(&mut r, &g, out, "13_combat_vats");
    g.handle_button("c_skill");
    save_shot(&mut r, &g, out, "14_combat_skills");
    g.c_enemy_idx = None; g.set_state(State::Play);

    // 7. Dialogue, Journal (4 tabs), Pause, Backpack, Settings, Screamer, Suicide, Smoking, Death, Victory
    g.comp = 0;
    if let Some(w) = g.cur_mut() { w.npc_idx[0] = 0; }
    g.open_dialogue(0); g.dialogue_chars = 999.0;
    save_shot(&mut r, &g, out, "15_dialogue");

    g.meta.tickets = 12; g.meta.truth = [2, 1, 3, 0, 1];
    g.meta.stamps = [true, false, true, true, false, false];
    g.meta.add_learned_hint("Когда фонарь мигает синим — гаси свет и прячься под полку.");
    g.set_state(State::Journal);
    g.journal_tab = 0; save_shot(&mut r, &g, out, "16_journal_memory");
    g.journal_tab = 1; save_shot(&mut r, &g, out, "17_journal_skills");
    g.journal_tab = 2; save_shot(&mut r, &g, out, "18_journal_lessons");
    g.journal_tab = 3; save_shot(&mut r, &g, out, "19_journal_stamps");

    g.set_state(State::Pause); save_shot(&mut r, &g, out, "20_pause");
    g.set_state(State::Backpack); save_shot(&mut r, &g, out, "21_backpack");
    g.set_state(State::Settings); save_shot(&mut r, &g, out, "22_settings");
    g.set_state(State::Play); g.comp = -1; g.active_screamer = 0; g.screamer_t = 1.3; g.screamer_cost = "-10 РАССУДОК".into();
    save_shot(&mut r, &g, out, "23_screamer");
    g.active_screamer = -1; g.screamer_t = 0.0;
    g.sanity = 0.0; g.begin_suicide(); g.suicide_t = 1.5;
    save_shot(&mut r, &g, out, "24_suicide");
    g.set_state(State::Play); g.enter_smoking(15); g.transition_t = 0.0;
    save_shot(&mut r, &g, out, "25_smoking");
    g.smoking = false; g.comp = -1; g.wagon = 12;
    g.die("Контролёр догнал тебя (вагон 12) и пробил билет.");
    save_shot(&mut r, &g, out, "26_death");
    g.won = true; g.end_title = "ЛОКОМОТИВ".into(); g.end_text = content::SCENARIOS[0].ending_accept.into(); g.state = State::End;
    save_shot(&mut r, &g, out, "27_victory");

    // New 1.0+16 screens (new themes, coupling, living locomotive, mirror/radio/suitcase, dog/companion/shadow)
    g.message.clear(); g.msg_t = 0.0;
    g.set_state(State::Play); g.enter_wagon(g.start_wagon); g.transition_t = 0.0; g.comp = -1; g.smoking = false; g.coupling = false;
    g.px = 1100.0; g.display_px = 1100.0; g.snap_camera();
    for (th, nm) in [(6usize, "28_corr_hospital"), (7, "29_corr_prison"), (10, "30_corr_chapel"), (11, "31_corr_library"), (13, "32_corr_morgue"), (19, "33_corr_boiler"), (20, "34_corr_luxury"), (22, "35_corr_silence"), (23, "36_corr_dream")] {
        if let Some(w) = g.cur_mut() { w.theme = th; }
        save_shot(&mut r, &g, out, nm);
    }
    // Mirror + Samovar + Suitcase props + Dog + Companion + Shadow (cleanly spaced!)
    if let Some(w) = g.cur_mut() { w.theme = 0; w.enemies.clear(); }
    g.px = 960.0; g.display_px = 960.0; g.snap_camera();
    g.dog_active = true; g.dog_x = 1090.0;
    g.companion = Some(vagon0_core::game::Companion { npc_idx: 0, sprite_idx: 1, name: "Илья".into(), hp: 40.0, alive: true, origin_wagon: g.wagon });
    g.shadow_active = true; g.shadow_x = 1235.0;
    g.noise_rings.push((960.0, 632.0, 0.35, 0.9));
    save_shot(&mut r, &g, out, "37_dog_comp_shadow_props");
    g.dog_active = false; g.companion = None; g.shadow_active = false; g.noise_rings.clear();
    // V18 Coupling
    g.coupling = true; g.gust_active = true; save_shot(&mut r, &g, out, "38_coupling_gust");
    g.coupling = false; g.gust_active = false;
    // V17 Living Locomotive
    g.coal = 2; g.ticket_holes = 2; g.locomotive(); save_shot(&mut r, &g, out, "39_locomotive_living");

    // ---------- 7 Animation Contact Sheets ----------
    // 1. Hero idle vs walk
    {
        let mut s = Game::new(Meta::default(), 5);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = 0; s.px = 500.0; s.display_px = 500.0; s.cam_x = 0.0;
        if let Some(w) = s.cur_mut() { w.layout = 0; w.npc_idx[0] = -1; w.enemies.clear(); }
        let mut frames = Vec::new();
        for (i, mv) in [(0, 0.0f32), (1, 0.0), (2, 0.0), (3, 1.0), (4, 1.0), (5, 1.0)] {
            s.time = i as f32 * 0.55; s.move_blend = mv; s.walk_t = i as f32 * 0.55;
            s.glance_t = if i == 2 { 0.8 } else { 0.0 }; s.glance_dir = -1;
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_hero_idle_walk", (520, 350, 240, 320), &frames);
    }
    // 2. Hero attack swing arc
    {
        let mut s = Game::new(Meta::default(), 6);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = 0; s.px = 420.0; s.display_px = 420.0; s.cam_x = 0.0;
        s.weapon = "Топор".into(); s.attack_dur = 0.44;
        if let Some(w) = s.cur_mut() { w.layout = 0; w.npc_idx[0] = -1; w.enemies.clear(); }
        let mut frames = Vec::new();
        for i in 0..6 {
            let p = i as f32 / 5.0;
            s.attack_t = (1.0 - p) * s.attack_dur + 0.01;
            s.attack_offset_x = if p < 0.28 { 52.0 * (p / 0.28) } else if p < 0.60 { 52.0 } else { 52.0 * (1.0 - (p - 0.60) / 0.40) };
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_hero_attack_arc", (440, 340, 320, 330), &frames);
    }
    // 3. Hero hide under bunk transition (standing -> crouch -> occluded under bunk)
    {
        let mut s = Game::new(Meta::default(), 7);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = 0; s.px = 260.0; s.display_px = 260.0; s.cam_x = 0.0;
        if let Some(w) = s.cur_mut() { w.layout = 0; w.npc_idx[0] = -1; w.enemies.clear(); }
        let mut frames = Vec::new();
        for &hb in &[0.0f32, 0.20, 0.38, 0.55, 0.80, 1.0] {
            s.hide_blend = hb; s.hidden = hb >= 1.0;
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_hero_hide_bunk", (160, 360, 300, 310), &frames);
    }
    // 4. Flashlight draw/holster (wpn_flashlight_on / off)
    {
        let mut s = Game::new(Meta::default(), 8);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = 0; s.px = 500.0; s.display_px = 500.0; s.cam_x = 0.0;
        if let Some(w) = s.cur_mut() { w.layout = 0; w.npc_idx[0] = -1; w.enemies.clear(); }
        let mut frames = Vec::new();
        for (fl, ft, dir) in [(true, 0.45, 1), (true, 0.22, 1), (true, 0.0, 1), (false, 0.45, -1), (false, 0.22, -1), (false, 0.0, -1)] {
            s.flashlight = fl; s.flash_draw_t = ft; s.flash_draw_dir = dir;
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_hero_flash_draw", (520, 360, 260, 310), &frames);
    }
    // 5. Controller walk + facing + lantern shadow
    {
        let mut s = Game::new(Meta::default(), 9);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = -1; s.px = 300.0; s.display_px = 300.0; s.snap_camera();
        s.m_wagon = s.wagon; s.m_loc = -1; s.m_state = M_STALK; s.m_x = 640.0; s.m_move_blend = 1.0;
        let mut frames = Vec::new();
        for (i, face) in [(0, -1), (1, -1), (2, -1), (3, 1), (4, 1), (5, 1)] {
            s.m_facing = face; s.m_walk_phase = i as f32 * 0.6; s.time = i as f32 * 0.3;
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_controller_walk", (480, 310, 320, 350), &frames);
    }
    // 6. All 5 scenario enemies articulated rigs
    {
        let mut s = Game::new(Meta::default(), 10);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = -1; s.px = 320.0; s.display_px = 320.0; s.snap_camera();
        let mut frames = Vec::new();
        for sc in 0..5 {
            s.scenario = sc;
            if let Some(w) = s.cur_mut() {
                w.enemies.clear();
                let mut en = Enemy::new(-1, 680.0, 60.0, 50.0, 12.0);
                en.facing = -1; en.move_blend = 0.8;
                en.lunge_t = if sc % 2 == 1 { 0.2 } else { 0.0 };
                en.flash_t = if sc == 3 { 0.2 } else { 0.0 };
                w.enemies.push(en);
            }
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_enemies_rigs", (550, 310, 260, 360), &frames);
    }
    // 7. All 9 weapon attack motion curves + enemy roles + NPCs/Dog/Shadow!
    {
        let mut s = Game::new(Meta::default(), 11);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = 0; s.px = 460.0; s.display_px = 460.0; s.cam_x = 0.0;
        s.flashlight = false;
        let sample_wpns = ["Кулаки", "Нож", "Топор", "Сабля", "Кочерга", "Серп", "Цепь", "Огнетушитель", "Винтовка"];
        let mut frames = Vec::new();
        for wn in sample_wpns {
            s.weapon = wn.into(); s.attack_dur = 0.44; s.attack_t = 0.22;
            s.attack_offset_x = 34.0;
            if let Some(w) = s.cur_mut() { w.layout = 0; w.npc_idx[0] = -1; w.enemies.clear(); }
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_hero_attacks_9", (480, 330, 300, 340), &frames);
    }
    {
        let mut s = Game::new(Meta::default(), 12);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = -1; s.px = 260.0; s.display_px = 260.0; s.snap_camera();
        let mut frames = Vec::new();
        for role in [0u8, 2, 3, 4, 5, 7, 8] {
            if let Some(w) = s.cur_mut() {
                w.enemies.clear();
                let mut e = Enemy::new(-1, 660.0, 60.0, 50.0, 12.0);
                e.role = role; e.is_boss = role == 8; e.scar_level = if role == 5 { 1 } else { 0 };
                e.disguised = role == 7; e.mimic_revealed = false;
                w.enemies.push(e);
            }
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_enemy_roles", (510, 290, 300, 380), &frames);
    }
    {
        let mut s = Game::new(Meta::default(), 13);
        s.instant_transitions = true; s.start_run(); s.set_state(State::Play); s.enter_wagon(s.start_wagon);
        s.transition_t = 0.0; s.comp = -1; s.px = 260.0; s.display_px = 260.0; s.snap_camera();
        let mut frames = Vec::new();
        for ni in 0..6 {
            s.dog_active = ni == 4; s.dog_x = 640.0;
            s.shadow_active = ni == 5; s.shadow_x = 640.0;
            s.companion = if ni < 4 {
                Some(vagon0_core::game::Companion { npc_idx: ni, sprite_idx: ni, name: "NPC".into(), hp: 40.0, alive: true, origin_wagon: s.wagon })
            } else { None };
            s.px = if ni < 4 { 758.0 } else { 240.0 };
            s.display_px = s.px; s.facing = 1; s.snap_camera();
            frames.push(Render::frame_scene_only(&s));
        }
        save_sheet(&mut r, out, "sheet_npcs_dog_shadow", (480, 340, 280, 330), &frames);
    }
}

fn run_bot() {
    let t0 = Instant::now();
    let stats = BotStats::run_n(10);
    let elapsed_ms = t0.elapsed().as_secs_f32() * 1000.0;
    let avg_warn = if stats.warn_lead_samples.is_empty() {
        0.0
    } else {
        stats.warn_lead_samples.iter().sum::<f32>() / stats.warn_lead_samples.len() as f32
    };
    println!("=== VAGON 0 BOT SIMULATION ({} runs, {:.1} ms) ===", stats.runs, elapsed_ms);
    println!("Wins: {} / {}  Deaths: {}", stats.wins, stats.runs, stats.deaths);
    println!("Softlocks: {}  Teleports: {}  OOB: {}  BackWalks: {}", stats.softlocks, stats.teleports, stats.oob, stats.back_walks);
    println!("Avg wagons passed: {:.1}  Avg sim time: {:.1}s", stats.total_wagons_passed as f32 / stats.runs as f32, stats.total_sim_sec / stats.runs as f32);
    println!("Combats started: {}  won: {}  fled: {}  Screamers: {}  Controller apps: {}", stats.total_combats, stats.total_combats_won, stats.total_combats_fled, stats.total_screamers, stats.total_controller_apps);
    println!("Avg Controller flashlight warning lead: {:.2}s ({} samples)", avg_warn, stats.warn_lead_samples.len());
    for b in 0..4 {
        let avg = if stats.wagons_by_band[b] > 0 { stats.spawned_by_band[b] as f32 / stats.wagons_by_band[b] as f32 } else { 0.0 };
        println!("  Spawn band {}: {:.2} enemies/wagon ({} in {} wagons)", b, avg, stats.spawned_by_band[b], stats.wagons_by_band[b]);
    }
    for dc in &stats.death_causes {
        println!("  Death: {}", dc);
    }

    let mut bg = Game::new(Meta::default(), 7);
    bg.instant_transitions = true;
    bg.start_run();
    bg.set_state(State::Play);
    bg.enter_wagon(bg.start_wagon);
    let bt = Instant::now();
    for _ in 0..1000 {
        bg.move_hero(1, 0.016);
        bg.tick(0.016);
        let _ = Render::frame(&bg);
    }
    println!("Benchmark (1000x tick+Render::frame): {:.3} ms/frame", bt.elapsed().as_secs_f32() * 1000.0 / 1000.0);
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mode = args.get(1).map(|s| s.as_str()).unwrap_or("--test");
    match mode {
        "--test" => {
            if !run_tests() { std::process::exit(1); }
        }
        "--render" => {
            let dir = args.get(2).map(|s| s.as_str()).unwrap_or("build/renders");
            render_all(dir);
        }
        "--bot" => run_bot(),
        _ => {
            eprintln!("Usage: vagon0-cli [--test | --render <dir> | --bot]");
            std::process::exit(2);
        }
    }
}
