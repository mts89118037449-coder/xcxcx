//! Native Android AAudio (API 26+) real-time PCM callback driving `vagon0_core::SoundSynth`.

use std::ffi::c_void;
use std::ptr;
use std::sync::{Arc, Mutex};

use vagon0_core::audio::SAMPLE_RATE;
use vagon0_core::SoundSynth;

const AAUDIO_DIRECTION_OUTPUT: i32 = 0;
const AAUDIO_FORMAT_PCM_I16: i32 = 1;
const AAUDIO_PERFORMANCE_MODE_LOW_LATENCY: i32 = 12;
const AAUDIO_CALLBACK_RESULT_CONTINUE: i32 = 0;

type DataCallback = extern "C" fn(*mut c_void, *mut c_void, *mut c_void, i32) -> i32;

#[link(name = "aaudio")]
extern "C" {
    fn AAudio_createStreamBuilder(builder: *mut *mut c_void) -> i32;
    fn AAudioStreamBuilder_setDirection(builder: *mut c_void, dir: i32);
    fn AAudioStreamBuilder_setSampleRate(builder: *mut c_void, sr: i32);
    fn AAudioStreamBuilder_setChannelCount(builder: *mut c_void, ch: i32);
    fn AAudioStreamBuilder_setFormat(builder: *mut c_void, fmt: i32);
    fn AAudioStreamBuilder_setPerformanceMode(builder: *mut c_void, mode: i32);
    fn AAudioStreamBuilder_setDataCallback(builder: *mut c_void, cb: DataCallback, user: *mut c_void);
    fn AAudioStreamBuilder_openStream(builder: *mut c_void, stream: *mut *mut c_void) -> i32;
    fn AAudioStreamBuilder_delete(builder: *mut c_void) -> i32;
    fn AAudioStream_requestStart(stream: *mut c_void) -> i32;
    fn AAudioStream_requestStop(stream: *mut c_void) -> i32;
    fn AAudioStream_close(stream: *mut c_void) -> i32;
}

extern "C" fn audio_cb(_stream: *mut c_void, user: *mut c_void, data: *mut c_void, frames: i32) -> i32 {
    if user.is_null() || data.is_null() || frames <= 0 {
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    let synth_arc = unsafe { &*(user as *const Arc<Mutex<SoundSynth>>) };
    let buf = unsafe { std::slice::from_raw_parts_mut(data as *mut i16, frames as usize) };
    if let Ok(mut s) = synth_arc.try_lock() {
        s.fill_pcm_i16(buf);
    } else {
        buf.fill(0);
    }
    AAUDIO_CALLBACK_RESULT_CONTINUE
}

pub struct AAudioOutput {
    stream: *mut c_void,
    user_box: *mut Arc<Mutex<SoundSynth>>,
}

unsafe impl Send for AAudioOutput {}

impl AAudioOutput {
    pub fn start(synth: Arc<Mutex<SoundSynth>>) -> Option<Self> {
        unsafe {
            let mut builder = ptr::null_mut();
            if AAudio_createStreamBuilder(&mut builder) != 0 || builder.is_null() {
                return None;
            }
            let user_box = Box::into_raw(Box::new(synth));
            AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
            AAudioStreamBuilder_setSampleRate(builder, SAMPLE_RATE as i32);
            AAudioStreamBuilder_setChannelCount(builder, 1);
            AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
            AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
            AAudioStreamBuilder_setDataCallback(builder, audio_cb, user_box as *mut c_void);

            let mut stream = ptr::null_mut();
            let rc = AAudioStreamBuilder_openStream(builder, &mut stream);
            AAudioStreamBuilder_delete(builder);
            if rc != 0 || stream.is_null() {
                let _ = Box::from_raw(user_box);
                return None;
            }
            AAudioStream_requestStart(stream);
            Some(Self { stream, user_box })
        }
    }

    pub fn stop(&mut self) {
        unsafe {
            if !self.stream.is_null() {
                AAudioStream_requestStop(self.stream);
                AAudioStream_close(self.stream);
                self.stream = ptr::null_mut();
            }
            if !self.user_box.is_null() {
                let _ = Box::from_raw(self.user_box);
                self.user_box = ptr::null_mut();
            }
        }
    }
}

impl Drop for AAudioOutput {
    fn drop(&mut self) {
        self.stop();
    }
}
