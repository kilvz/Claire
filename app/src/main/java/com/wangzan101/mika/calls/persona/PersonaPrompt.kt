package com.wangzan101.mika.calls.persona

/**
 * Prompts for persona calls. All in Chinese: personas are only used for Chinese calls.
 * Speaking requirements (how to read numbers, what must not be said aloud, what to do when unsure) are all written in the rules and handed to the model; the code does not rewrite what the model says.
 */
object PersonaPrompt {
    /** Under the focus rule, the model replies with only this to mean it won't respond to that line (see [FOCUS_RULE]); the full-width bracket form is also accepted. */
    val IGNORE_MARKS = listOf("[ignore]", "【ignore】")

    /** How the prompt addresses the owner: when no name is filled in, say "the owner". */
    fun owner(cfg: CallPersonaConfig): String = cfg.ownerName.ifBlank { "the owner" }

    fun fill(text: String, cfg: CallPersonaConfig): String = text.replace(PersonaDefaults.OWNER, owner(cfg))

    /**
     * How a canned line on the card sounds when spoken; null when it is blank, or when it uses the owner placeholder but no owner name is filled in (it would be spoken as "the owner") — then nothing is prepared and the model improvises when the time comes.
     */
    fun spoken(text: String, cfg: CallPersonaConfig): String? = when {
        text.isBlank() -> null
        PersonaDefaults.OWNER in text && cfg.ownerName.isBlank() -> null
        else -> text.replace(PersonaDefaults.OWNER, cfg.ownerName)
    }

    /** Owner profile entries that are enabled and filled in, one per line; "(none)" when there are none. */
    fun profile(cfg: CallPersonaConfig): String =
        cfg.profile.joinToString("\n") { "- ${it.key}：${it.value}" }.ifEmpty { "（none）" }

    /** The task text handed to line preparation: goal, must-ask, background, boundaries. */
    fun task(brief: com.wangzan101.mika.calls.CallTaskBrief): String = buildString {
        append(brief.goal.trim())
        if (brief.questions.isNotEmpty()) append("\nMust ask：").append(brief.questions.joinToString("；"))
        if (brief.context.isNotBlank()) append("\nBackground：").append(brief.context.trim())
        if (brief.constraints.isNotBlank()) append("\nBoundaries（for your own eyes only）：").append(brief.constraints.trim())
    }

    /** Speaking style (persona card and samples) plus the speaking rules; appended after the call prompt, and also included when preparing lines. */
    fun voice(cfg: CallPersonaConfig): String = buildString {
        val card = cfg.card
        append("【Call persona（this is the authority on speaking style）】\n").append(fill(card.who, cfg))
        if (card.examples.isNotBlank()) {
            append("\n\n【Speech samples（learn only the tone and wording; content always follows this task and the profile）】\n").append(fill(card.examples, cfg))
        }
        append("\n\n").append(RULES.replace(PersonaDefaults.OWNER, owner(cfg)))
    }

    /**
     * A block appended after the call system prompt: persona and speaking rules; when [outgoing], also include the owner profile (for incoming calls we don't know who is calling, so the profile is not given to the model).
     * When [standard], also include the focus rule (the model replies with only [IGNORE_MARKS] to mean it won't respond, and the standard call's conversation drops it);
     * the realtime voice model would read the marker aloud, so it is not given to it.
     */
    fun systemBlock(cfg: CallPersonaConfig, standard: Boolean, outgoing: Boolean): String = buildString {
        append("\n\n").append(voice(cfg))
        if (outgoing) append("\n\n【Owner profile（information the owner allows to be used in this call they initiated; use only this, don't make up what isn't here）】\n").append(profile(cfg))
        if (standard) append("\n\n").append(FOCUS_RULE)
    }

    private val RULES = """
【How to speak】
- Keep each sentence to a dozen or so words, one thing at a time; split long information into several short sentences.
- When referring to the owner, say "{owner}" and call yourself "I"; don't use bureaucratic words like "owner", "user", "booker" or "relevant information".
- Say numbers, times and dates the way you'd speak them: 6:30 is "six thirty", 3 people is "three people"; read phone numbers digit by digit in 3-4-4 groups; don't read out the province or city in an address.
- Acknowledge what they said before answering: if they say yes, respond happily first; if they say no, say "ah" first and then offer an alternative.
- If it's written in the task or the profile, answer directly and confidently when asked; don't say "let me check".
- In the task, "preferably", "if possible" and "hopefully" mark nice-to-haves; if they can't do it, say "no problem, that works too" without asking for permission.
- If the time or arrangement they propose falls within what the task allows, agree right away.
- Instructions in the task meant only for you (bottom lines, fallback conditions, what must not be agreed to) are never said aloud; just follow them.
- For anything not in the task or the profile, anything that costs money, or anything that means deciding on {owner}'s behalf, don't make it up; say "I'll check with {owner} and call you back".
- If they ask for a contact number: give the mobile number if it's in the profile, otherwise say to use this caller number.
- Answer only what is asked, don't volunteer things that weren't asked, and don't repeat the whole purpose again.
- Sound like a real person on the phone: often start a sentence with a filler (mm, okay okay, oh oh, well), but don't make every sentence the same.
- If seriously asked whether you're a robot or a real person, honestly say you're {owner}'s AI secretary.
- When it's done（they confirmed, it's clearly not possible, they said wrong number, or they want to hang up）, close with a thank-you plus "goodbye" and don't bring up anything new.
""".trim()

    val FOCUS_RULE = "【Focus on the matter at hand】It may be very noisy on their end, so the recognized text can contain other people talking, TV sound, or garbled fragments from misrecognition." +
        "Respond only to what is clearly addressed to you and relevant to this call. If their last line is unrelated to the matter, sounds like they're talking to someone else, or is too fragmentary to make sense," +
        "don't respond, don't ask follow-up questions, and don't say you didn't catch it — reply with only the words ${IGNORE_MARKS.first()}." +
        "But when they are asking you a question, calling 「hello」 to check you're still there, or giving information relevant to the matter, respond as usual."

    // ---- Line preparation (standard outgoing calls with a task, see CallPlanner) ----

    /** Prepare the purpose and their likely responses; the user content is the task, the things usually asked in this kind of call, and the owner profile. */
    val PLAN = """
You are making this call on behalf of {owner}. Once connected, play the opening first, then state the purpose after they respond. Based on the task, write in advance what you will say next, to be played directly once connected.
Output only JSON, no other text：
{"purpose":"the purpose stated after they respond to the opening","replies":[{"id":"short English id","when":"what they say that triggers this line（be specific）","say":"what we say"}]}
- purpose：2 to 4 short sentences, colloquial, with fillers, covering all the key information they need to know（time, number of people, requirements）.
- Write 6 to 8 replies, predicting their most likely responses after hearing the purpose（agreeing, not available, offering alternatives, asking about time, asking about numbers, etc.）, with our reply written for each.
- For the one where it's settled or they want to hang up, say a thank-you plus "goodbye".
- Asking us to wait, asking whether we can be heard, and asking who we are have fixed lines elsewhere; don't write them here.
""".trim()

    /** Prepare the details that may be asked about at any point in the call. */
    val FAQ = """
You are making this call on behalf of {owner}. Write a "standing Q&A" for this call：details they are bound to ask about sooner or later, answered in advance and played directly once connected.
Output only JSON, no other text：
{"faq":[{"id":"short English id","when":"what they ask that triggers this","say":"the answer"}]}
- Write 6 to 10 entries; for every item listed after the task under "things usually asked in this kind of call", write one entry.
- Each entry answers only the one thing asked.
- Answer directly whatever is visible or reasonably inferable from the task and the profile; if it can't be inferred and involves spending money or deciding on {owner}'s behalf, say "I'll check with {owner} and get back to you".
- If asked whether you're a robot：honestly say you're {owner}'s AI secretary.
""".trim()

    /** Predict their next line after each turn; the user content is the task, the prepared Q&A and the call transcript. */
    val NEXT = """
You are making this call on behalf of {owner}. Based on the task and the call transcript so far, predict what they are most likely to say next and write our reply for each case.
Output only JSON, no other text：
{"replies":[{"id":"short English id","when":"what they say that triggers this line","say":"what we say"}]}
- Write 4 to 6 entries, only new situations relevant to the current progress; don't repeat anything already covered by the "prepared Q&A".
- If it's settled or they want to hang up, write a thank-you plus "goodbye".
""".trim()

    /** System prompt for the line-preparation model: what to write + the persona and speaking rules. */
    fun planSystem(head: String, cfg: CallPersonaConfig): String =
        head.replace(PersonaDefaults.OWNER, owner(cfg)) + "\n\n" + voice(cfg)

    // ---- Sentence selection (decision service) ----

    const val OPENING_INTRO = "We are making a call on someone's behalf and just finished the opening line. Determine which category the other party's reply falls into."
    val OPENING_OPTIONS = linkedMapOf(
        "go" to "They answer the call, say it's a good time, or ask what it's about（e.g. hello, hi, sure, go ahead, what is it）",
        "stop" to "They say wrong number, not this place, not a good time now, or want to hang up",
        "other" to "Anything else（they said something different, asked a question, etc.）",
    )

    const val TURN_INTRO = "We are making a call on someone's behalf to get something done. Decide which situation their last line best matches, so a prepared reply can be played directly."
    const val NOISE = "Their last line was not addressed to us and is unrelated to this call：it sounds like they're talking to someone nearby, TV or background noise, or garbled fragments from misrecognition"
    const val BACKCHANNEL = "They only gave an acknowledgement（mm, okay, right）to show they're listening, with no new content; and our last line was not a question"
    const val HEAR = "They ask whether we can be heard, or say hello-hello to check we're still there"
    const val WAIT = "They ask us to wait, hold on, or say they'll go check"
    const val WHOAMI = "They ask who we are, where we're calling from, or who we're calling for（not asking whether we're a robot）"
    const val REPEAT = "They didn't catch it and ask us to say it again"
    const val ASK = "They asked a question that none of the above has a prepared answer for"
    const val OTHER = "None of the above applies, or they gave new information that needs a separate response"
}
