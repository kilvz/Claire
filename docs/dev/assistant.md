#Default digital assistant

Users can select Claire as the "default digital assistant" in Android system settings. Afterwards, press and hold the power button/home button (or swipe up on each corner) to call out Claire, and the system will hand over the current screen at the same time, without the need for a floating capsule. This is **additional entrance**: the capsule, the "ask this screen" in the capsule sector, press and hold to speak, the phone's built-in voice recognition, whether Claire is the default digital assistant or not, it is the same as before.

## Components

- **Entrance** (`app/assist/`, the full name registered in the list cannot be changed):
- `MikaVoiceInteractionService`: The assistant service recognized by the system does nothing but declares (`res/xml/voice_interaction.xml`: session service, recognition service, `supportsAssist`; not called on the lock screen).
- `MikaVoiceSessionService`: Create a new `AssistantSession` every time it is called.
- `MikaRecognitionService`: Placeholder identification service. Android requires the assistant to also have a recognition service. When selected as the assistant, the system will replace the "default speech recognition" with it. It does not recognize it and directly returns an error to the client.
- **Function**(`app/assistant/`):
- `AssistantSession`: The session itself is drawn in the session window provided by the system (no floating window permission is required); the interface is in `assistant/ui/AssistantPanel.kt`.
- `AssistScreen`: Turn the screen handed over from the system into `CapturedScreen`, which is the same as the capsule.
- `AssistantRole` / `ui/AssistantRoleRow.kt`: That line in the settings.

## After calling out

1. `onPrepareShow` See if the system provides screen structure (`SHOW_WITH_ASSIST`) and screenshots (`SHOW_WITH_SCREENSHOT`) this time. Once both are available (or wait up to 2.5 seconds), start sorting out this screen. When the user turns off "Use text/screenshots on the screen" in the system settings, these two items will not be given.
2. Organize (`AssistScreen.build`):
- App: `activityComponent` in the front window, if not, use the package name given by the system; Claire does not have a screen.
- Screenshot: If the system does not provide it, or it is almost completely black (protected page), press "Cannot see this screen" to process it, just like when the capsule cannot be taken. Save image as JPEG.
- Text: First, take the text and description layer by layer from `AssistStructure`, calculate it as the absolute position on the screen (window offset + node position − parent node scroll), change the center point to 0-999, and the password box (the input type or auto-fill prompt is password) is only marked "password" without taking the word. Pure logic is in `core/screen/user/AssistScreenText.kt`, and capsules share `UserScreenText.lines`.
- When the text cannot be retrieved (many apps do not fill in the structure), if the accessibility service is turned on, the interface tree will be read as a capsule (`MainScreenCapture.build`), and if the accessibility service is not turned on, local text recognition will be performed on the screenshot (up to 4 seconds).
- When this App is not open to Claire (application access rules), the panel directly asks whether it is allowed or not, which is the same set of choices as the capsule.
3. Panel: A thumbnail says "X will be added to this screen", you can click "Not". Below is the input box, microphone and send. Clicking on the microphone means taking dictation into the input box, pressing and holding it for about 300 milliseconds means holding down to speak, and releasing it to speak; the dictation and capsule are the same `CapsuleTalk`, and the prompts about permissions, identification of service failure, etc. are also the same as those in the capsule.
4. Send (`CapsuleController.handIn`, in `capsule/CapsuleHandIn.kt`): sends to the conversation in the card that `expand()` expands (the status entry in the fan; the one opened by tapping the capsule when something urgent happens), the same as sending a message with the screen attached via the screenshot button in that card (interjecting while a run is in progress, answering when Claire asks you, continuing the most recent conversation or starting a new one when idle). This differs from "Ask this screen" in the fan: that one opens a separate new conversation while a task is still unfinished, without interjecting into that task. When the card is not accepting input at the moment (takeover, confirming), the assistant path sends to the conversation that would be used when idle. When a screen is attached, it saves the image, re-checks openness and assembles the message via `chat/UserScreenSend.kt`; the capsule has also been changed to call it for this part. When learning a skill, it is blocked following the capsule's prompt. After sending, the panel closes and a light toast says where it was sent.

## Relationship with speech recognition

After being selected as an assistant, the system's "default speech recognition" becomes Claire's placeholder service. In order not to affect Claire's own dictation:

- `SystemSpeech.services` and `SpeechServiceMic` are not considered Claire's own services.
- When the default recognition is Claire's own (`SystemSpeech.defaultIsSelf`, pronounced `voice_recognition_service` in `Settings.Secure`), `SystemSpeech.attempts` does not try the default entrance, but directly tests the other services registered on the mobile phone (only one is tried), so the mobile phone's own recognition is still available.
- Known limitations: **Other Apps** will directly fail when using the system's default recognition until the user switches the assistant back or selects another default recognition in the system.

## Settings

A group of "Set as Default Digital Assistant" at the bottom of the suspension capsule settings page: shows whether Claire is currently (`RoleManager.isRoleHeld(ROLE_ASSISTANT)`, re-read when returning to the page), click to open the system's "Assist and Voice Input", if not, it will be "Default Application", and the settings homepage will not be opened again. Ordinary apps cannot apply for this role by themselves; when the built-in assistant (shell) is connected and has not been set up, there is an extra line "Use the built-in assistant to set up with one click" and execute `cmd role add-role-holder android.app.role.ASSISTANT <package name>`, which will have the same effect as the user selecting it in the system.

## Nothing done

- Don’t use content (web addresses, structured data) actively handed over to the assistant by the app.
- No shouting on the lock screen; no hot words to wake up.
- `voice-interaction-service` in the list does not have a separate attribute to switch "screen structure/screenshot required". Whether it is given or not is determined by the calling method and system settings.

## Verify

```sh
adb shell cmd role add-role-holder android.app.role.ASSISTANT com.wangzan101.mika
adb shell cmd role get-role-holders android.app.role.ASSISTANT
adb shell cmd voiceinteraction show # Or long press the power key/home key
adb shell cmd role remove-role-holder android.app.role.ASSISTANT com.wangzan101.mika
```

After canceling, the system's default voice recognition may not automatically change back to the original one. If necessary, reselect it in the system settings.
