# Compose device tests fail during input initialization

Both test cases of [Personal assistant reply copy #644](https://github.com/wangzan101/Mika/issues/644) reported `NoSuchMethodException: android.hardware.input.InputManager.getInstance` during `Espresso.onIdle` initialization on their first run. Nothing has been clicked or long-pressed yet, so this result cannot be treated as a failure of the copy feature.

When diagnosing, check the Espresso version resolved by the **test APK**. The 3.5.0 pulled in indirectly by this Compose test took an unavailable reflection path on an SDK 37 device; the [Espresso 3.7.0 release notes](https://developer.android.com/jetpack/androidx/releases/test#espresso-3.7.0) list the fix for it. Specify the fixed version only in `androidTestImplementation`, rebuild and reinstall the test APK over the existing one, then run the same test case again; there is no need to adjust the phone's hidden API policy.

验证一次：同一台 SDK 37 设备、同一个 Dev 应用，仅覆盖测试包后，当时的回复复制用例(个人助手已退役,用例随之删除)从两条初始化失败变为两条通过，包括长按、拖选、全选和全文复制的剪贴板断言。

适用边界：上述堆栈出现在用例执行之前。另一种失败发生在刚覆盖安装后的**剪贴板回读**：同一台手机的剪贴板（`ClipboardManager`）允许写入，但因测试窗口尚未取得焦点而拒绝读取，断言得到 null。在那个用例里等待 `Activity.hasWindowFocus()` 后，按「覆盖安装 → 立即启动测试」复测通过。这个时序问题与 Espresso 初始化无关；如果已经读到了文字但范围不对，应检查回复组件的选区。
