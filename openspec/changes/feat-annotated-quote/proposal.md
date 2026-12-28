# Multi-segment quote with annotations: select multiple passages from one long reply, write a note on each, send back in one go

## Why

Claire's replies are often long (analyses, reports, multi-step plans). When the user runs into several spots they don't understand, want to follow up on, or want to correct, right now they can only:

- Quote the **entire** message (swipe left or "Quote" in the long-press menu), with no way to circle just the few sentences they care about;
- Only **one** quote can be attached above the input box at a time, so multiple spots can't be collected and asked in one go;
- To ask about a specific sentence ("what does this mean", "where did this data come from"), they have to type the original text by hand, which is tedious.

The result is either quoting the whole message plus one vague sentence (the model can't tell which points are being asked about), or splitting it into several back-and-forth turns. What users want is **like grading a long document: mark each passage, annotate each passage, send back in one go**.

In one sentence: **multiple doubts in a long reply — select once, annotate once, ask once.**

## What Changes

- Add a "**Quote and annotate**" entry: in "Select text" mode, after selecting a passage, the system selection toolbar gains a "Quote and annotate" action that sends the selected fragment into the **pending list** above the input box (first version limited to multiple segments within the same message).
- Pending list: each entry = original fragment + optional annotation input box + delete (✕); order = selection order, no drag-to-reorder. Empty annotation = plain quote.
- On send, the list + the free text the user added in the input box are combined into **one** message: multiple "quote + annotation" segments are represented as numbered block text, stored **as-is in userText** using the current plain-text approach, with no new fields and no cache changes.
- The existing single quote is merged into the same list: the long-press menu "Quote" + the #1436 swipe-left gesture (folded into this feature, no longer a separate item); a single quote = one entry in the list with no annotation, so the UI doesn't have two variants.

## Capabilities

### New Capabilities

- `annotated-quote`: multi-segment quote with annotations — select multiple segments from one message, attach an optional annotation to each, and combine them into numbered block text sent with the next message.

### Modified Capabilities

- `quote` (existing quote): the single quote changes from "a lone bar above the input box" to "an entry in the pending list"; the data model expands from a single item to a list, and the format is backward compatible (single-quote text already stored in old conversations is parsed and displayed as before).

## Impact

- core: `QuoteMessage` gains a multi-segment type and `compose/parse` (numbered block format, backward compatible with the old single-segment format).
- app: `ChatUi.quote` changes from a single item to a list; "Select text" mode provides a custom selection toolbar (adding the "Quote and annotate" action, which reads the selected text); a new pending list UI above the input box (fragment + annotation + delete); the send path combines the list into the message.
- Behavior changes: one more action after selecting text; quotes go from "a single bar" to "a list that can hold multiple entries with annotations"; the send/persist logic is unchanged.

See design for Non-Goals and anti-goals.
