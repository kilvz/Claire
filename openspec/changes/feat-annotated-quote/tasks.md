# Task: Multi-segment quotes with annotations (annotated quote)

> **Implementation basis**: `openspec/changes/feat-annotated-quote/design.md` (D1–D6); this plan corresponds to it item by item.
> **Branch**: Start from the head of #1436 (swipe-left quote) (`refs/pull/1436/head`) and create a new feature branch; do not merge #1436 separately—finish and test it together with this feature. Use a separate worktree; do not touch main.
> **Execution approach**: TDD—write failing tests first, then implement; each task is independently testable and committed separately; commit messages in Chinese.

## Global conventions

- Plain-text storage: store the new format as-is in `Turn.userText`; add no fields and do not touch history or the prompt cache (D6 non-goal).
- Backward compatibility: the old single-quote format (no numbering) is parsed and displayed as before; the new numbered format appears only for "multiple segments" or "with annotations" (D2).
- Cumulative quote limit `MAX_CHARS = 1000`; a single quote segment ≤ 500 characters, a single annotation ≤ 200 characters (D2, adjustable during implementation).
- Test commands: core `./gradlew :core:test`; app `./gradlew :app:testDebugUnitTest`.
- Commit messages in Chinese; one commit per task.

## Review Focus (inputs the spec does not mention but that are most likely to bite; each is pinned down by tests in the owning task)

1. **Do not break parsing of the old format**: single quotes (no numbering) in historical messages must still be displayed and stripped as before (Task 1 and 4 tests).
2. **No blank line for empty annotations**: for entries with an empty `note`, compose must not output an annotation line (the Chinese "Annotation:" label); otherwise the compose→parse round trip will not match (Task 1 test).
3. **Quotes containing newlines/numbering**: for multi-line quotes or when a quote's first line starts with "1. ", parse must not misidentify it as a new entry (Task 1 test).
4. **Empty/unreadable selection**: when the selected content is empty or cannot be read, do not append an empty entry to the list (Task 5 test).
5. **Do not send an empty list**: when the list is empty and there is no free text or attachment, send still returns false as before (Task 2 test).

---

### Task 0: Spike—confirm that the system selection can capture selected text (no TDD; produce a decision)

**Files:** Try on a temporary branch; do not make a formal commit; write the conclusion back to D4 in design.md.

- [ ] Provide `LocalTextToolbar` outside "Select text" mode (`MessageArea`'s `SelectionContainer`), add a "Quote" action, read `TextRange` from the toolbar state, slice the selected text from `MessageTarget.text`, and print it with `Log`.
- [ ] Verify on a real device: select a passage → tap "Quote" → the log shows the selected passage (not the full text).
- [ ] Choose one of two conclusions and write it back to design D4: feasible → use a custom selection toolbar later; not feasible (cannot get `TextRange`) → switch to "a floating 'Quote this' button next to the selection in Select text mode" and read the selection from `SelectionRegistrar`.

### Task 1: core multi-segment types + compose/parseQuotes (pure Kotlin, TDD)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/QuoteMessage.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/agent/QuoteMessageTest.kt`

**Interfaces:**
- Consumes: existing `From`, `MAX_CHARS`, `clip`.
- Produces:
  - `data class AnnotatedQuote(val text: String, val note: String = "")`
  - `data class Quotes(val from: From, val items: List<AnnotatedQuote>)`
  - `fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String`
  - `data class ParsedQuotes(val quotes: Quotes?, val words: String)`
  - `fun parseQuotes(text: String): ParsedQuotes`
- Format (numbered block, only for "multiple segments" or "with annotations"; a single segment without annotations uses the old single-quote format):
  ```
  > [Quoting your earlier reply]
  > 1. Light rain tomorrow morning...
  >    Annotation: Which day does “tomorrow” refer to here?
  > 2. Bring an umbrella; it will clear up in the afternoon.
  >
  Do I need to bring an umbrella?
  ```
  Markers: entry line `> N. `; continuation line for multi-line quotes `> ` + 3 spaces + text; annotation line `> ` + 3 spaces + `Annotation:` (an empty annotation omits the entire line).

- [ ] **1.1 Write failing tests** (append to `QuoteMessageTest`): a single quote without annotation `compose(Quotes(Claire,[AnnotatedQuote("tomorrow…")]), words)` is byte-identical to the old `compose(Quote(Claire,"tomorrow…"), words)`; multi-item round-trip `parseQuotes(compose(q, words))` restores `q` and `words`; an empty annotation does not produce an annotation line; multi-line quotes / entries whose first line starts with `1. ` do not bleed into each other on round-trip; cumulative length over 1000 characters is truncated with `clip`; `parseQuotes` reading the old single-quote format → `Quotes(from,[AnnotatedQuote(text)])`; `parseQuotes("check weather")` → `quotes==null, words=="check weather"`.
- [ ] **1.2 Run tests and confirm failure**. Run: `./gradlew :core:test --tests "*QuoteMessageTest"`, expect FAIL (types do not exist).
- [ ] **1.3 Implement** `AnnotatedQuote`/`Quotes`/`compose`/`parseQuotes` in `QuoteMessage.kt`; keep the old `Quote`/`compose(Quote,…)`/`parse` as-is (do not touch old consumers).
- [ ] **1.4 Run tests and confirm they pass**.
- [ ] **1.5 Commit**: `feat(quote): message types, compose and parse for multi-segment quotes with annotations`

### Task 2: State migration ChatUi.quote → Quotes? and sending (app, TDD)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatUiState.kt`（`:266`、`:274`、`:282`、`:287`、`:330`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatSendOps.kt` (`quote`/`clearQuote`/`send` and all `quote` in the edit path)
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatViewModel.kt`（`:518`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatComposer.kt`, `ChatScreen.kt`, `ChatDraftOps.kt` (all `quote` references; locate with `rg "\.quote\b"`)
- Test: `ChatSendOps`-related tests under `app/src/test/java/com/wangzan101/mika/chat/ui/` (append if they already exist)

**Interfaces:**
- Change the types of `ChatUi.quote` and `ComposerDraft.quote` to `Quotes?` (update `applyTo`/`draft()`/`rebuildForConversation` accordingly).
- Change `ChatSendOps` to operate on a list:
  - `fun quote(from: From, text: String)` → append `AnnotatedQuote(text)` to the existing list (keep the old signature; both swipe-left and long-press "Quote" use it); do not append empty text.
  - `fun addAnnotated(from: From, text: String, note: String = "")` → append an annotated entry (used by the selection entry point).
  - `fun removeQuote(index: Int)`, `fun updateNote(index: Int, note: String)`, `fun clearQuote()` (clear the list).
- Sending: in `send`, change `QuoteMessage.compose(ui.quote, words)` to `compose(ui.quotes, words)`; change the `ui.quote != null` check to "list is not empty".
- Edit path (`parts.quote`, from `ChatBranch`): in v1, when editing, **flatten multi-segment quotes into the composed text** (keep content, lose structure); do not add UI for editing multiple segments.

- [ ] **2.1 Write failing tests**: `ChatSendOps` unit tests—append/remove/update annotation/clear; empty text is not appended; sending with an empty list and no input returns false; after sending, `userText` equals the numbered text from `compose(quotes, words)`.
- [ ] **2.2 Run tests and confirm failure**. Run: `./gradlew :app:testDebugUnitTest --tests "*ChatSendOps*"`, expect FAIL.
- [ ] **2.3 Implement** the types and functions above; use `rg "\.quote\b"` to update each reference and ensure the app compiles.
- [ ] **2.4 Run tests and confirm they pass**.
- [ ] **2.5 Commit**: `feat(quote): expand quote state from a single item to a pending list and wire it into sending`

### Task 3: Composer list UI (QuoteChip → QuoteList, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt`（`QuoteChip` `:187`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatComposer.kt` (where `QuoteChip` is rendered)

**Interfaces:**
- `@Composable fun QuoteList(quotes: Quotes, onRemove: (Int) -> Unit, onNote: (Int, String) -> Unit, modifier: Modifier = Modifier)`
- Each item: left vertical bar + quote summary (`maxLines = 2`) + single-line annotation input (`TextField`) + delete ✕; for a single item without annotation, visually degrade to the existing `QuoteChip` (reuse its layout).
- Test tags: list `quote-list`, each item `quote-item-$index`, annotation field `quote-note-$index`, delete `quote-remove-$index`.

- [ ] **3.1 Write failing tests** (add them if the repo has a chat UI unit-test/instrumented-test directory; otherwise use a real-device test with `testTag`): render 2 items → two `quote-item`s; tap delete → callback `onRemove(0)`.
- [ ] **3.2 Run tests and confirm failure**.
- [ ] **3.3 Implement** `QuoteList` and replace the `QuoteChip` call in `ChatComposer`.
- [ ] **3.4 Run tests and confirm they pass**.
- [ ] **3.5 Commit**: `feat(quote): pending quote list in the composer (snippet + annotation + delete)`

### Task 4: Sent-side display (SentQuote renders multiple segments, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt`（`SentQuote` `:214`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatTurn.kt`（`:242`，`parse` → `parseQuotes`）

**Interfaces:**
- `@Composable fun SentQuote(quotes: Quotes, maxWidth: Dp)`: a light-colored block above the bubble, rendering each item as "quote (`maxLines=2`) + annotation (one line of small text if present)"; for a single item without annotation, the visuals match the current behavior.
- `ChatTurn` uses `QuoteMessage.parseQuotes(…).quotes` to get the list and pass it to `SentQuote`.

- [ ] **4.1 Write failing tests**: a multi-segment message with a single item and no annotation displays as before; two items with annotations display two blocks.
- [ ] **4.2 Run tests and confirm failure**.
- [ ] **4.3 Implement** `SentQuote(quotes)` and update `ChatTurn`.
- [ ] **4.4 Run tests and confirm they pass**.
- [ ] **4.5 Commit**: `feat(quote): render multi-segment quotes and annotations above the bubble`

### Task 5: Selection entry point (custom selection toolbar + quote and annotate, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt` (provide `LocalTextToolbar` in Select text mode)
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatScreen.kt` (action callback to `vm.addAnnotated`)

**Interfaces:**
- Per the Task 0 conclusion: add a "Quote and annotate" action to the custom `TextToolbar` (or floating button); the action slices the selected text from `TextRange` + `MessageTarget.text`, calls `addAnnotated(from, selectedText, note = "")` to append it, and then exits selection mode.
- If the selected text is empty after trim → do not append (Review Focus 4).

- [ ] **5.1 Write failing test**: select text → trigger the action → the list gains one entry whose content equals the selected snippet; empty selection → the list is unchanged.
- [ ] **5.2 Run tests to confirm failure**.
- [ ] **5.3 Implement** the entry point and slicing logic.
- [ ] **5.4 Run tests to confirm pass** (on-device verification: select a passage → "Quote and annotate" → that passage appears in the list).
- [ ] **5.5 Commit**: `feat(quote): quote and annotate selected text into the pending list`

### Task 6: Documentation and wrap-up

**Files:**
- Modify: `docs/dev/ui.md` (quote section: add "quote and annotate selected text, send multiple segments at once")
- Check whether `docs/features.md`/`features.en.md` need an extra sentence (consistent with the existing quote wording)

- [ ] **6.1 Update the quote section of `docs/dev/ui.md`** to match the current behavior: swipe left / long press quotes the whole message; selecting text and using "Quote and annotate" quotes part of it, and multiple segments accumulate above the input box and are sent at once.
- [ ] **6.2 Full test run**: `./gradlew :core:test :app:testDebugUnitTest`, expect all green.
- [ ] **6.3 Commit**: `docs(dev): quotes changed to multiple segments and annotatable`
