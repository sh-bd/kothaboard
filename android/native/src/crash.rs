use crate::jvm::{or_throw, text};
use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use kothaboard_core::crash;

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_reportPanics(
    mut env: JNIEnv, _: JClass, file: JString, header: JString,
) {
    let result = (|| {
        crash::report_panics(text(&mut env, &file)?.into(), text(&mut env, &header)?);
        Ok(())
    })();
    or_throw(&mut env, result);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_nativeTrace<'a>(
    mut env: JNIEnv<'a>, _: JClass, tombstone: JByteArray,
) -> JString<'a> {
    let result = env
        .convert_byte_array(tombstone)
        .and_then(|bytes| env.new_string(crash::native_trace(&bytes)))
        .map_err(|e| e.to_string());
    or_throw(&mut env, result).unwrap_or_default()
}
