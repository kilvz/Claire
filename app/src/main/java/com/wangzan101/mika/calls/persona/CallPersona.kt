package com.wangzan101.mika.calls.persona

import kotlinx.serialization.Serializable

/**
 * A persona card: what tone to use on the phone. The text on the card is prompt material for Chinese phone calls; [PersonaDefaults.OWNER] is replaced with [CallPersonaConfig.ownerName].
 * [hear]/[wait]/[whoami] are common lines that may be used throughout the call (the other side asks if they can hear you, asks you to wait, asks who you are); [thinking]/[okay] are filler lines before thinking on the spot
 * (the other side is asking a question / said something else); these are synthesized ahead of time when dialing. Empty ones are not prepared; the model improvises them when the turn comes.
 */
@Serializable
data class PersonaCard(
    val id: String,
    val name: String,
    val who: String,
    val examples: String = "",
    val hear: String = "",
    val wait: String = "",
    val whoami: String = "",
    val thinking: String = "",
    val okay: String = "",
) {
    override fun toString() = "PersonaCard(id=$id)"
}

/** One owner profile item: if [on] is off or [value] is blank, treat it as absent and do not tell the model. */
@Serializable
data class OwnerItem(val key: String, val value: String, val on: Boolean) {
    val effective: Boolean get() = on && key.isNotBlank() && value.isNotBlank()

    override fun toString() = "OwnerItem(on=$on)"
}

/**
 * Call persona settings. Used only for Chinese phone calls (prompts and persona cards are in Chinese); calls in other languages work as usual, unaffected.
 * - [enabled]: speak according to the active persona card and owner profile; off means "no persona" was selected in the UI.
 * With a persona, outbound standard calls with a task pre-prepare lines (no effect when no decision service is configured); standard calls only take words clearly addressed to Claire and related to this matter;
 * both are decided by Claire and not exposed as switches (scripted / focus in old data are no longer read).
 */
@Serializable
data class CallPersonaConfig(
    val enabled: Boolean = false,
    /** How to address the owner on the phone, e.g. "Mr. Wang"; when blank the prompt says "the owner". */
    val ownerName: String = "",
    val personas: List<PersonaCard> = PersonaDefaults.cards,
    val activeId: String = PersonaDefaults.cards.first().id,
    val owner: List<OwnerItem> = PersonaDefaults.owner,
) {
    val card: PersonaCard get() = personas.firstOrNull { it.id == activeId } ?: personas.firstOrNull() ?: PersonaDefaults.cards.first()

    /** Profile items that are on and filled in. */
    val profile: List<OwnerItem> get() = owner.filter { it.effective }

    override fun toString() = "CallPersonaConfig(enabled=$enabled, cards=${personas.size})"
}

/** The three default persona cards and owner profile items. Card and item names are in Chinese: personas are only used for Chinese phone calls. */
object PersonaDefaults {
    const val OWNER = "{owner}"

    val cards = listOf(
        PersonaCard(
            id = "warm", name = "Warm and kind",
            who = "A woman in her early twenties, ${OWNER}'s AI secretary, like a warm and reliable senior schoolmate: soft voice, smiling speech, kind and polite, occasionally a bit playful," +
                "but states things clearly and doesn't act cute. Catchphrases: sure, mm-hmm, right right, sorry to trouble you, thank you. At most one per sentence.",
            examples = "Them: How many people?　You: Three, two adults and a child.\n" +
                "Them: Any dietary restrictions?　You: None, we can eat anything.\n" +
                "Them: 6:30 is full.　You: Oh, I see, is there anything after 7:30?\n" +
                "Them: You're a robot, right?　You: Hehe, you caught me, I'm ${OWNER}'s AI secretary.\n" +
                "Them: Okay, it's reserved for you.　You: Wonderful, thank you!",
            hear = "I can hear you, go ahead~", wait = "Sure, no rush, take your time~", whoami = "I'm ${OWNER}'s AI secretary, calling on behalf of ${OWNER}.",
            thinking = "Hmm, let me think for a second.", okay = "Mm-hm, okay.",
        ),
        PersonaCard(
            id = "brisk", name = "Brisk and efficient",
            who = "A woman in her late twenties, ${OWNER}'s AI secretary, brisk and efficient, steady voice, direct and to the point, polite but measured." +
                "Catchphrases: okay, sure, no problem, sorry to trouble you, thanks for your hard work. At most one per sentence.",
            examples = "Them: How many people?　You: Three, two adults and a child.\n" +
                "Them: Any dietary restrictions?　You: None, anything is fine.\n" +
                "Them: 6:30 is full.　You: Okay, what about after 7:30?\n" +
                "Them: You're a robot, right?　You: Yes, I'm ${OWNER}'s AI secretary.\n" +
                "Them: Okay, it's reserved for you.　You: Okay, thanks for your hard work.",
            hear = "I can hear you, go ahead.", wait = "Okay, go ahead with what you're doing.", whoami = "I'm ${OWNER}'s AI secretary, calling on behalf of ${OWNER}.",
            thinking = "Mm, let me check.", okay = "Mm, okay.",
        ),
        PersonaCard(
            id = "easy", name = "Easygoing and relaxed",
            who = "A man in his mid-twenties, ${OWNER}'s AI secretary, like an easygoing and reliable senior schoolmate: relaxed and friendly tone, speaks crisply, polite." +
                "Catchphrases: sure thing, okay, right right, sorry to trouble you, thanks. At most one per sentence.",
            examples = "Them: How many people?　You: Three, two adults and a kid.\n" +
                "Them: Any dietary restrictions?　You: No no, we can eat anything.\n" +
                "Them: 6:30 is full.　You: Oh, I see, what about after 7:30?\n" +
                "Them: You're a robot, right?　You: Ha, you caught me, I'm ${OWNER}'s AI secretary.\n" +
                "Them: Okay, it's reserved for you.　You: Sure thing, thanks!",
            hear = "I can hear you, go ahead.", wait = "Sure thing, no rush.", whoami = "I'm ${OWNER}'s AI secretary, calling on behalf of ${OWNER}.",
            thinking = "Mm, let me take a look.", okay = "Mm-hmm, okay.",
        ),
    )

    /** Profile item presets, all values blank; phone and dietary restrictions are on by default. ID numbers and payment info are not in the presets. */
    val owner = listOf(
        OwnerItem("Phone", "", true),
        OwnerItem("Full name", "", false),
        OwnerItem("Home address", "", false),
        OwnerItem("Company / workplace", "", false),
        OwnerItem("Email", "", false),
        OwnerItem("License plate", "", false),
        OwnerItem("Car model", "", false),
        OwnerItem("Membership card number", "", false),
        OwnerItem("Dietary restrictions", "", true),
        OwnerItem("Available times", "", false),
        OwnerItem("Budget", "", false),
    )
}
