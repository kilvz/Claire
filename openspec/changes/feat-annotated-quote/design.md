# Design: multi-segment quote with annotations (annotated quote)

## Context

Current state:

- "Quote" can only quote a whole message: `ChatUi.quote: QuoteMessage.Quote?` (single item), triggered by swipe-left / long-press menu; a small bar sits above the input box and is sent along with the next message.
- Format (`QuoteMessage.compose`): `> [Quoting your earlier reply]` + quoted text with `> ` on each line + blank line + the user's words, at most 1000 characters, **stored verbatim into userText** (no new fields, no cache touched).
- "Select text" already exists: long-press → Select text → system selection (`SelectionContainer`); after selecting you can only copy.

This design connects "Select text" with "Quote", and expands "single quote" into "multiple segments + annotations", while holding the line of "plain text, no new fields, no cache changes".

## Decisions

### D1 Data model (core)

```kotlin
// inside QuoteMessage.kt
data class AnnotatedQuote(val text: String, val note: String = "")   // empty note = plain quote
data class Quotes(val from: From, val items: List<AnnotatedQuote>)
```

- All segments come from the same message and share `from` (Claire / You).
- The old type `Quote(from, text)` is kept, only for parsing compatibility with the old format; all new writes go through `Quotes` (single item = `Quotes(from, [AnnotatedQuote(text)])`).

### D2 Message format (numbered blocks, backward compatible)

```
> [Quoting your earlier reply]
> 1. Light rain tomorrow morning……
>    Annotation: Which day does "tomorrow" here refer to?
> 2. Bring an umbrella; it clears up in the afternoon.
>    Annotation:
> 3. Gusts of force 5; remember to bring in the laundry.

(the user's additional free text)
```

Rules:

- The header is unchanged (reuses `From.header`; the model relies on it to recognize "below is quote + annotation").
- Each segment starts with a line `> N. ` followed by the quoted text; if the quote contains newlines, continuation lines still use the `> ` prefix (same as the existing single segment).
- The annotation is on its own line `>    Annotation: …` (the label is the Chinese word for "annotation" followed by a full-width colon); **if the annotation is empty the whole line is omitted** (segment 2 in the example is left empty → no annotation line is written).
- A blank line at the end, then the user's free text (same as the existing `compose` quote + words structure).
- The total quote length keeps `MAX_CHARS = 1000`, the clip logic is reused and truncates by cumulative length; a single segment's quote ≤ 500 characters and a single annotation ≤ 200 characters (tunable at implementation time).

The exact markers (`1.`, the annotation label) are pinned by unit tests: `compose → parse → original object` round-trips identically. `parse` must also:

- Be compatible with the old single-segment format (no numbering → treated as one quote without annotation);
- When extracting the "user free text", strip the numbering and annotation lines as well, so title / plain-text derivation stays clean as before.

### D3 State and sending (app)

- The type of `ChatUi.quote` changes from `Quote?` to `Quotes?` (pending list), kept with the conversation draft (as now).
- Three actions — append / delete / edit annotation — live in `ChatSendOps` (an extension of the existing `quote()` responsibility).
- On send, `QuoteMessage.compose(quotes, words)` assembles one message and stores it in `Turn.userText`; the send paths for new task / interjection / answer are unchanged.
- Empty list and no input → do not send (same as now: "don't send when there's only a quote and no words").

### D4 Selection entry (custom selection toolbar)

- In "Select text" mode (`selecting == key`), provide `LocalTextToolbar` for the message and add a "Quote and annotate" action to the system selection toolbar (keeping copy / select all).
- The action reads: the message's `from` and full `text` are already held by `MessageTarget`; the selection range comes from the `TextRange` in the toolbar state → slice to get the selected text → `AnnotatedQuote(selectedText, note = "")` is appended to the list → exit selection mode.
- **Entry (settled by the spike)**: no custom selection toolbar — Compose 1.7.6's `TextToolbar.showMenu` only gives a `Rect` and callbacks such as copy/paste, not the selection range. Instead: in "Select text" mode, read `LocalSelectionRegistrar.current.subselections` + `Selection.toTextRange()` to get the selection range, slice the selected text out of `MessageTarget.text`, float a "Quote and annotate" button next to the selection, and tapping it appends to the list and exits selection mode.

### D5 Input area UI

- Above the input box: the pending list (each item: segment summary of at most 2 lines + annotation input box + ✕); below it, free text is entered as before.
- With a single item and no annotation, it visually degrades to today's "single small bar" (left blue line + ✕), without adding a second UI.
- The annotation input box is single-line and scrolls when too long; the list scrolls when there are too many items.

### D6 Non-goals / anti-goals

- Non-goals (v1): selecting segments across multiple messages; drag reordering; editing the quoted source text; quotes with images / attachments; rich-text annotations.
- Anti-goals: no new storage fields, no changes to history and prompt caches; do not break the display and parsing of single-quote text already stored in old conversations; do not add a second quote UI parallel to the existing single quote.

## Relationship to the existing PR

#1436 (swipe-left to quote the whole message) and this feature are **the same feature**, so it is no longer tracked separately: its swipe-left gesture is exactly this feature's "quote whole message" shortcut, and its code foundation (`MessageMenuHost` holding the `quote` callback, the `QuoteSwipe` gesture) is adopted directly as the groundwork for this feature. Implementation starts from the #1436 branch (or merges its changes into this feature's branch); **#1436 is no longer merged separately** — treat it as part of this feature and finish and test it together.

## To be decided by the implementer

- The exact length limits for a single segment's quote / annotation (initial values given above);
- The collapse strategy when there are too many list items;
- After the D4 spike is confirmed, the concrete implementation path for the selection toolbar and the scope of what gets persisted.
