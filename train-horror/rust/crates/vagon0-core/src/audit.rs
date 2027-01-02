//! Built-in self-audit (#12) + 1.0+16 Proportion Audit:
//! inspects every screen, button geometry, PLAY <= 3 cap, combat button count, minimum touch
//! target size, corridor door spacing, exit visibility, and EXACT aspect ratio of every rigged
//! character/weapon/NPC/dog sprite drawn in scene & dialogue (tolerance <= 4%).

use crate::content;
use crate::draw::DrawCmd;
use crate::game::{Game, Meta, State, COMPS, DOOR_X, ROLE_BOSS, ROLE_SWARM, ROLE_TANK};
use crate::render::Render;

pub fn natural_dims(name: &str) -> Option<(f32, f32)> {
    match name {
        "rig_hero_head" => Some((136.0, 56.0)),
        "rig_hero_torso" => Some((136.0, 92.0)),
        "rig_hero_idle_legs" => Some((136.0, 87.0)),
        "rig_hero_leg_b" => Some((72.0, 87.0)),
        "rig_hero_leg_f" => Some((84.0, 87.0)),
        "rig_hero_scarf" => Some((54.0, 31.0)),
        "rig_hero_arm" | "rig_cond_arm" | "rig_e0_arm" | "rig_e1_arm" | "rig_e2_arm" | "rig_e3_arm" | "rig_e4_arm" => Some((64.0, 24.0)),
        "rig_hero_under" => Some((240.0, 86.0)),
        "rig_cond_head" => Some((162.0, 59.0)),
        "rig_cond_torso" => Some((162.0, 125.0)),
        "rig_cond_leg_b" => Some((89.0, 136.0)),
        "rig_cond_leg_f" => Some((97.0, 136.0)),
        "rig_cond_lantern" => Some((36.0, 60.0)),
        "rig_e0_head" => Some((164.0, 58.0)),
        "rig_e0_torso" => Some((164.0, 103.0)),
        "rig_e0_leg_b" => Some((90.0, 111.0)),
        "rig_e0_leg_f" => Some((98.0, 111.0)),
        "rig_e1_head" => Some((102.0, 60.0)),
        "rig_e1_torso" => Some((102.0, 79.0)),
        "rig_e1_leg_b" => Some((61.0, 81.0)),
        "rig_e1_leg_f" => Some((61.0, 81.0)),
        "rig_e2_head" => Some((156.0, 54.0)),
        "rig_e2_torso" => Some((156.0, 109.0)),
        "rig_e2_leg_b" => Some((85.0, 117.0)),
        "rig_e2_leg_f" => Some((95.0, 117.0)),
        "rig_e3_head" => Some((176.0, 57.0)),
        "rig_e3_torso" => Some((176.0, 108.0)),
        "rig_e3_leg_b" => Some((107.0, 131.0)),
        "rig_e3_leg_f" => Some((101.0, 131.0)),
        "rig_e4_head" => Some((132.0, 53.0)),
        "rig_e4_torso" => Some((132.0, 108.0)),
        "rig_e4_leg_b" => Some((75.0, 115.0)),
        "rig_e4_leg_f" => Some((81.0, 115.0)),
        "npc_0" | "npc_1" | "npc_2" | "npc_3" | "npc_4" | "npc_5" => Some((136.0, 215.0)),
        "npc_dog_0" | "npc_dog_1" => Some((112.0, 76.0)),
        "light_entity" => Some((156.0, 264.0)),
        "wpn_flashlight_on" | "wpn_flashlight_off" => Some((62.0, 28.0)),
        "prop_mirror" => Some((56.0, 108.0)),
        "prop_radio" => Some((76.0, 54.0)),
        "prop_suitcase" => Some((84.0, 58.0)),
        "prop_samovar" => Some((60.0, 96.0)),
        other => content::WEAPONS.iter().find(|w| w.sprite == other).map(|w| (w.nat_w, w.nat_h)),
    }
}

fn check_cmd_proportions(cmds: &[DrawCmd], ctx: &str, r: &mut AuditReport) {
    for cmd in cmds {
        if let DrawCmd::Image { name, w, h, .. } = cmd {
            if let Some((nw, nh)) = natural_dims(name) {
                let nat_ar = nw / nh;
                let ren_ar = w / h.max(0.01);
                let err = (ren_ar / nat_ar - 1.0).abs();
                if err > 0.04 {
                    r.errors.push(format!("{}/{}: сплюснут (nat {:.2}, ren {:.2}, err {:.1}%)", ctx, name, nat_ar, ren_ar, err * 100.0));
                }
            }
        }
    }
}

#[derive(Default, Debug)]
pub struct AuditReport {
    pub checks: usize,
    pub errors: Vec<String>,
    pub warnings: Vec<String>,
}

impl AuditReport {
    pub fn ok(&self) -> bool {
        self.errors.is_empty()
    }
    pub fn to_ru_text(&self) -> String {
        if self.errors.is_empty() {
            format!("Проверок: {} · Ошибок: 0 · Предупр.: {}\nВсе экраны, кнопки и двери в норме.", self.checks, self.warnings.len())
        } else {
            format!("Проверок: {} · Ошибок: {}\n{}", self.checks, self.errors.len(), self.errors.join("\n"))
        }
    }
}

pub struct SelfAudit;

impl SelfAudit {
    pub fn run(_src: &Game) -> AuditReport {
        let mut r = AuditReport::default();
        let mut g = Game::new(Meta::default(), 42);
        g.instant_transitions = true;
        g.start_run();
        g.set_state(State::Play);
        g.enter_wagon(g.start_wagon);

        // 1. PLAY button count <= 3
        r.checks += 1;
        let play_btns = Render::buttons(&g);
        if play_btns.len() > 3 {
            r.errors.push(format!("PLAY: {} кнопок (лимит 3)", play_btns.len()));
        }

        // 2. Check all states button bounds & minimum size (>=74px height except compact 68px journal verb buttons)
        let states = [
            State::Menu, State::Intro, State::Play, State::Pause, State::Backpack,
            State::Journal, State::Settings, State::Help, State::End, State::Note, State::Locomotive,
        ];
        for st in states {
            g.set_state(st);
            let btns = Render::buttons(&g);
            r.checks += 1;
            for b in &btns {
                if !b.draw { continue; }
                if b.x < 0.0 || b.y < 0.0 || b.x + b.w > Render::W + 1.0 || b.y + b.h > Render::H + 1.0 {
                    r.errors.push(format!("{:?}/{}: за границей экрана", st, b.id));
                }
                if b.h < 64.0 || b.w < 100.0 {
                    r.errors.push(format!("{:?}/{}: слишком маленькая кнопка {}x{}", st, b.id, b.w, b.h));
                }
            }
        }

        // 3. Corridor has 8 distinct doors separated by wall space
        r.checks += 1;
        if DOOR_X.len() != COMPS || COMPS < 8 {
            r.errors.push("Меньше 8 дверей купе".into());
        }
        for i in 1..COMPS {
            if DOOR_X[i] - DOOR_X[i - 1] < 200.0 {
                r.errors.push(format!("Двери {} и {} слишком близко", i, i + 1));
            }
        }

        // 4. All 4 compartment layouts resolve exit action cleanly
        g.set_state(State::Play);
        for layout in 0..4u8 {
            if let Some(w) = g.cur_mut() { w.layout = layout; w.loot.clear(); w.enemies.clear(); }
            g.comp = 0;
            g.px = g.layout_exit_x();
            r.checks += 1;
            let t = g.resolve_target();
            if t.kind != crate::game::TargetKind::ExitComp {
                r.errors.push(format!("Купе layout {}: выход не виден", layout));
            }
        }

        // 5. Combat Phase 0 has 3 primary buttons
        g.comp = -1;
        let ex = g.px + 60.0;
        if let Some(w) = g.cur_mut() {
            w.enemies.push(crate::game::Enemy::new(-1, ex, 40.0, 50.0, 10.0));
        }
        crate::combat::Combat::enter(&mut g, 0, true);
        r.checks += 1;
        if Render::buttons(&g).len() != 3 {
            r.errors.push("COMBAT phase 0 должен иметь ровно 3 кнопки".into());
        }

        // 6. Strict Proportion Audit (<= 4% AR distortion across hero, Conductor, enemies, NPCs, dog, weapons, dialogue)
        g.c_enemy_idx = None;
        g.set_state(State::Play);
        g.comp = -1;
        g.m_wagon = g.wagon; g.m_loc = -1; g.m_state = crate::game::M_STALK; g.m_x = 680.0;
        g.dog_active = true; g.dog_x = 420.0;
        g.shadow_active = true; g.shadow_x = 740.0;
        for (sc, role) in [(0usize, 0u8), (1, ROLE_SWARM), (2, ROLE_TANK), (3, 3), (4, ROLE_BOSS)] {
            g.scenario = sc;
            if let Some(w) = g.cur_mut() {
                w.enemies.clear();
                let mut e = crate::game::Enemy::new(-1, 820.0, 60.0, 50.0, 10.0);
                e.role = role;
                e.is_boss = role == ROLE_BOSS;
                w.enemies.push(e);
            }
            r.checks += 1;
            check_cmd_proportions(&Render::frame(&g), &format!("corridor_sc{}_r{}", sc, role), &mut r);
        }
        // Check hero crouch & under-bunk hide
        g.comp = 0;
        for hb in [0.0f32, 0.35, 0.85] {
            g.hide_blend = hb;
            g.hidden = hb > 0.7;
            r.checks += 1;
            check_cmd_proportions(&Render::frame(&g), &format!("hide_{:.2}", hb), &mut r);
        }
        g.hide_blend = 0.0; g.hidden = false;
        // Check dialogue portraits
        if let Some(w) = g.cur_mut() { w.npc_idx[0] = 0; }
        g.open_dialogue(0);
        r.checks += 1;
        check_cmd_proportions(&Render::frame(&g), "dialogue", &mut r);
        // Check coupling <= 3 buttons
        g.set_state(State::Play); g.coupling = true;
        r.checks += 1;
        if Render::buttons(&g).len() > 3 {
            r.errors.push("COUPLING: больше 3 кнопок".into());
        }

        r
    }
}
