use std::fs;
use std::io::{self, ErrorKind};
use std::path::{Path, PathBuf};

const MAX_RECENT: usize = 20;
const MAX_AGE_MS: u64 = 24 * 60 * 60 * 1000;
// Longer texts can still be pasted, but are not remembered.
const MAX_TEXT_BYTES: usize = 50_000;
const PINNED: &str = "pinned";
const RECENT: &str = "recent";

#[derive(Clone, Debug, PartialEq)]
pub struct Clip {
    pub text: String,
    pub time: u64,
    pub pinned: bool,
}

// Copied texts, one per line in a file. Times are in milliseconds since 1970.
pub struct Clips {
    file: PathBuf,
}

impl Clips {
    pub fn open(file: &Path) -> Clips {
        Clips { file: file.to_owned() }
    }

    // Pinned texts first, then the newest. Expired ones are dropped from the file as well, if it can be written.
    pub fn list(&self, now: u64) -> io::Result<Vec<Clip>> {
        let (before, clips) = self.edited(now, |_| ())?;
        if clips != before {
            let _ = self.save(&clips);
        }
        Ok(clips)
    }

    // A text copied again moves up and stays pinned.
    pub fn add(&self, text: &str, time: u64, now: u64) -> io::Result<()> {
        if text.trim().is_empty() || text.len() > MAX_TEXT_BYTES {
            return Ok(());
        }
        self.change(now, |clips| {
            let pinned = clips.iter().any(|c| c.text == text && c.pinned);
            clips.retain(|c| c.text != text);
            // What is copied now is the newest, even if the clock was ahead before.
            let time = time.min(now);
            clips.iter_mut().for_each(|c| c.time = c.time.min(time));
            clips.insert(0, Clip { text: text.to_owned(), time, pinned });
        })
    }

    // An unpinned text counts as new, or an old one would vanish at once.
    pub fn pin(&self, text: &str, pinned: bool, now: u64) -> io::Result<()> {
        self.change(now, |clips| {
            for clip in clips.iter_mut().filter(|c| c.text == text) {
                clip.pinned = pinned;
                clip.time = now;
            }
        })
    }

    pub fn remove(&self, text: &str, now: u64) -> io::Result<()> {
        self.change(now, |clips| clips.retain(|c| c.text != text))
    }

    // Pinned texts stay.
    pub fn clear(&self, now: u64) -> io::Result<()> {
        self.change(now, |clips| clips.retain(|c| c.pinned))
    }

    fn change(&self, now: u64, edit: impl FnOnce(&mut Vec<Clip>)) -> io::Result<()> {
        let (before, clips) = self.edited(now, edit)?;
        if clips == before { Ok(()) } else { self.save(&clips) }
    }

    // The clips in the file, and what they become.
    fn edited(&self, now: u64, edit: impl FnOnce(&mut Vec<Clip>)) -> io::Result<(Vec<Clip>, Vec<Clip>)> {
        let before = self.load()?;
        let mut clips = before.clone();
        edit(&mut clips);
        clips.iter_mut().for_each(|c| c.time = c.time.min(now));
        clips.retain(|c| c.pinned || now.saturating_sub(c.time) < MAX_AGE_MS);
        clips.sort_by_key(|c| (!c.pinned, std::cmp::Reverse(c.time)));
        let pinned = clips.iter().filter(|c| c.pinned).count();
        clips.truncate(pinned + MAX_RECENT);
        Ok((before, clips))
    }

    fn load(&self) -> io::Result<Vec<Clip>> {
        match fs::read(&self.file) {
            Ok(bytes) => Ok(String::from_utf8_lossy(&bytes).lines().filter_map(parse).collect()),
            Err(error) if error.kind() == ErrorKind::NotFound => Ok(Vec::new()),
            Err(error) => Err(error),
        }
    }

    // Written beside the old file first, so a full storage cannot damage it.
    fn save(&self, clips: &[Clip]) -> io::Result<()> {
        let temporary = self.file.with_extension("tmp");
        let lines: String = clips.iter().map(line).collect();
        let saved = fs::write(&temporary, lines).and_then(|_| fs::rename(&temporary, &self.file));
        if saved.is_err() {
            let _ = fs::remove_file(&temporary);
        }
        saved
    }
}

fn line(clip: &Clip) -> String {
    let kind = if clip.pinned { PINNED } else { RECENT };
    let text = clip.text.replace('\\', "\\\\").replace('\n', "\\n").replace('\r', "\\r");
    format!("{kind}\t{}\t{text}\n", clip.time)
}

fn parse(line: &str) -> Option<Clip> {
    let mut fields = line.splitn(3, '\t');
    let pinned = fields.next()? == PINNED;
    let time = fields.next()?.parse().ok()?;
    Some(Clip { text: unescape(fields.next()?), time, pinned })
}

fn unescape(text: &str) -> String {
    let mut characters = text.chars();
    let mut plain = String::with_capacity(text.len());
    while let Some(c) = characters.next() {
        plain.push(match c {
            '\\' => match characters.next() {
                Some('n') => '\n',
                Some('r') => '\r',
                other => other.unwrap_or('\\'),
            },
            c => c,
        });
    }
    plain
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: u64 = 10 * MAX_AGE_MS;

    fn with_clips(name: &str, test: impl FnOnce(&Clips)) {
        let file = std::env::temp_dir().join(format!("kothaboard-clips-{name}-{}", std::process::id()));
        let _ = fs::remove_file(&file);
        test(&Clips::open(&file));
        let _ = fs::remove_file(&file);
    }

    fn texts(clips: &Clips, now: u64) -> Vec<String> {
        clips.list(now).unwrap().into_iter().map(|c| c.text).collect()
    }

    #[test]
    fn any_text_survives_the_file() {
        with_clips("text", |clips| {
            for (i, text) in ["এক\nদুই\r\nতিন", "C:\\new\\", "a\tb", " \u{2028}x "].iter().enumerate() {
                clips.add(text, NOW - 9 + i as u64, NOW).unwrap();
                assert_eq!(texts(clips, NOW)[0], *text);
            }
            clips.add(" \n", NOW, NOW).unwrap();
            clips.add(&"x".repeat(MAX_TEXT_BYTES + 1), NOW, NOW).unwrap();
            assert_eq!(texts(clips, NOW).len(), 4);
        });
    }

    #[test]
    fn old_and_surplus_texts_go_but_pinned_ones_stay() {
        with_clips("limits", |clips| {
            for i in 0..=MAX_RECENT as u64 {
                clips.add(&i.to_string(), NOW - 30 + i, NOW).unwrap();
                if i == 0 {
                    clips.pin("0", true, NOW).unwrap();
                }
            }
            clips.add("21", NOW - 1, NOW).unwrap();
            let kept = texts(clips, NOW);
            assert_eq!(kept.len(), MAX_RECENT + 1);
            assert_eq!((kept[0].as_str(), kept[1].as_str(), kept[20].as_str()), ("0", "21", "2"));
            let later = NOW + 2 * MAX_AGE_MS;
            assert_eq!(texts(clips, later), ["0"]);
            clips.pin("0", false, later).unwrap();
            assert_eq!(texts(clips, later), ["0"]);
        });
    }

    #[test]
    fn copying_again_moves_up_and_keeps_the_pin() {
        with_clips("again", |clips| {
            clips.add("a", NOW - 4, NOW).unwrap();
            clips.add("b", NOW - 3, NOW).unwrap();
            clips.add("a", NOW - 2, NOW).unwrap();
            assert_eq!(texts(clips, NOW), ["a", "b"]);
            clips.pin("b", true, NOW).unwrap();
            clips.add("b", NOW - 1, NOW).unwrap();
            clips.clear(NOW).unwrap();
            assert_eq!(texts(clips, NOW), ["b"]);
            clips.remove("b", NOW).unwrap();
            assert!(texts(clips, NOW).is_empty());
        });
    }

    #[test]
    fn a_clock_set_back_does_not_block_new_texts() {
        with_clips("clock", |clips| {
            let ahead = NOW + 30 * MAX_AGE_MS;
            for i in 0..MAX_RECENT as u64 {
                clips.add(&i.to_string(), ahead + i, ahead + i).unwrap();
            }
            clips.add("new", NOW - 5, NOW).unwrap();
            assert_eq!(texts(clips, NOW)[0], "new");
            assert!(texts(clips, NOW + MAX_AGE_MS).is_empty());
        });
    }

    #[test]
    fn a_folder_that_cannot_be_written_still_shows_the_texts() {
        with_clips("full", |clips| {
            clips.add("old", NOW, NOW).unwrap();
            clips.add("pinned", NOW, NOW).unwrap();
            clips.pin("pinned", true, NOW).unwrap();
            let blocker = clips.file.with_extension("tmp");
            fs::create_dir(&blocker).unwrap();
            assert_eq!(texts(clips, NOW + MAX_AGE_MS), ["pinned"]);
            assert!(clips.remove("pinned", NOW).is_err());
            fs::remove_dir(blocker).unwrap();
        });
    }
}
