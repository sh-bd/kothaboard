use crate::jvm::{or_throw, text};
use jni::objects::{GlobalRef, JClass, JObject, JShortArray, JString, JValue};
use jni::sys::{jfloat, jint, jlong};
use jni::{JNIEnv, JavaVM};
use kothaboard_core::{dictation::{Dictation, Signal}, store::Store};
use std::path::Path;

const LOCAL_REFERENCES: i32 = 8;

// SAFETY: Kotlin never uses a handle after destroy, and every call only sends to a channel.
unsafe fn dictation<'a>(handle: jlong) -> &'a Dictation {
    unsafe { &*(handle as *const Dictation) }
}

// Calls the Kotlin listener from the dictation thread.
fn deliver(vm: &JavaVM, listener: &GlobalRef, signal: &Signal) -> jni::errors::Result<()> {
    let mut env = vm.attach_current_thread_permanently()?;
    let result = env.with_local_frame(LOCAL_REFERENCES, |env| -> jni::errors::Result<()> {
        match signal {
            Signal::Text { run, committed, partial } => {
                let committed = env.new_string(committed)?;
                let partial = partial.as_ref().map(|p| env.new_string(p)).transpose()?.unwrap_or_default();
                let arguments = [JValue::Long(*run as jlong), JValue::Object(&committed), JValue::Object(&partial)];
                env.call_method(listener, "onText", "(JLjava/lang/String;Ljava/lang/String;)V", &arguments)?;
            }
            Signal::Flushed { run } => {
                env.call_method(listener, "onFlushed", "(J)V", &[JValue::Long(*run as jlong)])?;
            }
            Signal::Stopped { run } => {
                env.call_method(listener, "onStopped", "(J)V", &[JValue::Long(*run as jlong)])?;
            }
            Signal::Failed { run, message } => {
                let message = env.new_string(message)?;
                let arguments = [JValue::Long(*run as jlong), JValue::Object(&message)];
                env.call_method(listener, "onFailed", "(JLjava/lang/String;)V", &arguments)?;
            }
        }
        Ok(())
    });
    if result.is_err() {
        let _ = env.exception_clear();
    }
    result
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_create(
    mut env: JNIEnv, _: JClass, root: JString, listener: JObject,
) -> jlong {
    let result = (|| {
        let store = Store::open(Path::new(&text(&mut env, &root)?));
        let vm = env.get_java_vm().map_err(|e| e.to_string())?;
        let listener = env.new_global_ref(listener).map_err(|e| e.to_string())?;
        Ok(Dictation::new(store, move |signal| drop(deliver(&vm, &listener, &signal))))
    })();
    or_throw(&mut env, result).map_or(0, |dictation| Box::into_raw(Box::new(dictation)) as jlong)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_start(
    mut env: JNIEnv, _: JClass, handle: jlong, run: jlong, language: JString,
) {
    let result = text(&mut env, &language).map(|language| unsafe { dictation(handle) }.start(run as u64, language));
    or_throw(&mut env, result);
}

// Returns the loudness of the chunk, 0 to 1.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_push(
    mut env: JNIEnv, _: JClass, handle: jlong, pcm: JShortArray, count: jint,
) -> jfloat {
    let mut samples = vec![0i16; count.max(0) as usize];
    let result = env.get_short_array_region(&pcm, 0, &mut samples).map_err(|e| e.to_string());
    or_throw(&mut env, result).map_or(0.0, |_| unsafe { dictation(handle) }.push(&samples))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_flush(
    mut env: JNIEnv, _: JClass, handle: jlong, run: jlong, language: JString,
) {
    let result = text(&mut env, &language)
        .map(|language| unsafe { dictation(handle) }.flush(run as u64, language));
    or_throw(&mut env, result);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_stop(_: JNIEnv, _: JClass, handle: jlong, run: jlong) {
    unsafe { dictation(handle) }.stop(run as u64);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_cancel(_: JNIEnv, _: JClass, handle: jlong) {
    unsafe { dictation(handle) }.cancel();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_unload(_: JNIEnv, _: JClass, handle: jlong) {
    unsafe { dictation(handle) }.unload();
}

// The dictation thread ends by itself once its command channel closes.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_destroy(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: made by create, and destroyed once.
    drop(unsafe { Box::from_raw(handle as *mut Dictation) });
}
