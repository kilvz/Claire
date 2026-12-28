# Take over the App on the user's screen

When the user says "Help me on this page..." "In this App...", the model calls `phone_take_user_app`. It moves the entire task of the top app on the user's screen (home screen, display 0) into Claire's virtual screen, and stops it on the page the user is looking at without reopening it. After that, the model reads the screen, clicks, and inputs as usual, and the user's screen is freed for continued use.

## Process

1. **`phone_take_user_app`**: Use the built-in assistant to check the top task on the home screen and its package name, skipping the desktop, system interface and Claire itself. Then call `moveTask(task, Claire's screen)`, wait until it reaches the top, and then set it as the target App (`_target`) for this task.
2. **Back to the bottom**: When the system refuses to move, or the task happens to be gone, return to today's method and open the same App (`openApp`) on Claire's screen as usual. The result will say "It may not be on the page the user just had." When there is no App on the home screen, return to `no_user_app` and the model will ask the user which App they want.
3. **Finished**: The prompt word requires the model to ask the user "Put your screen back?" using `ask_user`. If the user wants it, call `phone_present_to_user`. In this step, first put down the target (to prevent the "target has been moved" guard from pulling it back), then move the task to the top of the home screen; if it cannot be moved, restore the target and report the error truthfully.
4. **Do not put it back**: When the user does not want to put it back, the App will still be processed at the end of the task according to the `phone_app_after_task` rules, and will stay in the background by default.

## code

- core: `cap/phone/UserScreenTools.kt` (TakeUserApp, PresentToUser), `ScreenPort.takeUserApp` / `presentToUser` are unsupported by default. AppAccessScreenPort and LazyPhoneScreen are passed as is.
- app: `cap/phone/a11y/UserAppHandoff.kt`, owned by AndroidScreen.
- The original path remains unchanged: `hand_to_user` (temporarily handed over to the user and then brought back), ScreenSpill to pull back the app that pops Claire to the home screen, and finishDisplay at the end of the task.

## Not done yet

Operate in place on the home screen (don’t move the task, just tap the user’s screen). Now all actions are directed towards Claire's virtual screen; to change it to be able to operate on display 0, the entire chain of AgentDisplay, screenshots, and screen reading needs to be moved. This time, only "open on Claire's screen as usual" is used.
