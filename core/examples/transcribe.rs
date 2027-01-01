// Feeds a 16 kHz mono 16-bit WAV through live dictation, as the keyboard does.
// Usage: cargo run --release -p kothaboard-core --example transcribe -- <model.tzf.gz> <vad.onnx.gz> <language> <audio.wav>
use kothaboard_core::{dictation::{Dictation, Signal}, store::Store};
use std::{env, error::Error, fs::{self, File}, path::Path, sync::mpsc, time::Instant};

const WAV_HEADER: usize = 44;

fn main() -> Result<(), Box<dyn Error>> {
    let root = env::temp_dir().join(format!("kothaboard-transcribe-{}", std::process::id()));
    let result = run(&root);
    let _ = fs::remove_dir_all(&root);
    result
}

fn run(root: &Path) -> Result<(), Box<dyn Error>> {
    let args: Vec<String> = env::args().skip(1).collect();
    let [model, vad, language, audio] = args.as_slice() else { return Err("expected: model vad language audio".into()) };
    let wav = fs::read(audio)?;
    let samples = wav.get(WAV_HEADER..).ok_or("the audio file is too short")?;
    let pcm: Vec<i16> = samples.chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]])).collect();
    let store = Store::open(root);
    store.install_vad(File::open(vad)?)?;
    println!("languages: {:?}", store.import(File::open(model)?)?);

    let (sender, signals) = mpsc::channel();
    let dictation = Dictation::new(store, move |signal| drop(sender.send(signal)));
    let began = Instant::now();
    dictation.start(1, language.clone());
    for chunk in pcm.chunks(1600) {
        dictation.push(chunk);
    }
    dictation.stop(1);
    for signal in signals {
        match signal {
            Signal::Text { committed, .. } => print!("{committed}"),
            Signal::Failed { message, .. } => return Err(message.into()),
            Signal::Stopped { .. } => break,
            Signal::Flushed { .. } => {}
        }
    }
    println!("\n{:.1} s of audio in {:.1} s", pcm.len() as f32 / 16000.0, began.elapsed().as_secs_f32());
    Ok(())
}
