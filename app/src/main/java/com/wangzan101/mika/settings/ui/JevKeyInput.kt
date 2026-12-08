package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.settings.DecisionSettings

/**
 *The status of the API Key input box on the decision setting page: whether the box displays "Key borrowed from Gemini service provider" or "Explicit Key manually filled in by the user"。
 *
 * In the borrowing state, the input box displays the service provider's Key (so that users can see which one is used), but when it is handed over to
 *The explicit Key of [DecisionSettings.save] / [DecisionSettings.testModel] is an empty string:
 *Only if the explicit key is empty, the path of "rotating according to the Gemini service provider key pool" will be taken at runtime.。
 *Once the user manually changes the input box, it will be converted into an explicit Key, and the borrowed state will end.。
 */
internal data class JevKeyInput(val text: String, val borrowed: Boolean) {
    /**The explicit Key: borrowed state passed to [DecisionSettings] is an empty string, and the rest is the content of the box.*/
    val explicit: String get() = if (borrowed) "" else text

    /**The user manually changed the input box: it is an explicit Key from now on.*/
    fun typed(value: String): JevKeyInput = JevKeyInput(value, borrowed = false)

    /**The interface address has been changed: the old Key cannot be brought over, clear it and exit the borrowed state.*/
    fun endpointChanged(): JevKeyInput = JevKeyInput("", borrowed = false)

    companion object {
        /**When the page is opened: the empty explicit key is saved and it is currently the Google default, so it is borrowed from the Gemini service provider; otherwise, the saved explicit key is displayed.*/
        fun atStart(settings: DecisionSettings): JevKeyInput =
            if (JevPreset.of(settings.state.value) == JevPreset.Google && settings.apiKey().isBlank()) {
                JevKeyInput(settings.storedGeminiApiKey(), borrowed = true)
            } else {
                JevKeyInput(settings.apiKey(), borrowed = false)
            }

        /**Switch to Google default: when you come with another address or the Key has not been filled in the box, the service provider's Key will be displayed and return to the borrowed state.*/
        fun onGooglePreset(current: JevKeyInput, storedGemini: String, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged || current.text.isBlank()) JevKeyInput(storedGemini, borrowed = true) else current

        /**Switch to another preset (address changed): Clear the input box.*/
        fun onOtherPreset(current: JevKeyInput, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged) JevKeyInput("", borrowed = false) else current

        /**After successful saving: if the saved explicit key is empty, Google will continue to borrow it by default, otherwise it will be displayed according to the saved explicit key.*/
        fun afterSave(savedExplicit: String, savedIsGoogle: Boolean, storedGemini: String): JevKeyInput =
            if (savedExplicit.isBlank() && savedIsGoogle) JevKeyInput(storedGemini, borrowed = true)
            else JevKeyInput(savedExplicit.trim(), borrowed = false)
    }
}
