# PowerFix v3.6.2

**即圈即搜现已支持左右两个横屏方向。** Redmi K80（`zorn`，Android 17）主用户可在正向竖屏和横屏下使用，底部横条隐藏时也能触发。下载 **PowerFix-v3.6.2.apk** 即可同签名覆盖安装，versionCode 为 44。

## 横屏怎么用

已经开启圈搜的用户可沿用原来的开关和时长，无需新增权限。解锁后等画面横过来，单指按住**朝下的长边正中央**。出现 Google 圈搜界面后松手，圈选或点按目标。若应用固定为竖屏，仍按竖屏画面的底部操作。

手指明显移动、提前松开、多指触摸，或触发前检测到屏幕方向变化，都会取消本次长按。转屏后松手再按即可。

## 首次开启

1. 将 Google 设为默认数字助理，开启「使用屏幕和应用数据」。Google 应用需支持圈搜。
2. 在 PowerFix 的「助手唤醒」打开「长按底边即圈即搜」，点「长按时长」选择快速 **350 毫秒**、标准 **520 毫秒（默认）** 或稳妥 **800 毫秒**。
3. 点「应用设置」，按提示授权写入设置并完成本机无线调试配对。显示「即圈即搜运行中」后可关闭无线调试。换档或关闭圈搜后也要点「应用设置」。

圈搜默认关闭，无需 Root、Shizuku、PowerFix 无障碍或悬浮窗权限。开启期间，本机 ADB 辅助进程持续接收触摸事件，在手机上判断长按，不保存或上传触摸轨迹。触发后由 Google 处理当前屏幕内容。

[完整使用指南](https://github.com/hanhuifate/PowerFix/blob/v3.6.2/docs/usage.md#长按底边即圈即搜) · [权限速查](https://github.com/hanhuifate/PowerFix/blob/v3.6.2/README.md#需要开哪些权限) · [手机 MCP 配置](https://github.com/hanhuifate/PowerFix/blob/v3.6.2/phone-bridge/README.md)

APK SHA-256 为 `3530b3073f77348eaff507586b5d493812ba9d7c79e4aacdcfd03bbaac4e3c14`。
