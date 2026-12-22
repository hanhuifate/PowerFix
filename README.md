# PowerFix 3.5.3

让 Android 长按电源键唤起默认数字助理。在支持的 HyperOS 设备上，还可以把「小爱同学」转给 Gemini。想让 Gemini 读屏和操作应用时，再配置手机 MCP。

**[下载 v3.5.3 APK](https://github.com/hanhuifate/PowerFix/releases/download/v3.5.3/PowerFix-v3.5.3.apk)** · [使用指南](docs/usage.md) · [手机 MCP 配置](phone-bridge/README.md) · [本版变化](docs/release-v3.5.3.md) · [最新稳定版](https://github.com/hanhuifate/PowerFix/releases/latest)

## 需要开哪些权限

按用途选择即可。Google 和 PowerFix 各有自己的权限页，「助手修复」与「手机控制」也是两个独立的无障碍服务。

| 想做什么 | 给谁开、在哪里开 | 什么时候可以跳过 |
| --- | --- | --- |
| 长按电源键唤醒 Gemini | 选 Google 为默认数字助理。在 PowerFix 点「应用设置」，按提示授予设置写入权限 `WRITE_SECURE_SETTINGS` | 已授权且默认助理正确时，无需反复配对。无需开启无障碍 |
| 开机后自动修复 | PowerFix → 助手唤醒 → 后台维护 → 允许后台自启动，在系统列表允许 **PowerFix** | 只手动应用设置时可跳过 |
| 即时修复、唤醒轻振 | 进阶选项 → **PowerFix 助手修复**，按需在系统无障碍中开启 | 普通自动修复和 MCP 均可独立使用 |
| 小爱语音转接 | 开启小爱原生语音唤醒，完成 PowerFix 本机无线配对，勾选「小爱转接」并应用 | 只用电源键时可跳过。PowerFix 不录音 |
| 锁屏显示 Gemini | HyperOS 给 **Google** 允许「锁屏显示」，再在 Gemini 设置开启「在锁屏状态下使用 Gemini」 | 只在解锁后使用时可跳过 |
| 定闹钟、开手电筒、调音量、打开 App | 在 Gemini 手机端关联「设备助手」。手电筒和音量还需要 Google 为默认数字助理 | 无需 PowerFix 手机控制或 MCP |
| 读通知、按姓名拨号 | 分别给 **Google** 开通知访问，或电话和通讯录权限 | 只用唤醒或 MCP 时无需开启。导入联系人另需授权 PowerFix |
| MCP 读屏和操作 | 系统无障碍开启 **PowerFix 手机控制**。HyperOS 切换应用还要给 **PowerFix** 允许「后台弹出界面」 | 只有跨应用读屏和操作才需要。普通 MCP 无需无线调试、Root 或 Shizuku |

在「助手唤醒 → 唤醒权限检查」可进入对应应用的权限页。**Google 的后台弹出权限用于显示助手，PowerFix 的同名权限用于 MCP 打开其他应用。** 灰色小勾表示已核实，显示「去核对」时请打开系统页面确认。[完整权限说明与撤销方法](docs/usage.md#权限说明)

## 第一次设置唤醒

1. 安装 APK，打开 PowerFix。小米、Redmi 用户先**关闭「长按电源键唤醒小爱」**，避免抢占长按动作。想用小爱转接，请保留小爱的「语音唤醒」。
2. 点「应用设置」。如需授权，Android 11 及以上连上可信 Wi-Fi，允许配对通知，在无线调试页点「使用配对码配对设备」。保持弹窗打开，下拉展开 PowerFix 通知，输入六位码并发送。完成后自动应用，可关闭无线调试。
3. 先在亮屏解锁时长按电源键。确认能唤起后，再按需配置[息屏唤醒](docs/usage.md#息屏唤醒)或[小爱语音转接](docs/usage.md#用小爱同学唤起-gemini)。息屏补救针对 Redmi K80（zorn、Android 17），其他机型请以应用提供的选项为准。

小爱转接脚本重启后需要重新启动。「重启后自动恢复转接」会在首次解锁并接入可信 Wi-Fi 后尝试临时开启无线调试。手机 MCP 的「重启解锁后恢复」单独配置，使用固定域名，普通屏幕操作无需 ADB。[配对、电脑授权与重启排障](docs/usage.md#首次使用)

## 连接 Gemini 和手机 MCP

1. **手机端**　打开「扩展功能」，展开最下方默认收起的「手机 MCP」。开启「PowerFix 手机控制」，在系统无障碍中允许同名服务。HyperOS 用户核对上表的后台弹出权限。
2. **先试计算器**　选择「临时隧道」「逐次确认」「10 分钟」。展开「应用范围与高级选项」，核对列表，首次建议只保留计算器。点「启动手机 MCP」并确认，等上线后点「复制 Gemini 连接地址」。
3. **网页版**　在 [Gemini](https://gemini.google.com/) 打开「设置 → 关联应用 → 添加自定义应用」，粘贴完整地址并连接。**用鼠标左键点击「可执行操作」，改为「允许」。** 手机上的逐次确认仍然有效。入口和账号条件见[接入指南](phone-bridge/README.md#先检查-gemini-入口)。
4. **验证和断开**　手机亮屏解锁，在新对话选择 `@PowerFix Phone Bridge`，发送「打开计算器，点一次数字 7，再读屏确认」。用完点「立即断开」。折叠面板不会断开。

**连接地址含密钥。** 只粘贴到连接器设置，不要放进对话、截图或公开仓库。「自动放行」允许持有地址的人在手机解锁时直接操作授权范围内的应用，包括加购和进入结算页。下单和付款需本人接手。Android 14 及以上在控件不可用时可自动使用本机 OCR，截图留在手机，识别出的文字和位置会交给连接方。

[固定域名与重启恢复](phone-bridge/README.md#固定域名与重启恢复) · [自建中转](phone-bridge/README.md#自建-https-中转) · [连接失败与 404](phone-bridge/README.md#示例与排障)

## 安装与更新

下载发布页里的 `PowerFix-v3.5.3.apk` 即可，同签名直接覆盖。已有用户可在「扩展功能 → 检查更新」查询 GitHub 稳定版。系统安装确认由本人完成。升级后若旧连接仍按原权限运行，先断开再核对范围并重新确认。[更新与签名说明](docs/usage.md#检查更新)

## 构建

首次构建会按 tunnel_lib.py 中的版本下载并核对两个架构的 cloudflared 包，也可预先放在 third_party/cloudflared/。Windows 上使用 Python 3.9+、JDK 17、Android SDK Platform 35 和 Build Tools 35.0.1。

```powershell
python build.py --test --sdk 'D:\Android' --output 'PowerFix-unsigned.apk'
```

该命令输出已对齐的未签名 APK。覆盖安装要求签名证书与手机上已安装的版本一致。签名密钥与密码由本机另行提供。

v2.0 至 v3.5.3 与使用新发布证书的 v1.9.1 采用同一签名，证书 SHA-256 指纹为 `660e10bd7861776179393037c8703e93ed61a7f7f53c55d427958a7fc71b31b9`。不同签名的版本无法直接覆盖。

PowerFix 使用 Android 自带的无线配对授权，配对身份由 Android 密钥库加密保存，连接完成后关闭 ADB 会话。连接只接受本机地址。配对会授予 PowerFix 自身 `WRITE_SECURE_SETTINGS`，并在符合条件时通过 Android 角色服务设置 Google 助理。应用会核对默认助理和电源键设置。
