use std::borrow::Cow;

// What the keyboard shows for a language: its digits and everyday punctuation.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Symbols {
    pub zero: char,
    pub stop: &'static str,
    pub comma: &'static str,
    pub question: &'static str,
    pub currency: &'static str,
}

const LATIN: Symbols = Symbols { zero: '0', stop: ".", comma: ",", question: "?", currency: "€" };
const DANDA: Symbols = Symbols { stop: "।", currency: "₹", ..LATIN };
const ARABIC: Symbols = Symbols { comma: "،", question: "؟", ..LATIN };
const CHINESE: Symbols = Symbols { stop: "。", comma: "，", question: "？", currency: "¥", ..LATIN };

// "sr-Latn" and "sr_latn" both give "sr".
pub fn base(code: &str) -> &str {
    code.split(['-', '_']).next().unwrap_or(code)
}

pub fn symbols(code: &str) -> Symbols {
    match base(code) {
        "bn" => Symbols { zero: '০', currency: "৳", ..DANDA },
        "as" => Symbols { zero: '০', ..DANDA },
        "mr" => Symbols { zero: '०', stop: ".", ..DANDA },
        "hi" | "pa" | "or" => DANDA,
        "gu" | "ta" | "te" | "kn" | "ml" => Symbols { currency: "₹", ..LATIN },
        "ar" => ARABIC,
        "fa" => Symbols { zero: '۰', currency: "﷼", ..ARABIC },
        "ur" => Symbols { stop: "۔", currency: "₨", ..ARABIC },
        "ku" if code.contains("Sorani") => Symbols { zero: '٠', ..ARABIC },
        "zh" | "yue" => CHINESE,
        "ja" => Symbols { comma: "、", ..CHINESE },
        "my" => Symbols { zero: '၀', stop: "။", comma: "၊", ..LATIN },
        "am" => Symbols { stop: "።", comma: "፣", ..LATIN },
        "hy" => Symbols { stop: "։", question: "՞", currency: "֏", ..LATIN },
        "km" => Symbols { zero: '០', stop: "។", currency: "៛", ..LATIN },
        "ru" | "ba" | "tt" => Symbols { currency: "₽", ..LATIN },
        "uk" => Symbols { currency: "₴", ..LATIN },
        "he" => Symbols { currency: "₪", ..LATIN },
        "ko" => Symbols { currency: "₩", ..LATIN },
        "vi" => Symbols { currency: "₫", ..LATIN },
        "th" => Symbols { currency: "฿", ..LATIN },
        "tr" => Symbols { currency: "₺", ..LATIN },
        "kk" => Symbols { currency: "₸", ..LATIN },
        "ka" => Symbols { currency: "₾", ..LATIN },
        _ => LATIN,
    }
}

const NATIVE_STOPS: [char; 7] = ['।', '॥', '۔', '。', '።', '။', '։'];
const BANGLA_ABBREVIATIONS: [&str; 16] = [
    "ডা", "ড", "ডঃ", "মি", "মো", "মোঃ", "মোসা", "নং", "লি", "প্রো", "খ্রি", "রা", "সা", "আ", "বি", "ইঞ্জি",
];

// tinyasr can put "." after a stop of the script, or in place of the Bangla one, except in abbreviations.
pub fn with_native_stop(word: &str) -> Cow<'_, str> {
    let bare = word.trim_end_matches('.');
    if bare.ends_with(NATIVE_STOPS) {
        bare.into()
    } else if word.len() == bare.len() + 1 && bare.ends_with(is_bangla_letter) && !is_abbreviation(bare) {
        format!("{bare}।").into()
    } else {
        word.into()
    }
}

// Initials such as "এন.এইচ.কে." carry dots inside as well.
fn is_abbreviation(bare: &str) -> bool {
    bare.contains('.') || BANGLA_ABBREVIATIONS.contains(&bare)
}

fn is_bangla_letter(c: char) -> bool {
    ('\u{980}'..='\u{9ff}').contains(&c) && !c.is_numeric()
}

// Chinese and Japanese put no space before a word. Korean does, so Hangul is left out.
pub fn is_unspaced(word: &str) -> bool {
    word.chars().find(|c| c.is_alphanumeric()).is_some_and(|c| {
        matches!(c, '\u{3040}'..='\u{312f}' | '\u{31f0}'..='\u{31ff}' | '\u{3400}'..='\u{9fff}'
            | '\u{f900}'..='\u{faff}' | '\u{ff66}'..='\u{ff9f}' | '\u{20000}'..='\u{3ffff}')
    })
}

impl Symbols {
    pub fn digit(&self, value: u32) -> char {
        char::from_u32(self.zero as u32 + value % 10).unwrap_or('0')
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bangla_uses_its_own_digits_and_danda() {
        let bangla = symbols("bn");
        assert_eq!((0..10).map(|n| bangla.digit(n)).collect::<String>(), "০১২৩৪৫৬৭৮৯");
        assert_eq!(bangla.stop, "।");
    }

    #[test]
    fn bangla_sentences_end_with_a_danda() {
        for (written, shown) in [("উপজেলার.", "উপজেলার।"), ("না.", "না।"), ("হয়।.", "হয়।")] {
            assert_eq!(with_native_stop(written), shown);
        }
        for kept in ["ডা.", "এন.এইচ.কে.", "১২৩৪.", "village.", "উপজেলার..."] {
            assert_eq!(with_native_stop(kept), kept);
        }
    }

    #[test]
    fn variants_follow_the_base_language() {
        assert_eq!(symbols("ar-EG"), symbols("ar"));
        assert_eq!(symbols("xx"), LATIN);
    }
}
