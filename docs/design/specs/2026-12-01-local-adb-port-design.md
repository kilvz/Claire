# Native adb port: you can launch the mobile assistant without wireless debugging

## Intention

Mobile phone operation relies on the built-in assistant (`com.wangzan101.mika:helper`). The assistant is gone and has to be pulled up again. Now Claire has only one way to pull it up by himself: wireless debugging + pairing. Mobile phones without wireless debugging entrance (actually tested Nubia, mobile phones with Android 10 and below do not have this) can only use USB startup commands, so the assistant is stopped, Claire is updated, and the phone is restarted. Each time, the user has to plug in the cable and run `usb-start.sh` on the computer. This is too high a threshold for ordinary users.

The goal is to reduce the number of plug-ins on these mobile phones to "at most once per boot": the assistant stops, Claire updates, Claire pulls it up in the background, and the user cannot feel it.

## Goals / What not to do

- Goal: The user plugs in once (after powering on), and then before the next restart, if the assistant is stopped or Claire is updated, Claire can restart the assistant without relying on the computer.
- Target: This is a mechanism that exists in the original version of Android (AOSP) and is a common approach that can be used by all Android phones; phones with wireless debugging will still give priority to the existing pairing route.
- Do not do: No need to plug in the cable after powering on. After adbd restarts, it returns to only recognizing USB. To keep the listening port, root (`persist.adb.tcp.port`) is required. The existing "start with root" covers this situation.
- DON'T DO: Change existing wireless debugging pairing, Shizuku, root routes.

## Principle

In addition to USB, the original adbd for Android can also monitor on the TCP port: once the computer runs `adb tcpip 5555` via USB, adbd will restart to "USB + TCP 5555" until the next time it is turned on. This port uses old adb authentication (RSA key), not TLS pairing for wireless debugging:

1. After connecting, adbd sends AUTH TOKEN (a random number).
2. The client uses its own RSA private key to sign back AUTH SIGNATURE; if the key is trusted, connect directly.
3. When the client is not trusted, the client sends AUTH RAPUBLICKEY (public key + name), and the phone pops up "Allow USB debugging?". After the user checks "Always allow" and clicks "Allow", the key is recorded in the system's trust list and can be connected directly in the future.

Claire's ready-made adb identity (`AdbIdentity`) is RSA-2048, and the public key format (`adbPublicKey`) has been used during pairing and can be reused directly here. Claire is connected to the local `127.0.0.1:5555`, which does not go through Wi-Fi and is not affected by AP isolation. It can be used even without Wi-Fi.

## Practice

### 1. Connection: Support old RSA authentication

`AdbConnection` now reports UNAUTHORIZED ("not a wireless debugging port") when receiving AUTH during the handshake. Change to:

- Received AUTH TOKEN: Sign back SIGNATURE with the identity private key (adb's signing method: Sign the 20-byte token in the PKCS#1 v1.5 format of SHA-1).
- When TOKEN is received again (the signature is not recognized): send RSAPUBLICKEY, and then wait for CNXN. This step requires waiting for the user to click Allow on the mobile phone. The timeout is relaxed to about 60 seconds. During this period, the interface prompts "Check Always Allow in the mobile phone pop-up box and click Allow."
- CNXN received: Connected, multiplexed like TLS route.

The handshake itself can distinguish between two types of ports: the one that returns STLS is the wireless debugging port, and the one that returns AUTH is the tcpip port. No additional judgment is needed.

### 2. One command: open port + start assistant

Without opening a new boot branch, use the existing USB boot command and add the port opening in front:

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

- When `adb tcpip` returns, adbd often has not restarted, so `wait-for-device` will be released immediately. The next one will hit `error: closed` (confirmed by the real machine), so it will stop for 3 seconds first. `sleep 3` can be used in bash, zsh, and PowerShell.
- Use a semicolon to connect: `adb tcpip` does not work (for example, the system does not allow it), still start the assistant and return to the current USB route.
- The port is fixed at 5555 (`AdbConnectPort.TCPIP_PORT`), no scanning or caching.

### 3. Authorization: Ask the assistant once when handing over

When the assistant from the computer is handed over (no pairing, no root, no Shizuku), the engine only asks once in this process: Use the pairing key to connect to `127.0.0.1:5555`. If the signature is not recognized, hand over the public key. The mobile phone will pop up "Allow USB debugging". After the user clicks permission, he will write down "The local port is authorized." If the port is not open, it cannot be connected, and nothing happens, just like now.

### 4. Resurrection Assistant: The engine is ranked first in wireless debugging

- `HelperRestart` Added `HelperRestart.LocalPort`: when the local port is authorized, the assistant can be restarted by it after it is stopped. The order is: after pairing and wireless debugging, go to `HelperRestart.Wireless`, then `HelperRestart.LocalPort`, and again `HelperRestart.UsbCommand`.
- When the watchdog starts the assistant, the local port has been authorized and starts from 5555 (no Wi-Fi or wireless debugging required). `BuiltinShellManager.launchHelper` and the local port share the same exec/handover code, but the connection methods are different.
- Unable to connect (the port is closed, most likely after a restart): If it is not paired, it will report `BuiltinShellFailure.UsbHelperStopped`, and the interface will still give the USB command; if the key is not recognized (UNAUTHORIZED), the authorization mark will be cleared. Once paired, continue wireless debugging.
- `RecoveryPolicy` just booted and restored, no changes were made. After Claire was updated, the existing restart logic started the engine and naturally followed the above path.

### 5. Interface

No new pages will be added. The success page and setting page give new instructions according to `HelperRestart.LocalPort` (13 languages): If the assistant is stopped before restarting, Claire will be restored automatically without plugging in the cable; after restarting, plug in the cable and run the command again. In other places, `HelperRestart.LocalPort` is treated as `HelperRestart.UsbCommand` (USB command card is displayed, wireless debugging step is skipped).

### 6. What can be done in the future

- For mobile phones that cannot recognize wireless debugging (Android 10 and below, the settings page cannot be opened, and manufacturers are known to have removed this item), put the USB command in front of the boot.
- For aggressive system management in the background, the completion page prompts you to add Claire to the auto-start and power-saving whitelists.

## Risk (only mentioned, without limitation)

- After `adb tcpip` is opened, adbd monitors 5555 on all network cards, and devices in the same LAN can connect to this port. The other party still needs to click Allow on the phone to connect, but a port that can be tried will be exposed under public Wi-Fi. Automatically closes after restarting.
- Running `adb tcpip` will restart adbd. The running processes started by adb will be taken away (including the previous assistant), and the command will then restart the assistant.

## test

- Single test: Old-fashioned authentication can be connected with a recognized key signature; for unrecognized keys, hand in the public key at `offerKey` and be allowed to connect, otherwise it will report UNAUTHORIZED; the engine will only ask for authorization once when handing over the assistant from the computer; when the assistant is started through the local port when authorized but not paired, `BuiltinShellFailure.UsbHelperStopped` will be reported when the port is not open.
- Real device (Nubian, no wireless debugging), verified:
1. After running the assistant, Claire hands over the public key via 127.0.0.1:5555, and the phone pops up "Allow USB debugging". After allowing, write down the authorization.
2. Kill the helper process and Claire will bring it back up in a few seconds via the local port.
3. Overwrite and install the new version of Claire. If Claire is not opened, the assistant will get up within 5 seconds.
4. Three minutes after unplugging and turning off the screen, the port and assistant are still there.
- Real machine (Honor, USB): After confirming `adb tcpip`, `wait-for-device` will hit `closed` without pausing. After adding `sleep 3`, it will be normal.
- Not verified yet: prompts and recovery after restarting the phone.
