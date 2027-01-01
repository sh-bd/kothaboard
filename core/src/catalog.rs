// Model files suggested for import, from the TinyASR models.json (library version 10).
pub const BASE_URL: &str = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/";

pub struct Pack {
    pub file: &'static str,
    pub languages: &'static [&'static str],
}

impl Pack {
    pub fn url(&self) -> String {
        format!("{BASE_URL}{}", self.file)
    }
}

pub const PACKS: &[Pack] = &[
    Pack { file: "en-ru-uk.tzf.gz", languages: &["en", "ru", "uk"] },
    Pack { file: "en-es-it-pt.tzf.gz", languages: &["es", "it", "pt"] },
    Pack { file: "fr-de.tzf.gz", languages: &["fr", "de"] },
    Pack { file: "pl-cs-sk.tzf.gz", languages: &["pl", "cs", "sk"] },
    Pack { file: "nl-sv-no-da-is-af.tzf.gz", languages: &["nl", "sv", "no-Bokmål", "no-Nynorsk", "da", "is", "af"] },
    Pack { file: "ro-sq.tzf.gz", languages: &["ro", "sq"] },
    Pack { file: "hu-fi-et.tzf.gz", languages: &["hu", "fi", "et"] },
    Pack { file: "el.tzf.gz", languages: &["el"] },
    Pack { file: "bg-sr-hr-bs-sl-mk.tzf.gz", languages: &["bg", "sr", "sr-Latn", "hr", "bs", "sl", "mk"] },
    Pack { file: "be.tzf.gz", languages: &["be"] },
    Pack { file: "lt-lv.tzf.gz", languages: &["lt", "lv"] },
    Pack { file: "hi-mr-ur.tzf.gz", languages: &["hi", "hi-Deva", "mr", "mr-Deva", "ur"] },
    Pack { file: "bn.tzf.gz", languages: &["bn"] },
    Pack { file: "gu-bn-pa-si-or-as.tzf.gz", languages: &["gu", "pa", "si", "or", "as"] },
    Pack { file: "ta-te-kn-ml.tzf.gz", languages: &["ta", "te", "kn", "ml"] },
    Pack { file: "zh.tzf.gz", languages: &["zh-Hans", "zh-Hant"] },
    Pack { file: "ja.tzf.gz", languages: &["ja", "ja-Hira", "ja-Kana"] },
    Pack { file: "yue.tzf.gz", languages: &["yue"] },
    Pack { file: "ko.tzf.gz", languages: &["ko"] },
    Pack { file: "ar.tzf.gz", languages: &["ar", "ar-EG", "ar-Levantine", "ar-Gulf", "ar-IQ", "ar-MA", "ar-DZ", "ar-TN", "ar-LY", "ar-SD", "ar-YE", "ar-MR"] },
    Pack { file: "fa.tzf.gz", languages: &["fa"] },
    Pack { file: "am.tzf.gz", languages: &["am"] },
    Pack { file: "ku.tzf.gz", languages: &["ku-Kurmanji", "ku-Sorani"] },
    Pack { file: "he.tzf.gz", languages: &["he"] },
    Pack { file: "id-ms.tzf.gz", languages: &["id", "ms"] },
    Pack { file: "vi.tzf.gz", languages: &["vi"] },
    Pack { file: "th-lo.tzf.gz", languages: &["th", "lo"] },
    Pack { file: "my.tzf.gz", languages: &["my"] },
    Pack { file: "en-km.tzf.gz", languages: &["km"] },
    Pack { file: "tr-az.tzf.gz", languages: &["tr", "az"] },
    Pack { file: "uz.tzf.gz", languages: &["uz-Latn", "uz-Latin-Russian", "uz-Cyrl"] },
    Pack { file: "kk-ky.tzf.gz", languages: &["kk", "ky"] },
    Pack { file: "tg.tzf.gz", languages: &["tg"] },
    Pack { file: "tk.tzf.gz", languages: &["tk"] },
    Pack { file: "mn.tzf.gz", languages: &["mn"] },
    Pack { file: "tt-ba.tzf.gz", languages: &["tt", "ba"] },
    Pack { file: "ka-hy.tzf.gz", languages: &["ka", "hy"] },
];
