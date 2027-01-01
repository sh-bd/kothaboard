use crate::{cores, engine::Engine, store::Store};
use std::path::PathBuf;
use std::sync::mpsc::{self, Receiver, Sender};
use std::thread;
use std::time::SystemTime;

enum Command {
    Start { run: u64, language: String },
    Audio(Vec<f32>),
    Flush { run: u64, language: String },
    Stop { run: u64 },
    Cancel,
    Unload,
}

// Every signal names the run it belongs to, so the host can drop those of a run it has left.
#[derive(Debug, PartialEq)]
pub enum Signal {
    Text { run: u64, committed: String, partial: Option<String> },
    Flushed { run: u64 },
    Stopped { run: u64 },
    Failed { run: u64, message: String },
}

// Live speech recognition on its own thread. No call here blocks.
pub struct Dictation {
    commands: Sender<Command>,
}

impl Dictation {
    pub fn new(store: Store, signal: impl Fn(Signal) + Send + 'static) -> Dictation {
        let (commands, receiver) = mpsc::channel();
        thread::Builder::new()
            .name("dictation".into())
            .spawn(move || Worker { store, signal, threads: cores::pin_to_big_cores(), loaded: None, run: None }.work(receiver))
            .expect("cannot start the dictation thread");
        Dictation { commands }
    }

    // Replaces any run in progress without reporting its open words.
    pub fn start(&self, run: u64, language: String) {
        self.send(Command::Start { run, language });
    }

    // Takes 16 kHz mono audio and returns its loudness from 0 to 1.
    pub fn push(&self, pcm: &[i16]) -> f32 {
        let samples: Vec<f32> = pcm.iter().map(|&s| f32::from(s) / 32768.0).collect();
        let level = loudness(&samples);
        self.send(Command::Audio(samples));
        level
    }

    // Commits the open words, reports Flushed, and keeps listening in the given language.
    pub fn flush(&self, run: u64, language: String) {
        self.send(Command::Flush { run, language });
    }

    pub fn stop(&self, run: u64) {
        self.send(Command::Stop { run });
    }

    pub fn cancel(&self) {
        self.send(Command::Cancel);
    }

    // Frees the model's memory; the next start loads it again.
    pub fn unload(&self) {
        self.send(Command::Unload);
    }

    fn send(&self, command: Command) {
        let _ = self.commands.send(command);
    }
}

// Maps -50 dBFS..-10 dBFS, the range of speech on a phone, to 0..1.
fn loudness(samples: &[f32]) -> f32 {
    let power = samples.iter().map(|s| s * s).sum::<f32>() / samples.len().max(1) as f32;
    ((10.0 * power.max(1e-9).log10() + 50.0) / 40.0).clamp(0.0, 1.0)
}

struct Loaded {
    model: PathBuf,
    modified: Option<SystemTime>,
    engine: Engine,
}

struct Worker<F> {
    store: Store,
    signal: F,
    threads: usize,
    loaded: Option<Loaded>,
    run: Option<u64>,
}

impl<F: Fn(Signal)> Worker<F> {
    fn work(mut self, commands: Receiver<Command>) {
        for command in commands {
            match command {
                Command::Start { run, language } => self.start(run, &language),
                Command::Audio(samples) => self.audio(&samples),
                Command::Flush { run, language } => {
                    self.commit_open_words();
                    (self.signal)(Signal::Flushed { run });
                    if self.run == Some(run) {
                        self.start(run, &language);
                    }
                }
                Command::Stop { run } => {
                    self.commit_open_words();
                    self.run = None;
                    (self.signal)(Signal::Stopped { run });
                }
                Command::Cancel => self.run = None,
                Command::Unload => {
                    self.run = None;
                    self.loaded = None;
                }
            }
        }
    }

    fn start(&mut self, run: u64, language: &str) {
        self.run = match self.engine(language).and_then(|engine| engine.start(language)) {
            Ok(()) => Some(run),
            Err(message) => {
                (self.signal)(Signal::Failed { run, message });
                None
            }
        };
    }

    fn audio(&mut self, samples: &[f32]) {
        let (Some(run), Some(loaded)) = (self.run, self.loaded.as_mut()) else { return };
        let update = loaded.engine.push(samples);
        if !update.committed.is_empty() || update.partial.is_some() {
            (self.signal)(Signal::Text { run, committed: update.committed, partial: update.partial });
        }
    }

    fn commit_open_words(&mut self) {
        let (Some(run), Some(loaded)) = (self.run, self.loaded.as_mut()) else { return };
        let committed = loaded.engine.finish();
        (self.signal)(Signal::Text { run, committed, partial: Some(String::new()) });
    }

    // Keeps one model in memory and reloads it when another, or a newer file, is asked for.
    fn engine(&mut self, language: &str) -> Result<&mut Engine, String> {
        let model = self.store.find(language).ok_or_else(|| format!("No model for {language}"))?;
        let modified = model.metadata().and_then(|m| m.modified()).ok();
        let fresh = self.loaded.as_ref().is_some_and(|l| l.model == model && l.modified == modified);
        if !fresh {
            self.loaded = None;
            let engine = Engine::load(&model, self.store.vad(), self.threads)?;
            self.loaded = Some(Loaded { model, modified, engine });
        }
        self.loaded.as_mut().map(|l| &mut l.engine).ok_or_else(|| "no model loaded".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn loudness_spans_silence_to_full_scale() {
        assert_eq!(loudness(&[]), 0.0);
        assert_eq!(loudness(&[0.0; 160]), 0.0);
        assert_eq!(loudness(&[1.0; 160]), 1.0);
    }

    #[test]
    fn a_missing_model_fails_and_keys_still_get_through() {
        let (sender, signals) = mpsc::channel();
        let store = Store::open(&std::env::temp_dir().join("kothaboard-no-model"));
        let dictation = Dictation::new(store, move |s| sender.send(s).unwrap());
        dictation.start(1, "en".into());
        dictation.push(&[0; 1600]);
        dictation.flush(1, "en".into());
        dictation.stop(1);
        assert!(matches!(signals.recv().unwrap(), Signal::Failed { run: 1, .. }));
        assert_eq!(signals.recv().unwrap(), Signal::Flushed { run: 1 });
        assert_eq!(signals.recv().unwrap(), Signal::Stopped { run: 1 });
    }
}
