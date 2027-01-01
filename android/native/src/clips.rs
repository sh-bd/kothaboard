use crate::jvm::{or_throw, strings, text};
use jni::JNIEnv;
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jlong};
use kothaboard_core::clips::Clips;
use std::io;
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

// Runs the change on the clip with the given text.
fn change(env: &mut JNIEnv, file: &JString, clip: &JString, change: impl FnOnce(Clips, &str) -> io::Result<()>) {
    let result = (|| {
        let clips = Clips::open(Path::new(&text(env, file)?));
        change(clips, &text(env, clip)?).map_err(|e| e.to_string())
    })();
    or_throw(env, result);
}

// Two strings per clip: text, pinned.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_clips<'a>(
    mut env: JNIEnv<'a>, _: JClass, file: JString,
) -> JObjectArray<'a> {
    let result = text(&mut env, &file).and_then(|file| {
        let clips = Clips::open(Path::new(&file)).list(now()).map_err(|e| e.to_string())?;
        let fields: Vec<String> = clips.into_iter().flat_map(|c| [c.text, c.pinned.to_string()]).collect();
        strings(&mut env, &fields)
    });
    or_throw(&mut env, result).unwrap_or_default()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_addClip(
    mut env: JNIEnv, _: JClass, file: JString, clip: JString, time: jlong,
) {
    change(&mut env, &file, &clip, |clips, text| clips.add(text, time.max(0) as u64, now()));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_pinClip(
    mut env: JNIEnv, _: JClass, file: JString, clip: JString, pinned: jboolean,
) {
    change(&mut env, &file, &clip, |clips, text| clips.pin(text, pinned != 0, now()));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_removeClip(
    mut env: JNIEnv, _: JClass, file: JString, clip: JString,
) {
    change(&mut env, &file, &clip, |clips, text| clips.remove(text, now()));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_clearClips(mut env: JNIEnv, _: JClass, file: JString) {
    let result = text(&mut env, &file)
        .and_then(|file| Clips::open(Path::new(&file)).clear(now()).map_err(|e| e.to_string()));
    or_throw(&mut env, result);
}
