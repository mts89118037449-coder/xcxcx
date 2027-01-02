//! Automated player-rule bot simulation (strictly <= 10 final runs).
//! Plays honestly by player rules: sweeps compartments when a vestibule door is locked,
//! collects loot inside rooms, hides with flashlight OFF during Controller warning,
//! fights turn-based VATS combat smartly, rests when low.

use crate::combat::{Combat, AIM_STAMINA};
use crate::game::{Game, Meta, State, TargetKind, COMPS, DOOR_X, M_ENTER, M_WARNING};

#[derive(Default, Debug)]
pub struct BotStats {
    pub runs: usize,
    pub wins: usize,
    pub deaths: usize,
    pub softlocks: usize,
    pub teleports: usize,
    pub oob: usize,
    pub back_walks: usize,
    pub total_wagons_passed: usize,
    pub total_sim_sec: f32,
    pub total_combats: i32,
    pub total_combats_won: i32,
    pub total_combats_fled: i32,
    pub total_screamers: i32,
    pub total_controller_apps: i32,
    pub spawned_by_band: [i32; 4],
    pub wagons_by_band: [i32; 4],
    pub warn_lead_samples: Vec<f32>,
    pub death_causes: Vec<String>,
}

impl BotStats {
    pub fn run_n(n: usize) -> Self {
        let runs = n.min(10);
        let mut st = Self::default();
        st.runs = runs;
        let mut meta = Meta::default();

        for seed in 0..runs {
            let mut g = Game::new(meta.clone(), 0xA11CE_u64.wrapping_add(seed as u64 * 7919));
            g.instant_transitions = true;
            g.start_run();
            g.handle_button("go");

            let dt = 0.05f32;
            let mut sim_t = 0.0f32;
            let mut stuck_t = 0.0f32;
            let mut stall_t = 0.0f32;
            let mut last_wagon = g.wagon;
            let mut last_prog = (g.wagon, g.comp, g.smoking, g.combats_won, g.keys);
            let mut searched = [false; COMPS];
            let mut comp_sweep_done = false;
            let mut last_warn_recorded = -1i32;
            let mut prev_px;
            let mut prev_comp;
            let mut prev_smoking;

            while sim_t < 1500.0 && g.state != State::End {
                sim_t += dt;
                match g.state {
                    State::Event => {
                        if g.ending_choice {
                            g.choose_event(0);
                        } else {
                            let first = if g.food > 1 { 0 } else { 1 };
                            g.choose_event(first);
                            if g.state == State::Event {
                                g.choose_event(1 - first);
                            }
                        }
                    }
                    State::Note => {
                        if !g.note_closing {
                            g.close_note();
                        }
                    }
                    State::Dialogue => {
                        g.handle_button("npc_ask");
                        if g.sanity >= 70.0 { g.handle_button("npc_insight"); }
                        g.handle_button("npc_leave");
                    }
                    State::Locomotive => {
                        if g.loco_turn < 3 && (g.coal > 0 || g.food > 0) {
                            g.handle_button("loco_feed");
                        } else if g.ticket_holes >= 3 || g.memories >= 2 {
                            g.handle_button("loco_bargain");
                        } else {
                            g.handle_button("loco_stop");
                        }
                    }
                    State::Combat => {
                        if g.c_phase == 0 {
                            if g.hp < 48.0 && g.bandages > 0 {
                                g.handle_button("c_skill");
                                g.handle_button("sk_bandage");
                            } else if g.hp < 42.0 && g.med > 0 {
                                g.handle_button("c_item");
                                g.handle_button("it_med");
                            } else if g.hp < 38.0 && g.food > 0 {
                                g.handle_button("c_item");
                                g.handle_button("it_food");
                            } else if g.sanity < 35.0 && g.sedative > 0 {
                                g.handle_button("c_item");
                                g.handle_button("it_sedative");
                            } else if g.stamina < AIM_STAMINA {
                                g.handle_button("c_item");
                                g.handle_button("c_guard");
                            } else if g.c_turn == 1 && !g.c_listen && g.stamina > 20.0 {
                                g.handle_button("c_skill");
                                g.handle_button("sk_listen");
                            } else if g.c_adren == 0 && g.adrenaline > 0 && g.hp < 65.0 {
                                g.handle_button("c_skill");
                                g.handle_button("sk_adrenaline");
                            } else {
                                g.handle_button("c_attack");
                                let part = if Combat::hit_chance(&g, 0) >= 65 { "c_p0" } else { "c_p1" };
                                g.handle_button(part);
                            }
                        }
                    }
                    State::Play => {
                        // Record one warning-lead sample per Controller event
                        if g.m_state == M_WARNING && last_warn_recorded != g.m_appearances {
                            last_warn_recorded = g.m_appearances;
                            if g.last_warn_lead_sec > 0.0 {
                                st.warn_lead_samples.push(g.last_warn_lead_sec);
                            }
                        }
                        if g.m_state == M_WARNING || (g.m_wagon == g.wagon && g.m_state >= M_ENTER) {
                            if g.comp < 0 {
                                // Duck into nearest unlocked door
                                let t = g.resolve_target();
                                if t.kind == TargetKind::Loot || (t.kind == TargetKind::Door && !g.cur().map(|w| w.comp_locked[t.idx as usize]).unwrap_or(false)) {
                                    if t.kind == TargetKind::Door { comp_sweep_done = false; }
                                    g.action();
                                } else {
                                    let best_d = (0..COMPS)
                                        .filter(|&i| !g.cur().map(|w| w.comp_locked[i]).unwrap_or(false))
                                        .min_by_key(|&i| (DOOR_X[i] - g.px).abs() as i32)
                                        .unwrap_or(0);
                                    g.move_hero(if DOOR_X[best_d] >= g.px { 1 } else { -1 }, dt);
                                }
                            } else {
                                if g.flashlight { g.toggle_flashlight(); }
                                if !g.hidden && g.hide_dir == 0 {
                                    let hx = g.layout_hide_x();
                                    if (g.px - hx).abs() > 120.0 {
                                        g.move_hero(if hx >= g.px { 1 } else { -1 }, dt);
                                    } else {
                                        g.hide();
                                    }
                                } else if g.hidden {
                                    if !g.holding_breath && g.breath_reserve > 65.0 && g.breath_exhaust_t <= 0.0 {
                                        g.hold_breath();
                                    } else if g.holding_breath && g.breath_reserve < 24.0 {
                                        g.hold_breath();
                                    }
                                }
                            }
                        } else if g.hidden || g.hide_dir > 0 {
                            if g.hide_dir == 0 { g.hide(); }
                        } else if g.coupling {
                            if !g.gust_active { g.coupling_cross(); }
                        } else if g.smoking {
                            if !g.smoke_rested { g.smoke_rest(); }
                            g.move_hero(1, dt);
                            if g.px >= 720.0 { g.action(); }
                        } else if g.comp >= 0 {
                            if !g.flashlight && g.battery > 10.0 { g.toggle_flashlight(); }
                            if g.hp < 65.0 && g.med > 0 { g.use_med(); }
                            if g.hp < 75.0 && g.food > 0 { g.use_food(); }
                            if g.sanity < 55.0 && g.sedative > 0 { g.use_sedative(); }
                            if g.battery < 25.0 && g.batteries > 0 { g.swap_battery(); }
                            let ci = g.comp as usize;
                            // Grab any visible loot in this compartment first
                            let loot_x = g.cur().and_then(|w| {
                                w.loot.iter().find(|l| !l.taken && l.comp == g.comp && !(l.dark_only && g.flashlight)).map(|l| l.x)
                            });
                            if let Some(lx) = loot_x {
                                if (g.px - lx).abs() < 120.0 {
                                    g.take_nearest_loot_at(lx);
                                } else {
                                    g.move_hero(if lx > g.px { 1 } else { -1 }, dt);
                                }
                            } else {
                                let t = g.resolve_target();
                                if t.kind == TargetKind::Combat || t.kind == TargetKind::Tea {
                                    g.action();
                                } else if !comp_sweep_done {
                                    searched[ci] = true;
                                    comp_sweep_done = true;
                                } else if t.kind == TargetKind::ExitComp {
                                    g.action();
                                } else {
                                    let ex = g.layout_exit_x();
                                    g.move_hero(if ex > g.px { 1 } else { -1 }, dt);
                                }
                            }
                        } else {
                            if !g.flashlight && g.battery > 15.0 { g.toggle_flashlight(); }
                            if g.hp < 65.0 && g.med > 0 { g.use_med(); }
                            if g.hp < 75.0 && g.food > 0 { g.use_food(); }
                            if g.sanity < 55.0 && g.sedative > 0 { g.use_sedative(); }
                            if g.battery < 25.0 && g.batteries > 0 { g.swap_battery(); }
                            let t = g.resolve_target();
                            let (locked, fuse_broken) = g.cur().map(|w| (w.locked && !w.unlocked, w.fuse_broken && !w.fuse_fixed)).unwrap_or((false, false));
                            if matches!(
                                t.kind,
                                TargetKind::Combat
                                    | TargetKind::Loot
                                    | TargetKind::Fuse
                                    | TargetKind::CorrKettle
                                    | TargetKind::CorrCubby
                                    | TargetKind::CorrLuggage
                                    | TargetKind::CorrBerth
                                    | TargetKind::DarkWall
                                    | TargetKind::ToolBelt
                                    | TargetKind::ToolBottle
                            ) {
                                g.action();
                            } else if t.kind == TargetKind::RightExit && (!locked || g.keys > 0) {
                                g.action();
                            } else if locked && g.keys <= 0 {
                                // Search unsearched unlocked compartments to find the guaranteed key
                                let target_c = (0..COMPS).find(|&i| !searched[i] && !g.cur().map(|w| w.comp_locked[i]).unwrap_or(true));
                                if let Some(ci) = target_c {
                                    if t.kind == TargetKind::Door && t.idx == ci as i32 && (g.px - DOOR_X[ci]).abs() < 80.0 {
                                        comp_sweep_done = false;
                                        g.action();
                                    } else {
                                        g.move_hero(if DOOR_X[ci] > g.px { 1 } else { -1 }, dt);
                                    }
                                } else if fuse_broken {
                                    g.move_hero(if crate::game::FUSE_X > g.px { 1 } else { -1 }, dt);
                                } else {
                                    searched = [false; COMPS];
                                }
                            } else {
                                g.move_hero(1, dt);
                            }
                        }
                    }
                    State::Suicide => {}
                    _ => break,
                }

                prev_px = g.px;
                prev_comp = g.comp;
                prev_smoking = g.smoking;
                g.tick(dt);

                if g.state == State::Play && (g.px < g.min_px() - 2.0 || g.px > g.max_px() + 2.0) {
                    st.oob += 1;
                }
                if g.state == State::Play && prev_comp == g.comp && prev_smoking == g.smoking
                    && g.m_state < M_ENTER && (g.px - prev_px).abs() > 260.0
                {
                    st.teleports += 1;
                }
                let cur_prog = (g.wagon, g.comp, g.smoking, g.combats_won, g.keys);
                if cur_prog != last_prog {
                    last_prog = cur_prog;
                    stall_t = 0.0;
                } else {
                    stall_t += dt;
                }
                if g.wagon != last_wagon {
                    last_wagon = g.wagon;
                    searched = [false; COMPS];
                    stuck_t = 0.0;
                } else {
                    stuck_t += dt;
                }
                if stall_t > 90.0 || stuck_t > 240.0 {
                    let rt = g.resolve_target();
                    eprintln!(
                        "SOFTLOCK seed={} w={} comp={} smk={} px={:.0} st={:?} ms={} mst={:.2} mcd={:.2} mw={} ml={} mx={:.0} hid={} hdir={} hb={:.2} qm={:.2} gr={:.2} rt={:.2} da={:.2} hs={:.2} bat={:.1} fl={} swp={} lck={} k={} tgt={:?}({}) stall={:.1} stuck={:.1}",
                        seed, g.wagon, g.comp, g.smoking, g.px, g.state, g.m_state, g.m_state_t, g.m_cooldown,
                        g.m_wagon, g.m_loc, g.m_x, g.hidden, g.hide_dir, g.hide_blend, g.quiet_moment_t,
                        g.grace_t, g.rest_t, g.door_anim_t, g.hit_stop_t, g.battery, g.flashlight, comp_sweep_done,
                        g.cur().map(|w| w.locked && !w.unlocked).unwrap_or(false), g.keys, rt.kind, rt.idx, stall_t, stuck_t
                    );
                    st.softlocks += 1;
                    break;
                }
            }

            if g.won {
                st.wins += 1;
            } else {
                st.deaths += 1;
                st.death_causes.push(format!("W{}: {}", g.wagon, g.end_text.lines().next().unwrap_or("timeout")));
            }
            st.total_wagons_passed += g.wagons_passed as usize;
            st.total_sim_sec += sim_t;
            st.total_combats += g.combats_started;
            st.total_combats_won += g.combats_won;
            st.total_combats_fled += g.combats_fled;
            st.total_screamers += g.screamer_count;
            st.total_controller_apps += g.m_appearances;
            for b in 0..4 {
                st.spawned_by_band[b] += g.spawned_normal_by_band[b];
                st.wagons_by_band[b] += g.wagons_by_band[b];
            }
            meta = g.meta;
        }
        st
    }
}
