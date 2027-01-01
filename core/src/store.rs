use crate::engine::Engine;
use flate2::read::GzDecoder;
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};

const EXTENSION: &str = "tzf";
const SEPARATOR: char = '+';
const TEMPORARY: &str = "tmp";
const REMOVED: &str = "removed";
const GZIP_MAGIC: [u8; 2] = [0x1f, 0x8b];
// Far above any real model, so a broken or hostile archive cannot fill the storage.
const MAX_MODEL_BYTES: u64 = 128 << 20;

// Model files on disk. Each is named after its languages ("en+ru+uk.tzf"), so no index is needed.
pub struct Store {
    builtin: PathBuf,
    imported: PathBuf,
    vad: PathBuf,
}

pub struct Model {
    pub path: PathBuf,
    pub languages: Vec<String>,
    pub bytes: u64,
    pub builtin: bool,
}

impl Store {
    pub fn open(root: &Path) -> Store {
        Store { builtin: root.join("builtin"), imported: root.join("imported"), vad: root.join("vad.onnx") }
    }

    pub fn vad(&self) -> &Path {
        &self.vad
    }

    pub fn install_vad(&self, source: impl Read) -> Result<(), String> {
        let temporary = Temporary::unpack(source, self.vad.parent().unwrap_or(Path::new(".")))?;
        temporary.rename(&self.vad)
    }

    pub fn install_builtin(&self, source: impl Read) -> Result<Vec<String>, String> {
        self.install(source, &self.builtin)
    }

    // Accepts a .tzf file, gzipped or not, and returns the languages it brings.
    pub fn import(&self, source: impl Read) -> Result<Vec<String>, String> {
        self.install(source, &self.imported)
    }

    fn install(&self, source: impl Read, directory: &Path) -> Result<Vec<String>, String> {
        let temporary = Temporary::unpack(source, directory)?;
        let languages: Vec<String> = {
            let engine = Engine::load(&temporary.0, &self.vad, 1).map_err(|e| format!("Not a usable TinyASR model: {e}"))?;
            engine.languages().into_iter().map(str::to_owned).collect()
        };
        if languages.is_empty() || languages.iter().any(|code| !is_code(code)) {
            return Err("The model does not name its languages correctly".into());
        }
        let target = directory.join(format!("{}.{EXTENSION}", languages.join(&SEPARATOR.to_string())));
        if !target.with_extension(REMOVED).exists() {
            temporary.rename(&target)?;
        }
        Ok(languages)
    }

    // Imported models come first, so they win over a built-in one for the same language.
    pub fn models(&self) -> Vec<Model> {
        let mut models = list(&self.imported, false);
        models.extend(list(&self.builtin, true));
        models
    }

    pub fn find(&self, language: &str) -> Option<PathBuf> {
        self.models().into_iter().find(|m| m.languages.iter().any(|code| code == language)).map(|m| m.path)
    }

    // A built-in model leaves a mark, so the next update of the app does not bring it back.
    pub fn remove(&self, path: &Path) -> io::Result<()> {
        let parent = path.parent();
        if parent == Some(self.builtin.as_path()) {
            File::create(path.with_extension(REMOVED))?;
        } else if parent != Some(self.imported.as_path()) {
            return Err(io::Error::new(io::ErrorKind::PermissionDenied, "not a model"));
        }
        fs::remove_file(path)
    }
}

// Language codes end up in a file name.
fn is_code(code: &str) -> bool {
    !code.is_empty() && code.len() <= 40 && code.chars().all(|c| c.is_alphanumeric() || c == '-' || c == '_')
}

fn list(directory: &Path, builtin: bool) -> Vec<Model> {
    let mut models: Vec<Model> = fs::read_dir(directory)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|entry| {
            let path = entry.path();
            if path.extension()? != EXTENSION {
                return None;
            }
            let languages = path.file_stem()?.to_str()?.split(SEPARATOR).map(str::to_owned).collect();
            Some(Model { bytes: entry.metadata().ok()?.len(), path, languages, builtin })
        })
        .collect();
    models.sort_by(|a, b| a.path.cmp(&b.path));
    models
}

// A half-written file that disappears unless it is renamed into place.
struct Temporary(PathBuf);

impl Temporary {
    fn unpack(source: impl Read, directory: &Path) -> Result<Temporary, String> {
        static NEXT: AtomicU32 = AtomicU32::new(0);
        let own = format!("{}-", std::process::id());
        fs::create_dir_all(directory).map_err(|e| format!("Could not create the folder: {e}"))?;
        remove_stale(directory, &own);
        let name = format!("{own}{}.{TEMPORARY}", NEXT.fetch_add(1, Ordering::Relaxed));
        let temporary = Temporary(directory.join(name));
        unpack(source, &temporary.0).map_err(|e| format!("Could not read the file: {e}"))?;
        Ok(temporary)
    }

    fn rename(self, target: &Path) -> Result<(), String> {
        fs::rename(&self.0, target).map_err(|e| format!("Could not save the file: {e}"))
    }
}

// Left behind when the app was killed in the middle of an import.
fn remove_stale(directory: &Path, own: &str) {
    for entry in fs::read_dir(directory).into_iter().flatten().flatten() {
        let path = entry.path();
        let ours = entry.file_name().to_string_lossy().starts_with(own);
        if !ours && path.extension().is_some_and(|e| e == TEMPORARY) {
            let _ = fs::remove_file(path);
        }
    }
}

impl Drop for Temporary {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn unpack(source: impl Read, target: &Path) -> io::Result<()> {
    let mut source = BufReader::new(source);
    let packed = source.fill_buf()?.starts_with(&GZIP_MAGIC);
    let mut reader: Box<dyn Read + '_> = if packed { Box::new(GzDecoder::new(source)) } else { Box::new(source) };
    let mut file = File::create(target)?;
    if io::copy(&mut reader.by_ref().take(MAX_MODEL_BYTES + 1), &mut file)? > MAX_MODEL_BYTES {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "it is too large"));
    }
    file.flush()?;
    file.sync_all()
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::{Compression, write::GzEncoder};

    fn scratch(name: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!("kothaboard-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        root
    }

    #[test]
    fn unpacks_gzip_and_plain_files_alike() {
        let root = scratch("unpack");
        let store = Store::open(&root);
        let mut gzip = GzEncoder::new(Vec::new(), Compression::fast());
        gzip.write_all(b"payload").unwrap();
        for source in [gzip.finish().unwrap(), b"payload".to_vec()] {
            store.install_vad(source.as_slice()).unwrap();
            assert_eq!(fs::read(store.vad()).unwrap(), b"payload");
        }
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn rejects_other_files_and_leaves_nothing_behind() {
        let root = scratch("reject");
        let store = Store::open(&root);
        store.install_vad(b"not a model".as_slice()).unwrap();
        fs::create_dir_all(root.join("imported")).unwrap();
        fs::write(root.join("imported/0-0.tmp"), b"from a killed import").unwrap();
        assert!(store.import(b"not a model".as_slice()).is_err());
        assert_eq!(fs::read_dir(root.join("imported")).unwrap().count(), 0);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn imported_models_win_and_every_model_can_be_removed() {
        let root = scratch("find");
        let store = Store::open(&root);
        let (builtin, imported) = (root.join("builtin/en+ru.tzf"), root.join("imported/en+fa.tzf"));
        fs::create_dir_all(root.join("builtin")).unwrap();
        fs::create_dir_all(root.join("imported")).unwrap();
        for path in [&builtin, &imported] {
            fs::write(path, b"x").unwrap();
        }
        assert_eq!(store.find("en"), Some(imported.clone()));
        assert_eq!(store.find("ru"), Some(builtin.clone()));
        assert_eq!(store.find("bn"), None);
        store.remove(&imported).unwrap();
        assert_eq!(store.find("en"), Some(builtin.clone()));
        store.remove(&builtin).unwrap();
        assert!(store.models().is_empty());
        assert!(builtin.with_extension(REMOVED).exists());
        assert!(store.remove(&root.join("vad.onnx")).is_err());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn language_codes_cannot_escape_the_folder() {
        assert!(is_code("uz-Latin-Russian") && is_code("no-Bokmål"));
        assert!(!is_code("../x") && !is_code("a+b") && !is_code(""));
    }
}
