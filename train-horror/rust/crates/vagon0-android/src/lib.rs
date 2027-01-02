//! Android `cdylib` (`libvagon0.so`) exposing raw `extern "C"` JNI entrypoints to the slim
//! Java `MainActivity` wrapper. All game logic, input routing, rendering (GLES2 with
//! software fallback), and procedural audio synthesis (AAudio) execute 100% in Rust.

use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::ptr;
use std::sync::{Arc, Mutex, OnceLock};

use vagon0_core::{ActionSink, Btn, Game, InputRouter, Meta, Render, SoundSynth, State};
use vagon0_gfx::{ImageRgba, SoftwareRenderer};
#[cfg(target_os = "android")]
use vagon0_gfx::{aaudio::AAudioOutput, gles::GlesRenderer};

// Minimal JNIEnv vtable offsets (standard Android / Oracle JNI spec)
type JniEnv = *const *const *const c_void;
type JObject = *mut c_void;
type JString = *mut c_void;

#[cfg(target_os = "android")]
#[repr(C)]
struct ANativeWindowBuffer {
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    bits: *mut u8,
    reserved: [u32; 6],
}

#[cfg(target_os = "android")]
const WINDOW_FORMAT_RGBA_8888: i32 = 1;

#[cfg(target_os = "android")]
#[link(name = "android")]
extern "C" {
    fn ANativeWindow_fromSurface(env: JniEnv, surface: JObject) -> *mut c_void;
    fn ANativeWindow_release(win: *mut c_void);
    fn ANativeWindow_getWidth(win: *mut c_void) -> i32;
    fn ANativeWindow_getHeight(win: *mut c_void) -> i32;
    fn ANativeWindow_setBuffersGeometry(win: *mut c_void, width: i32, height: i32, format: i32) -> i32;
    fn ANativeWindow_lock(win: *mut c_void, out_buf: *mut ANativeWindowBuffer, bounds: *mut c_void) -> i32;
    fn ANativeWindow_unlockAndPost(win: *mut c_void) -> i32;
    fn AAssetManager_fromJava(env: JniEnv, asset_mgr: JObject) -> *mut c_void;
    fn AAssetManager_open(mgr: *mut c_void, filename: *const c_char, mode: c_int) -> *mut c_void;
    fn AAsset_getLength(asset: *mut c_void) -> i32;
    fn AAsset_read(asset: *mut c_void, buf: *mut c_void, count: usize) -> i32;
    fn AAsset_close(asset: *mut c_void);
}

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_print(prio: i32, tag: *const c_char, fmt: *const c_char, ...) -> i32;
}

unsafe fn jstring_to_string(env: JniEnv, s: JString) -> String {
    if env.is_null() || s.is_null() {
        return String::new();
    }
    let get_utf: extern "C" fn(JniEnv, JString, *mut u8) -> *const c_char =
        std::mem::transmute((*env).add(169).read());
    let rel_utf: extern "C" fn(JniEnv, JString, *const c_char) =
        std::mem::transmute((*env).add(170).read());
    let p = get_utf(env, s, ptr::null_mut());
    if p.is_null() {
        return String::new();
    }
    let out = CStr::from_ptr(p).to_string_lossy().into_owned();
    rel_utf(env, s, p);
    out
}

unsafe fn string_to_jstring(env: JniEnv, s: &str) -> JString {
    if env.is_null() {
        return ptr::null_mut();
    }
    let new_utf: extern "C" fn(JniEnv, *const c_char) -> JString =
        std::mem::transmute((*env).add(167).read());
    let c = CString::new(s.replace('\0', "")).unwrap_or_default();
    new_utf(env, c.as_ptr())
}

#[cfg(target_os = "android")]
unsafe fn read_asset(mgr: *mut c_void, path: &str) -> Option<Vec<u8>> {
    if mgr.is_null() { return None; }
    let c = CString::new(path).ok()?;
    let asset = AAssetManager_open(mgr, c.as_ptr(), 2 /* AASSET_MODE_BUFFER */);
    if asset.is_null() { return None; }
    let len = AAsset_getLength(asset).max(0) as usize;
    let mut buf = vec![0u8; len];
    let mut read_total = 0usize;
    while read_total < len {
        let n = AAsset_read(asset, buf.as_mut_ptr().add(read_total) as *mut c_void, len - read_total);
        if n <= 0 { break; }
        read_total += n as usize;
    }
    AAsset_close(asset);
    buf.truncate(read_total);
    Some(buf)
}

const ASSET_NAMES: &[&str] = &[
    "bg_menu_keyart", "bg_corridor",
    "bg_corr_sleeper", "bg_corr_frozen", "bg_corr_flooded", "bg_corr_dining", "bg_corr_mail", "bg_corr_burnt",
    "bg_corr_hospital", "bg_corr_prison", "bg_corr_circus", "bg_corr_kids", "bg_corr_chapel", "bg_corr_library",
    "bg_corr_greenhouse", "bg_corr_morgue", "bg_corr_barracks", "bg_corr_theatre", "bg_corr_bathhouse", "bg_corr_lab",
    "bg_corr_wedding", "bg_corr_boiler", "bg_corr_luxury", "bg_corr_platzkart", "bg_corr_silence", "bg_corr_dream",
    "bg_compartment", "bg_comp_kid", "bg_comp_wedding", "bg_comp_military", "bg_comp_burnt",
    "bg_comp_coupe_alt", "bg_comp_lounge",
    "bg_comp_hospital", "bg_comp_prison", "bg_comp_chapel", "bg_comp_library", "bg_comp_morgue", "bg_comp_luxury",
    "bg_smoking", "bg_coupling", "bg_locomotive",
    "logo", "paper_scroll", "journal_book", "screamer_face", "light_entity",
    "prop_mirror", "prop_radio", "prop_suitcase", "prop_samovar",
    "door_leaf",
    "door_leaf_sleeper", "door_leaf_frozen", "door_leaf_flooded", "door_leaf_dining", "door_leaf_mail", "door_leaf_burnt",
    "door_leaf_hospital", "door_leaf_prison", "door_leaf_circus", "door_leaf_kids", "door_leaf_chapel", "door_leaf_library",
    "door_leaf_greenhouse", "door_leaf_morgue", "door_leaf_barracks", "door_leaf_theatre", "door_leaf_bathhouse", "door_leaf_lab",
    "door_leaf_wedding", "door_leaf_boiler", "door_leaf_luxury", "door_leaf_platzkart", "door_leaf_silence", "door_leaf_dream",
    "npc_0", "npc_1", "npc_2", "npc_3", "npc_4", "npc_5", "npc_dog_0", "npc_dog_1",
    "rig_hero_head", "rig_hero_torso", "rig_hero_arm", "rig_hero_leg_b", "rig_hero_leg_f",
    "rig_hero_idle_legs", "rig_hero_scarf", "rig_hero_under",
    "rig_cond_head", "rig_cond_torso", "rig_cond_arm", "rig_cond_leg_b", "rig_cond_leg_f", "rig_cond_lantern",
    "rig_e0_head", "rig_e0_torso", "rig_e0_leg_b", "rig_e0_leg_f", "rig_e0_arm",
    "rig_e1_head", "rig_e1_torso", "rig_e1_leg_b", "rig_e1_leg_f", "rig_e1_arm",
    "rig_e2_head", "rig_e2_torso", "rig_e2_leg_b", "rig_e2_leg_f", "rig_e2_arm",
    "rig_e3_head", "rig_e3_torso", "rig_e3_leg_b", "rig_e3_leg_f", "rig_e3_arm",
    "rig_e4_head", "rig_e4_torso", "rig_e4_leg_b", "rig_e4_leg_f", "rig_e4_arm",
    "enemy0_0", "enemy0_1", "enemy1_0", "enemy1_1", "enemy2_0", "enemy2_1",
    "enemy3_0", "enemy3_1", "enemy4_0", "enemy4_1",
    "wpn_fist", "wpn_pipe", "wpn_axe", "wpn_knife", "wpn_wrench", "wpn_bottle",
    "wpn_brick", "wpn_chain", "wpn_ext", "wpn_fork", "wpn_glass", "wpn_hammer",
    "wpn_rod", "wpn_sabre", "wpn_scissors", "wpn_sickle", "wpn_torch", "wpn_whip",
    "wpn_crowbar", "wpn_poker", "wpn_scalpel", "wpn_hook",
    "wpn_gun", "wpn_revolver", "wpn_rifle", "wpn_crossbow",
    "wpn_flashlight_on", "wpn_flashlight_off",
];

struct AndroidSink {
    press: Option<(String, bool)>,
    ripples: Vec<(f32, f32, u32)>,
}

impl ActionSink for AndroidSink {
    fn on_button_press(&mut self, id: &str, btn: &Btn) {
        self.press = Some((id.to_string(), btn.disabled));
    }
    fn on_ripple(&mut self, x: f32, y: f32, color: u32) {
        self.ripples.push((x, y, color));
    }
}

struct Engine {
    game: Game,
    router: InputRouter,
    synth: Arc<Mutex<SoundSynth>>,
    win_w: i32,
    win_h: i32,
    cached_images: Vec<(String, ImageRgba)>,
    font_sans: Vec<u8>,
    font_serif: Vec<u8>,
    font_serif_bold: Vec<u8>,
    sw: Option<SoftwareRenderer>,
    #[cfg(target_os = "android")]
    gles: Option<GlesRenderer>,
    #[cfg(target_os = "android")]
    native_win: *mut c_void,
    #[cfg(target_os = "android")]
    audio: Option<AAudioOutput>,
}

unsafe impl Send for Engine {}

static ENGINE: OnceLock<Mutex<Engine>> = OnceLock::new();

fn engine() -> &'static Mutex<Engine> {
    ENGINE.get_or_init(|| {
        Mutex::new(Engine {
            game: Game::new(Meta::default(), 0x5641_474F_4E30),
            router: InputRouter::new(),
            synth: Arc::new(Mutex::new(SoundSynth::new())),
            win_w: 1280,
            win_h: 720,
            cached_images: Vec::new(),
            font_sans: Vec::new(),
            font_serif: Vec::new(),
            font_serif_bold: Vec::new(),
            sw: None,
            #[cfg(target_os = "android")]
            gles: None,
            #[cfg(target_os = "android")]
            native_win: ptr::null_mut(),
            #[cfg(target_os = "android")]
            audio: None,
        })
    })
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeInit(
    env: JniEnv,
    _obj: JObject,
    asset_mgr: JObject,
    meta_str: JString,
    run_str: JString,
    seed: i64,
) {
    let meta_s = unsafe { jstring_to_string(env, meta_str) };
    let run_s = unsafe { jstring_to_string(env, run_str) };
    let mut e = engine().lock().unwrap();
    let meta = Meta::parse(&meta_s);
    e.game = Game::new(meta, seed as u64);
    if !run_s.is_empty() {
        e.game.restore_run(&run_s);
    }

    #[cfg(target_os = "android")]
    unsafe {
        let mgr = AAssetManager_fromJava(env, asset_mgr);
        if e.cached_images.is_empty() && !mgr.is_null() {
            for &name in ASSET_NAMES {
                if let Some(bytes) = read_asset(mgr, &format!("{}.png", name)) {
                    if let Some(img) = ImageRgba::decode_png(&bytes) {
                        e.cached_images.push((name.to_string(), img));
                    }
                }
            }
            if let Some(b) = read_asset(mgr, "fonts/RobotoStatic-Regular.ttf") { e.font_sans = b; }
            if let Some(b) = read_asset(mgr, "fonts/NotoSerif-Regular.ttf") { e.font_serif = b; }
            if let Some(b) = read_asset(mgr, "fonts/NotoSerif-Bold.ttf") { e.font_serif_bold = b; }
            let tag = CString::new("VAGON0").unwrap();
            let fmt = CString::new("Rust engine initialized: %d assets loaded").unwrap();
            __android_log_print(4, tag.as_ptr(), fmt.as_ptr(), e.cached_images.len() as i32);
        }
    }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeSurfaceCreated(
    env: JniEnv,
    _obj: JObject,
    surface: JObject,
) {
    #[cfg(target_os = "android")]
    unsafe {
        let mut e = engine().lock().unwrap();
        e.gles = None;
        if !e.native_win.is_null() {
            ANativeWindow_release(e.native_win);
            e.native_win = ptr::null_mut();
        }
        let win = ANativeWindow_fromSurface(env, surface);
        if win.is_null() { return; }
        let w = ANativeWindow_getWidth(win).max(1);
        let h = ANativeWindow_getHeight(win).max(1);
        e.native_win = win;
        e.win_w = w;
        e.win_h = h;
        if let Some(mut gl) = GlesRenderer::new(win, w, h) {
            gl.load_fonts(&e.font_sans, &e.font_serif, &e.font_serif_bold);
            for (name, img) in &e.cached_images {
                gl.upload_image(name, img);
            }
            e.sw = None;
            e.gles = Some(gl);
        } else {
            // Automatic software-renderer fallback for GPUs where EGL/GLES2 fails.
            let mut sw = SoftwareRenderer::new(1280, 720);
            if !e.font_sans.is_empty() { sw.load_font_sans(&e.font_sans); }
            if !e.font_serif.is_empty() { sw.load_font_serif(&e.font_serif); }
            if !e.font_serif_bold.is_empty() { sw.load_font_serif_bold(&e.font_serif_bold); }
            for (name, img) in &e.cached_images {
                sw.images.insert(name.clone(), img.clone());
            }
            let _ = ANativeWindow_setBuffersGeometry(win, 1280, 720, WINDOW_FORMAT_RGBA_8888);
            e.sw = Some(sw);
        }
    }
    #[cfg(not(target_os = "android"))]
    let _ = (env, surface);
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeSurfaceChanged(
    _env: JniEnv,
    _obj: JObject,
    w: i32,
    h: i32,
) {
    let mut e = engine().lock().unwrap();
    let nw = w.max(1);
    let nh = h.max(1);
    e.win_w = nw;
    e.win_h = nh;
    #[cfg(target_os = "android")]
    if let Some(gl) = e.gles.as_mut() {
        gl.win_w = nw;
        gl.win_h = nh;
    }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeSurfaceDestroyed(_env: JniEnv, _obj: JObject) {
    #[cfg(target_os = "android")]
    unsafe {
        let mut e = engine().lock().unwrap();
        e.gles = None;
        if !e.native_win.is_null() {
            ANativeWindow_release(e.native_win);
            e.native_win = ptr::null_mut();
        }
    }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeResume(_env: JniEnv, _obj: JObject) {
    let mut e = engine().lock().unwrap();
    #[cfg(target_os = "android")]
    if e.audio.is_none() {
        e.audio = AAudioOutput::start(Arc::clone(&e.synth));
    }
    if let Ok(mut s) = e.synth.lock() {
        e.game.sync_audio(&mut s);
    };
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativePause(_env: JniEnv, _obj: JObject) {
    let mut e = engine().lock().unwrap();
    let e_ref = &mut *e;
    e_ref.router.on_cancel(&mut e_ref.game);
    #[cfg(target_os = "android")]
    if let Some(mut a) = e_ref.audio.take() {
        a.stop();
    }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeTouch(
    _env: JniEnv,
    _obj: JObject,
    action: i32,
    pid: i32,
    raw_x: f32,
    raw_y: f32,
) -> i32 {
    let mut e = engine().lock().unwrap();
    let scale = (e.win_w as f32 / Render::W).min(e.win_h as f32 / Render::H).max(0.001);
    let ox = (e.win_w as f32 - Render::W * scale) * 0.5;
    let oy = (e.win_h as f32 - Render::H * scale) * 0.5;
    let vx = ((raw_x - ox) / scale).clamp(0.0, Render::W);
    let vy = ((raw_y - oy) / scale).clamp(0.0, Render::H);
    let e_ref = &mut *e;
    match action {
        0 => {
            let mut sink = AndroidSink { press: None, ripples: Vec::new() };
            e_ref.router.on_pointer_down(&mut e_ref.game, pid, vx, vy, &mut sink);
            for (rx, ry, rc) in sink.ripples {
                e_ref.game.add_ripple(rx, ry, rc);
            }
            if let Some((id, dis)) = sink.press {
                if dis {
                    e_ref.game.explain_disabled(&id);
                } else {
                    e_ref.game.handle_button(&id);
                }
            }
        }
        1 => e_ref.router.on_pointer_move(&mut e_ref.game, pid, vx, vy),
        2 => e_ref.router.on_pointer_up(&mut e_ref.game, pid),
        _ => e_ref.router.on_cancel(&mut e_ref.game),
    }
    let vib = if e_ref.game.meta.vibrate { e_ref.game.vibrate_ms } else { 0 };
    e_ref.game.vibrate_ms = 0;
    let dirty = if e_ref.game.save_dirty { 1 } else { 0 };
    (vib.max(0).min(1000) << 1) | dirty
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeBack(_env: JniEnv, _obj: JObject) -> i32 {
    let mut e = engine().lock().unwrap();
    match e.game.state {
        State::Note => { e.game.close_note(); 1 }
        State::Play => { e.game.toggle_pause(); 1 }
        State::Pause => { e.game.toggle_pause(); 1 }
        State::Dialogue => { e.game.active_npc_comp = -1; e.game.set_state(State::Play); 1 }
        State::Help | State::Journal | State::Backpack | State::Settings => { e.game.handle_button("back"); 1 }
        State::Photo => { e.game.handle_button("photo_exit"); 1 }
        State::Intro => { e.game.set_state(State::Menu); 1 }
        State::Combat | State::Suicide | State::Locomotive => 1,
        _ => 0,
    }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeFrame(_env: JniEnv, _obj: JObject, dt: f32) -> i32 {
    let mut e = engine().lock().unwrap();
    let e_ref = &mut *e;
    let safe_dt = dt.clamp(0.001, 0.05);
    e_ref.router.tick_move(&mut e_ref.game, safe_dt);
    e_ref.game.tick(safe_dt);
    if let Ok(mut s) = e_ref.synth.lock() {
        e_ref.game.sync_audio(&mut s);
        for id in e_ref.game.sounds.drain(..) {
            s.play(&id);
        }
    } else {
        e_ref.game.sounds.clear();
    }
    let cmds = Render::frame(&e_ref.game);
    #[cfg(target_os = "android")]
    if let Some(gl) = e_ref.gles.as_mut() {
        gl.render_frame(&cmds);
    } else if let Some(sw) = e_ref.sw.as_mut() {
        if !e_ref.native_win.is_null() {
            sw.render_cmds(&cmds);
            unsafe {
                let mut buf = ANativeWindowBuffer { width: 0, height: 0, stride: 0, format: 0, bits: ptr::null_mut(), reserved: [0; 6] };
                if ANativeWindow_lock(e_ref.native_win, &mut buf, ptr::null_mut()) == 0 && !buf.bits.is_null() {
                    let copy_w = (buf.width.max(0) as usize).min(sw.w);
                    let copy_h = (buf.height.max(0) as usize).min(sw.h);
                    let stride_b = buf.stride.max(0) as usize * 4;
                    let src_stride = sw.w * 4;
                    for row in 0..copy_h {
                        ptr::copy_nonoverlapping(
                            sw.fb.as_ptr().add(row * src_stride),
                            buf.bits.add(row * stride_b),
                            copy_w * 4,
                        );
                    }
                    let _ = ANativeWindow_unlockAndPost(e_ref.native_win);
                }
            }
        }
    }
    let vib = if e_ref.game.meta.vibrate { e_ref.game.vibrate_ms } else { 0 };
    e_ref.game.vibrate_ms = 0;
    let dirty = if e_ref.game.save_dirty { 1 } else { 0 };
    (vib.max(0).min(1000) << 1) | dirty
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeExportMeta(env: JniEnv, _obj: JObject) -> JString {
    let e = engine().lock().unwrap();
    unsafe { string_to_jstring(env, &e.game.meta.serialize()) }
}

#[no_mangle]
pub extern "C" fn Java_com_danil_trainhorror_MainActivity_nativeExportRun(env: JniEnv, _obj: JObject) -> JString {
    let mut e = engine().lock().unwrap();
    e.game.save_dirty = false;
    unsafe { string_to_jstring(env, &e.game.serialize_run()) }
}
