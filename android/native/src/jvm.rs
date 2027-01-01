use jni::JNIEnv;
use jni::objects::{JObject, JObjectArray, JString};

// Turns an error into a Java IOException, unless JNI already raised an exception.
pub fn or_throw<T>(env: &mut JNIEnv, result: Result<T, String>) -> Option<T> {
    result
        .map_err(|message| {
            if !env.exception_check().unwrap_or(false) {
                let _ = env.throw_new("java/io/IOException", message);
            }
        })
        .ok()
}

pub fn text(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value).map(Into::into).map_err(|e| e.to_string())
}

pub fn strings<'a>(env: &mut JNIEnv<'a>, values: &[String]) -> Result<JObjectArray<'a>, String> {
    let fill = |env: &mut JNIEnv<'a>| -> jni::errors::Result<JObjectArray<'a>> {
        let array = env.new_object_array(values.len() as i32, "java/lang/String", JObject::null())?;
        for (i, value) in values.iter().enumerate() {
            let value = env.new_string(value)?;
            env.set_object_array_element(&array, i as i32, &value)?;
            env.delete_local_ref(value)?;
        }
        Ok(array)
    };
    fill(env).map_err(|e| e.to_string())
}
