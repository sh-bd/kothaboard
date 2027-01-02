use std::fmt::Write;
use std::fs;
use std::panic::{self, Location};
use std::path::PathBuf;

const MAX_FRAMES: usize = 64;

// Notes where a panic happened in a file. Its message is left out, because it can quote dictated words.
pub fn report_panics(file: PathBuf, header: String) {
    let previous = panic::take_hook();
    panic::set_hook(Box::new(move |info| {
        let place = info.location().map_or_else(String::new, Location::to_string);
        let thread = std::thread::current().name().unwrap_or("unnamed").to_owned();
        let _ = fs::write(&file, format!("{header}\nRust panic at {place}\nThread: {thread}\n"));
        previous(info);
    }));
}

// The signal and the stack of the crashed thread, from the protobuf file Android keeps of a native crash.
// Everything else in it is skipped: memory dumps and the log can hold private text.
pub fn native_trace(tombstone: &[u8]) -> String {
    let mut crashed = 0;
    let mut signal = String::new();
    let mut threads = Vec::new();
    for (field, value) in Fields(tombstone) {
        match (field, value) {
            (6, Value::Number(id)) => crashed = id,
            (10, Value::Bytes(bytes)) => signal = [text(bytes, 2), text(bytes, 4)].join(" "),
            (16, Value::Bytes(entry)) => threads.push(entry),
            _ => (),
        }
    }
    let mut report = format!("Native crash: {}\n", signal.trim());
    if let Some(thread) = threads.into_iter().find(|t| number(t, 1) == crashed).and_then(|t| bytes(t, 2)) {
        let _ = writeln!(report, "Thread: {}", text(thread, 2));
        let frames = Fields(thread).filter_map(|f| if let (4, Value::Bytes(frame)) = f { Some(frame) } else { None });
        for (i, frame) in frames.take(MAX_FRAMES).enumerate() {
            let _ = writeln!(
                report,
                "#{i:02} pc {:x} {} {}+{} {}",
                number(frame, 1), text(frame, 6), text(frame, 4), number(frame, 5), text(frame, 8),
            );
        }
    }
    report
}

enum Value<'a> {
    Number(u64),
    Bytes(&'a [u8]),
}

// The fields of one protobuf message. Ends early if the message is damaged.
struct Fields<'a>(&'a [u8]);

impl<'a> Fields<'a> {
    fn varint(&mut self) -> Option<u64> {
        let mut value = 0;
        for shift in (0..64).step_by(7) {
            let (&byte, rest) = self.0.split_first()?;
            self.0 = rest;
            value |= u64::from(byte & 0x7f) << shift;
            if byte < 0x80 {
                return Some(value);
            }
        }
        None
    }

    fn take(&mut self, length: u64) -> Option<&'a [u8]> {
        let (taken, rest) = self.0.split_at_checked(usize::try_from(length).ok()?)?;
        self.0 = rest;
        Some(taken)
    }
}

impl<'a> Iterator for Fields<'a> {
    type Item = (u64, Value<'a>);

    fn next(&mut self) -> Option<Self::Item> {
        let key = self.varint()?;
        let value = match key & 7 {
            0 => Value::Number(self.varint()?),
            1 => Value::Bytes(self.take(8)?),
            2 => {
                let length = self.varint()?;
                Value::Bytes(self.take(length)?)
            }
            5 => Value::Bytes(self.take(4)?),
            _ => return None,
        };
        Some((key >> 3, value))
    }
}

fn number(message: &[u8], field: u64) -> u64 {
    Fields(message).find_map(|(f, v)| if let (true, Value::Number(n)) = (f == field, v) { Some(n) } else { None }).unwrap_or(0)
}

fn bytes(message: &[u8], field: u64) -> Option<&[u8]> {
    Fields(message).find_map(|(f, v)| if let (true, Value::Bytes(b)) = (f == field, v) { Some(b) } else { None })
}

fn text(message: &[u8], field: u64) -> String {
    String::from_utf8_lossy(bytes(message, field).unwrap_or_default()).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put(field: u8, value: &[u8]) -> Vec<u8> {
        let key = u16::from(field) << 3 | 2;
        let key = if key < 0x80 { vec![key as u8] } else { vec![key as u8 | 0x80, (key >> 7) as u8] };
        [key, vec![value.len() as u8], value.to_vec()].concat()
    }

    fn tombstone() -> Vec<u8> {
        let frame = [vec![1 << 3, 0xac, 0x02], put(4, b"run"), vec![5 << 3, 8], put(6, b"libkothaboard.so"), put(8, b"ab12")].concat();
        let thread = |name: &[u8]| [put(2, name), put(4, &frame), put(5, b"secret memory")].concat();
        let entry = |id: u8, name: &[u8]| put(16, &[vec![1 << 3, id], put(2, &thread(name))].concat());
        let signal = put(10, &[vec![1 << 3, 11], put(2, b"SIGSEGV"), put(4, b"SEGV_MAPERR")].concat());
        [vec![6 << 3, 7], signal, put(14, b"secret message"), entry(3, b"main"), entry(7, b"dictation")].concat()
    }

    #[test]
    fn a_native_trace_holds_the_crashed_thread_and_nothing_private() {
        let expected = "Native crash: SIGSEGV SEGV_MAPERR\nThread: dictation\n#00 pc 12c libkothaboard.so run+8 ab12\n";
        assert_eq!(native_trace(&tombstone()), expected);
    }

    #[test]
    fn damaged_files_are_read_as_far_as_possible() {
        let whole = tombstone();
        for end in 0..whole.len() {
            assert!(native_trace(&whole[..end]).starts_with("Native crash:"));
        }
        native_trace(&[0xff; 40]);
    }

    #[test]
    fn a_panic_is_noted_without_its_message() {
        let file = std::env::temp_dir().join(format!("kothaboard-panic-{}", std::process::id()));
        report_panics(file.clone(), "Version 1".into());
        let _ = std::thread::Builder::new().name("dictation".into()).spawn(|| panic!("secret words")).unwrap().join();
        let report = fs::read_to_string(&file).unwrap();
        fs::remove_file(file).unwrap();
        assert!(report.starts_with("Version 1\nRust panic at core/src/crash.rs:"), "{report}");
        assert!(report.ends_with("Thread: dictation\n") && !report.contains("secret"));
    }
}
