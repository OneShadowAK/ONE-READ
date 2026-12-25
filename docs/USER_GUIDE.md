# User Guide — ONE READ

## 1. Adding & Creating Books

Use the **Plus (`+`)** button on **Home** or **Library**:
1. **New Text** — Open the multi-chapter Rich Markdown editor from scratch.
2. **Paste Text** — Paste web chapters or notes straight into a new editable document.
3. **Import Document** — Import `EPUB`, `PDF`, `DOCX`, `HTML`, `MD`, or `TXT` files (copied safely to local storage).
4. **New Article** — Create a structured article draft with heading templates.

The editor supports **bold/italic/headings/lists/quotes**, **undo/redo**, **find & replace**, **autosave draft recovery**, and **chapter split/merge/reorder**.

## 2. Reading & Appearance Studio

Open **Settings → Reader Appearance** (or customize right inside the Reader):
- **12 curated color themes** (`Dark`, `Light`, `Black / OLED`, `Sepia`, `Mist`, `Sage`, `Azure`, `Blush`, `Lavender`, `Honey`, `Slate`, `Custom`) plus `System`.
- **Reading Modes**: Continuous scroll (with auto-scroll & sentence centering) or Horizontal Paginated (including desktop two-page spreads).
- **Typography**: System, Serif, Sans Serif, Monospace, Devanagari/Bilingual, or **imported `.ttf`/`.otf` fonts**, font weight, **Bold Reading Mode**, line/paragraph/letter spacing, margins, and justification/hyphenation.

## 3. Listening & Dual-Layer Highlighting

- Simultaneous **sentence highlight + active-word highlight** tracks speech continuously across sentences and paragraphs using original document offsets.
- Configure colors, opacity, corner radius, contrast, and animation independently under **Speech & Playback Settings**.
- **Sleep Timer**, **Repeat Controls** (sentence/paragraph/chapter/document/playlist), **Headset & Bluetooth Controls**, **Audio Diagnostics**, and **Chapter Transition Delays** (`0–3000 ms`, default `0 ms`) persist locally.

## 4. Choosing a Speech Provider

- **ONE READ Offline TTS (Sherpa-ONNX v1.13.8)**: Download English, Hindi, or multilingual models inside **Voice Studio**. Switch models and speakers directly from the expanded audio player without losing progress.
- **Android System TTS**: On Android, switch to installed device engines (e.g., offline Google or Samsung voices) under **Speech & Playback** for continuous queued `QUEUE_ADD` narration.

## 5. Chinese Pinyin & Pronunciation Dictionary

Open **Voice Studio → Pinyin & Rules** (or **Settings → Chinese Pinyin & Pronunciation**):
- Add **Global** or **Book-Specific** rules (e.g., `Qin Ming → Chin Ming`, `Li Weiyi → Lee Way-ee`).
- Supports **Whole Word**, **Phrase**, and **Exact** matching with case-sensitivity options.
- Displayed document text is **never modified** — transformations apply only to spoken TTS input while preserving exact word highlighting.
- Import/export dictionaries as JSON and test against the built-in Pinyin test corpus.

## 6. Cross-Platform Backup & Restore (`.orbackup`)

Under **Settings → Backup & Restore**:
- **Export Backup** saves library metadata, reading progress, bookmarks, notes, collections, voice configs, pronunciation dictionaries, editor documents/drafts, and optionally imported source files or voice models.
- **Import Backup** previews counts and detects duplicates before restoring safely.
