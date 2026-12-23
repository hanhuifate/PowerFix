# PowerFix v3.6.3.2 测试版

**[下载测试版 APK](https://github.com/hanhuifate/PowerFix/releases/download/v3.6.3.2-test/PowerFix-v3.6.3.2-test.apk)** · [使用指南](https://github.com/hanhuifate/PowerFix/blob/v3.6.3.2-test/docs/usage.md)

本版针对无线调试已连接、手动长按电源键能打开 Gemini，但喊「小爱同学」仍出现小爱的情况。

- 未单独设置电源键长按时长时，尝试读取系统默认值。时长无法确认或超过 550 毫秒时仍会暂停模拟按键，避免误锁屏。
- 启动失败时，分别提示默认助理、语音服务、按键快捷方式、长按时长和圈搜进程等检查结果。

## 测试方法

1. 从同签名 v3.6.3 或 v3.6.3.1 直接覆盖安装，保留原配对。版本代码为 47，系统通常会阻止直接降级。
2. 保留小爱语音唤醒，关闭「长按电源键唤醒小爱」。在 PowerFix 先只开「小爱转接」，暂时关闭圈搜和息屏补救，点「应用设置」。
3. 启动成功后，回桌面喊一次「小爱同学」。如仍失败，请反馈页面提示文字，无需提供配对码、连接地址或完整日志。

实际兼容性仍需用户验证。应用内检查更新只提供[稳定版](https://github.com/hanhuifate/PowerFix/releases/latest)。

APK SHA-256 为 `17e76092a35494f0ab38d36e7bee6801845c56cc50d5fc70707f0c5d2b49cafb`。
