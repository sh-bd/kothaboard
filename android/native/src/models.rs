use crate::jvm::{or_throw, strings, text};
use jni::JNIEnv;
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jint, jlong};
use kothaboard_core::{catalog::PACKS, language, store::Store};
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::os::fd::FromRawFd;
use std::path::Path;

// What a file is installed as; the numbers match Kotlin.
const VAD: jint = 0;
const BUILTIN: jint = 1;

const LANGUAGE_SEPARATOR: &str = "+";

fn open(env: &mut JNIEnv, root: &JString) -> Result<Store, String> {
    Ok(Store::open(Path::new(&text(env, root)?)))
}

// Takes ownership of the descriptor. A negative length means "to the end".
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_install<'a>(
    mut env: JNIEnv<'a>, _: JClass, root: JString, kind: jint, fd: jint, offset: jlong, length: jlong,
) -> JObjectArray<'a> {
    // SAFETY: Kotlin detached this descriptor for us.
    let mut file = unsafe { File::from_raw_fd(fd) };
    let result = (|| {
        let store = open(&mut env, &root)?;
        if offset > 0 {
            file.seek(SeekFrom::Start(offset as u64)).map_err(|e| e.to_string())?;
        }
        let source = file.take(u64::try_from(length).unwrap_or(u64::MAX));
        let languages = match kind {
            VAD => store.install_vad(source).map(|_| Vec::new()),
            BUILTIN => store.install_builtin(source),
            _ => store.import(source),
        }?;
        strings(&mut env, &languages)
    })();
    or_throw(&mut env, result).unwrap_or_default()
}

// Four strings per model: path, languages, bytes, built-in.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_models<'a>(
    mut env: JNIEnv<'a>, _: JClass, root: JString,
) -> JObjectArray<'a> {
    let result = open(&mut env, &root).and_then(|store| {
        let fields: Vec<String> = store
            .models()
            .into_iter()
            .flat_map(|m| {
                let languages = m.languages.join(LANGUAGE_SEPARATOR);
                [m.path.to_string_lossy().into_owned(), languages, m.bytes.to_string(), m.builtin.to_string()]
            })
            .collect();
        strings(&mut env, &fields)
    });
    or_throw(&mut env, result).unwrap_or_default()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_remove(
    mut env: JNIEnv, _: JClass, root: JString, path: JString,
) {
    let result = open(&mut env, &root).and_then(|store| {
        let path = text(&mut env, &path)?;
        store.remove(Path::new(&path)).map_err(|e| e.to_string())
    });
    or_throw(&mut env, result);
}

// Two strings per suggested model: url, languages.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_catalog<'a>(
    mut env: JNIEnv<'a>, _: JClass,
) -> JObjectArray<'a> {
    let fields: Vec<String> = PACKS.iter().flat_map(|p| [p.url(), p.languages.join(LANGUAGE_SEPARATOR)]).collect();
    let result = strings(&mut env, &fields);
    or_throw(&mut env, result).unwrap_or_default()
}

// The ten digits in one string, then stop, comma, question mark and currency sign.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sh_1bd_kothaboard_core_Native_symbols<'a>(
    mut env: JNIEnv<'a>, _: JClass, code: JString,
) -> JObjectArray<'a> {
    let result = text(&mut env, &code).and_then(|code| {
        let s = language::symbols(&code);
        let digits: String = (0..10).map(|n| s.digit(n)).collect();
        strings(&mut env, &[digits, s.stop.into(), s.comma.into(), s.question.into(), s.currency.into()])
    });
    or_throw(&mut env, result).unwrap_or_default()
}
