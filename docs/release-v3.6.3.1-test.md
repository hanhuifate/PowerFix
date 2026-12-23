# PowerFix v3.6.3.1 测试版

**[下载 v3.6.3.1 测试版 APK](https://github.com/hanhuifate/PowerFix/releases/download/v3.6.3.1-test/PowerFix-v3.6.3.1-test.apk)** · [使用指南](https://github.com/hanhuifate/PowerFix/blob/v3.6.3.1-test/docs/usage.md)

从 v3.6.3 可直接覆盖安装，保留原配对和设置。此包 versionCode 为 46，系统通常会阻止直接降级。应用内检查更新仍只提供[稳定版](https://github.com/hanhuifate/PowerFix/releases/latest)。

## 重启后恢复即圈即搜

- 修复单独开启圈搜或息屏补救时，自动恢复仍要求开启小爱语音唤醒的问题。
- 首次查找连接端口超时后会重新查找一次。启动辅助进程时增加等待时间，减少启动较慢时的误判。
- 需要手动恢复时，先解锁并连接可信 Wi-Fi，打开无线调试，再点「应用设置」。如未发现端口，请填无线调试主页「IP 地址和端口」冒号后的数字，点「使用已有配对连接」。无需先卸载。

## 小爱转接诊断

如果长按电源键能打开 Gemini，喊「小爱同学」却仍然出现小爱，请确认「小爱转接」已勾选并应用。亮屏解锁后喊一次，关闭浮窗再打开 PowerFix，查看「助手唤醒」页的状态。它会区分未收到可识别事件、为保护手势跳过、已发出唤醒请求等情况。

本版增加了排查信息，仍需在出现问题的设备上确认转接结果。反馈时提供系统版本和状态提示即可，请勿发送配对码、连接地址或完整日志。

APK SHA-256 为 `563a5cec4ae34270b653c3e3d191d1643e70e841886d53fbbd3f371d0544e9f4`。
