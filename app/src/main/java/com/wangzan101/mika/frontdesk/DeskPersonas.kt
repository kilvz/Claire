package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.frontdesk.DeskPersona
import com.wangzan101.mika.core.prompt.PersonaPrompt

/**
 * The persona the front desk uses right now, resolved the same way as background tasks (see RunPrepStages): the active one selected in settings, the same for all conversations;
 * When none is selected, it's the default form of address with no persona layer. Resolved once per chat turn and once per call connection.
 */
fun deskPersona(app: MikaApp): DeskPersona {
    val persona = app.personas.active()
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
