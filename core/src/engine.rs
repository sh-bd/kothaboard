use std::path::Path;
use crate::language;
use tinyasr::{Event, Models, Options, Session, Word};

// Text ready for the editor. Every word starts with a space unless it joins the previous one.
#[derive(Debug, Default, PartialEq)]
pub struct Update {
    pub committed: String,
    pub partial: Option<String>,
}

pub struct Engine {
    session: Option<Session<'static>>,
    models: *mut Models,
}

impl Engine {
    pub fn load(asr: &Path, vad: &Path, threads: usize) -> Result<Engine, String> {
        let mut models = Models::load_file(asr, vad)?;
        models.set_threads(threads);
        Ok(Engine { session: None, models: Box::into_raw(Box::new(models)) })
    }

    fn models(&self) -> &'static Models {
        // SAFETY: freed only in Drop, after the session that borrows it.
        unsafe { &*self.models }
    }

    pub fn languages(&self) -> Vec<&str> {
        self.models().langs()
    }

    // Drops any open session and begins a new one.
    pub fn start(&mut self, language: &str) -> Result<(), String> {
        self.session = None;
        self.session = Some(Session::new(self.models(), language, Options::default())?);
        Ok(())
    }

    pub fn push(&mut self, pcm: &[f32]) -> Update {
        self.session.as_mut().map(|s| collect(s.push(pcm))).unwrap_or_default()
    }

    // Ends the session; everything still open becomes committed text.
    pub fn finish(&mut self) -> String {
        let mut text = self.session.take().map(|mut s| collect(s.finish()).committed).unwrap_or_default();
        drop_ellipsis(&mut text);
        text
    }
}

impl Drop for Engine {
    fn drop(&mut self) {
        self.session = None;
        // SAFETY: made by Box::into_raw in load; its only borrower was dropped above.
        drop(unsafe { Box::from_raw(self.models) });
    }
}

fn collect(events: Vec<Event>) -> Update {
    let mut update = Update::default();
    for event in events {
        match event {
            Event::Commit(words) => append(&mut update.committed, &words),
            Event::Partial { open, tail } => {
                let text = update.partial.insert(String::new());
                append(text, &open);
                append(text, &tail);
                drop_ellipsis(text);
            }
            // Replace needs the paragraph model, which is never loaded.
            Event::Replace(_) | Event::Eou { .. } => {}
        }
    }
    update
}

fn append(out: &mut String, words: &[Word]) {
    for word in words {
        if !word.join && !language::is_unspaced(&word.text) {
            out.push(' ');
        }
        out.push_str(&language::with_native_stop(&word.text));
    }
}

// tinyasr marks an unfinished sentence with "...", which nobody dictated.
fn drop_ellipsis(text: &mut String) {
    if text.ends_with("...") {
        text.truncate(text.len() - 3);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn word(text: &str, join: bool) -> Word {
        Word { text: text.into(), start: 0.0, end: 0.0, join }
    }

    #[test]
    fn drops_marks_nobody_dictated() {
        let partial = Event::Partial { open: vec![word("I", false)], tail: vec![word("think...", false)] };
        assert_eq!(collect(vec![partial]).partial.as_deref(), Some(" I think"));
        assert_eq!(collect(vec![Event::Commit(vec![word("হয়।.", false)])]).committed, " হয়।");
    }

    #[test]
    fn chinese_sentences_are_not_spaced() {
        let words = vec![word("你", false), word("好。", true), word("今", false), word("OK", false)];
        assert_eq!(collect(vec![Event::Commit(words)]).committed, "你好。今 OK");
    }

    #[test]
    fn keeps_commits_and_only_the_last_partial() {
        let update = collect(vec![
            Event::Partial { open: vec![word("old", false)], tail: vec![] },
            Event::Commit(vec![word("Hello,", false), word("world.", false)]),
            Event::Partial { open: vec![word("new", false)], tail: vec![word("er", true)] },
        ]);
        assert_eq!(update, Update { committed: " Hello, world.".into(), partial: Some(" newer".into()) });
    }
}
