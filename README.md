# PowerFix 2.1

[下载最新公开稳定版](https://github.com/hanhuifate/PowerFix/releases/latest)。

[下载 v2.0 预发布通用 APK](https://github.com/hanhuifate/PowerFix/releases/tag/v2.0)。

v1.9.1 在默认密度和高分辨率下都使用 Gemini 主题图标，并为圆形图标入口使用同一资源。在 Redmi K80 上，重新加载 HyperOS 的应用信息进程后，已确认应用信息页显示新图标。

## 权限说明

| 权限或系统设置 | 用法 |
| --- | --- |
| `WRITE_SECURE_SETTINGS` | 自动修复所需。PowerFix 用它写入语音助手服务和长按电源键设置。已有授权的同签名升级通常会保留授权。 |
| 无线调试与网络访问 | 首次授权时，手机内配对使用 Android 无线调试的六位码。网络权限用于发现并连接本机的配对服务。授权成功后可以关闭无线调试，日常修复使用 Android Settings API。 |
| `RECEIVE_BOOT_COMPLETED` | 接收 Android 开机广播，检查设置并安排补查。系统根据应用清单授予，无需手动配置。 |
| HyperOS 后台自启动 | 希望手机重启后自动检查时，从 PowerFix 的「自动修复」点「打开后台自启动设置」，在系统列表允许 PowerFix。 |
| 无障碍服务 | 进阶选项，按需开启。亮屏解锁时监听设置变化并即时修复，息屏暂停监听。服务无需读取屏幕内容、接收窗口事件或操作界面。 |

## 首次使用

1. 确认已安装并启用 Google 应用。也可以先在系统里选好自己要用的助理。
2. 在 Android 11 及以上的手机开启开发者选项和无线调试。打开 PowerFix，点「打开无线调试设置」。
3. 用分屏同时打开设置与 PowerFix。在系统无线调试页面打开配对码弹窗，在 PowerFix 内填写六位码并提交。
4. 没选默认助理或仍是小爱时，PowerFix 会为手机主用户设置并核对 Google 的默认助理角色。成功后试一次长按电源键。已有授权且已选助理的设备可直接点「应用设置」。

Android 7 到 10 可以通过已授权的电脑 ADB 授予设置写入权限，然后在手机上打开 PowerFix 点「应用设置」。

```sh
adb shell pm grant com.operit.powerfix android.permission.WRITE_SECURE_SETTINGS
```

## v2.1 自动修复

- 常规模式保持 PowerFix 的「自动修复」开启。HyperOS 上使用「打开后台自启动设置」进入系统页面，允许 PowerFix 接收开机广播。约 15 分钟的补查由系统闹钟调度。
- 如需亮屏时即时修复，展开「进阶选项」，点「打开无障碍设置」，然后在系统列表开启「PowerFix 助手修复」。系统绑定时检查一次助手配置。服务无需读取屏幕内容、接收窗口事件或操作界面。[Android 无障碍服务](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)
- 亮屏且已解锁时监听两项设置。语音服务为空且目标助理的语音服务可用时才写回，电源键偏离 `5` 时才修正。息屏注销监听，解锁后重新注册。关闭「自动修复」会撤销监听和补查闹钟。
- 系统投递开机、解锁或应用更新广播后，PowerFix 校验助手设置，提交必要的写入后结束广播任务。`LOCKED_BOOT_COMPLETED` 可在首次解锁之前触发。首次授权保留时，此流程直接访问 Settings API，关掉无线调试也能工作。[Android 开机广播](https://developer.android.com/privacy-and-security/direct-boot)
- 一条约 15 分钟的非精确闹钟提供低频补查。Android 可能在 Doze、后台受限等情况下推迟闹钟，部分系统也会限制清单中的解锁广播。配置恰好在两次触发之间丢失时，恢复可能延后。[Android 闹钟调度](https://developer.android.com/develop/background-work/services/alarms) [Android 广播限制](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions)
- 应用没有前台服务和通知，设置界面从最近任务排除。无障碍服务会显示在系统设置中，绑定期间系统可能保留 PowerFix 进程。强行停止后，可在无障碍设置中核对服务状态。
- `adb logcat -s PowerFix:*` 可查看 `trigger=accessibility|boot|unlock|install|alarm|resume|observe`。广播完成时记录 `elapsed_ms`，写入确认后记录 `result=FIXED`。

## v2.0 亮屏守护记录

- 「亮屏守护」默认开启。获得系统设置写入权限后，PowerFix 启动一个独立的前台服务，服务通知静音并显示「守护中」。关闭开关会停止服务和屏幕事件监听。
- 亮屏且已解锁时先检查一次，然后每 8 秒检查。通过 Settings API 读取语音助手服务和长按电源键配置。服务值为空时才写入当前默认助理，电源键值偏离 5 时才修正。锁屏或息屏会撤销后续轮询，解锁重新开始。轮询器没有网络请求和唤醒锁。
- 开机、解锁与应用更新的广播路径仍可检查设置，并尝试启动守护。系统或 ROM 可能拦截后台启动前台服务。手动打开 PowerFix 后会再尝试启动。条件确实满足时，v1.9 的异常会话保护与恢复机制仍在。
- `adb logcat -s PowerFix:*` 可查看 `trigger=boot|unlock|install|resume|poll`。广播记录系统实际传入的 `action`，界面恢复和轮询记录 `action=null`。实际写入并核对成功后才记录 `result=FIXED`。

在 Redmi K80 上已通过无线 ADB 覆盖安装，确认前台守护已启动并完成首轮检查。完整真机三轮、上滑清理、长按唤起和耗电验收仍待完成。

Android 14 模拟器三轮清空后的恢复时间为 6.818、7.154 和 7.036 秒。每轮息屏 30 秒均无轮询日志，进程 CPU 增量为 20、0 和 0 毫秒。连续亮屏一小时，守护进程平均占单核约 0.0053%，PSS 为 6.94 MiB，BatteryStats 记录了 192 毫秒 UID CPU 增量，高于 100 毫秒目标。

### 强行停止与上滑清理

force-stop 之后应用无法自愈。HyperOS 上滑清理若让包进入 `stopped=true`，也会出现同样情况。手动打开一次 PowerFix 即可重新启动守护。

## HyperOS 上切换应用后唤不出 Gemini

### 原因

在 Redmi K80（HyperOS 4.0.3.0）上复现时，HyperOS 的后台省电策略冻结了 Google 的语音助手进程。一次故障中，系统在冻结后约 35 毫秒收到了电源键长按请求，追踪里没看到 Google 收到正常唤出浮窗时的 Binder 调用。

把 Google 的省电策略设为「无限制」后，K80 的系统日志显示该应用被排除在这项限制之外。如果助手已经被冻结，重新绑定可以恢复当前会话。

### 修复步骤

1. 在 PowerFix 的「HyperOS 助手修复」中打开 Google 应用信息，进入「省电策略」并选择「无限制」。
2. 如果助理配置留空，可以在 PowerFix 点「应用设置」直接恢复，然后长按电源键验证。

## v1.9 开机与解锁恢复

- **广播与活动日志。** 接收入口原样记录 Intent 的 `action` 与 `component`。应用界面恢复时记录 `trigger=activity_resume`，手动应用和一次性恢复闹钟也使用各自的 `trigger`。Android 15 及以上在应用解除强停时也可能向该应用投递 `BOOT_COMPLETED`。[Android Intent 文档](https://developer.android.com/reference/android/content/Intent#ACTION_BOOT_COMPLETED)
- **正常解锁保留现有绑定。** 收到启动、解锁或自身更新广播时校验电源键和语音助理。配置正确时保留原值。服务值为空或偏离默认助理时直接写回并校验，始终尊重当前默认助理。v1.8 收到符合条件的广播后会解除正常绑定约 2.5 秒，期间立即长按可能唤不起助理。
- **仅在有明确异常证据时重绑。** PowerFix 需要查到近期 `:search` 或 `:interactor` 退出记录、该进程尚未恢复、Google 当前活动会话仍绑定，才备份并短暂解除绑定。会话的 `mShown` 和关闭浮窗动作均不参与判断。系统拒绝提供诊断或证据不齐时保留绑定。允许设备上的 shell 另外为 PowerFix 授予 `android.permission.DUMP` 和 `android.permission.PACKAGE_USAGE_STATS` 后，可使用系统允许的这条诊断路径。常规设置修复只需 `WRITE_SECURE_SETTINGS`。
- **保留异常恢复。** 重绑前先持久化原值，正常约 2.5 秒后回写。写回失败时重试，最后尝试备份。进程中断时，一次性恢复广播或下次运行可读取备份。系统可能延迟恢复广播。
- **系统广播有投递条件。** Android 会限制后台应用通过清单接收普通解锁广播。日志记录系统实际投递的事件。[Android 后台广播限制](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions)

### v1.9 R10 无线配对

用户提交配对码后才临时调用 `startForeground`。成功、失败或超时时调用 `stopForeground` 与 `stopSelf`，并释放发现回调、连接和配对上下文。全流程限时 75 秒，配对连接失败最多重试两次。应用没有申请 `WAKE_LOCK`，也没有获取 `PARTIAL_WAKE_LOCK`。v1.8 在 Android 14 模拟器验证过成功、失败和超时退出，v1.9 沿用该实现，K80 上的新配对流程尚未实测。

### 排障日志

`adb logcat -s PowerFix:*` 中，`[reset]` 记录接收来源、配置检查、直接修复、备份与回写，`[adb-setup]` 记录配对及退出。配置正确时会记录 `OK_ALREADY_SET`，空值直修会记录 `DIRECT`。

### v1.9 设备验收

Redmi K80、HyperOS 4.0、Android 17 上，本机签名测试包完成了三轮锁屏约 5 秒、解锁后模拟长按。三轮均弹出 Gemini，长按命令发出到检测到浮窗为 985、968、1000 毫秒，包含 720 毫秒的按键时长。每轮结束时，语音助手服务均保持 Google，电源键设置均为 5。系统也记录了三轮 `USER_PRESENT` 被后台执行策略拦截，应用未收到这三次广播。

强停后锁屏约 7 秒再解锁，两个设置值仍正确，应用保持强停。重新打开应用时，K80 实际传入 `BOOT_COMPLETED`，日志原样记录，19 毫秒内完成校验。Android 14 模拟器另通过了三轮定向广播接收和空值直修测试。K80 尚未复现 Google 进程退出且会话仍绑定的场景。

## 构建

Windows 上使用 Python 3.9+、JDK 17、Android SDK Platform 35 和 Build Tools 35.0.1。

```powershell
python build.py --sdk 'D:\Android' --output 'PowerFix-unsigned.apk'
```

该命令输出已对齐的未签名 APK。覆盖安装要求签名证书与手机上已安装的版本一致。签名密钥与密码由本机另行提供。

v2.1、本仓库 v2.0 预发布包与使用新发布证书的 v1.9.1 采用同一签名，证书 SHA-256 指纹为 `660e10bd7861776179393037c8703e93ed61a7f7f53c55d427958a7fc71b31b9`。已装不同证书的旧发布版或调试版时，需要先卸载旧版，再全新安装并重新授权。

PowerFix 使用 Android 自带的无线配对授权，配对密钥仅保存在内存。连接只接受本机地址。配对会授予 PowerFix 自身 `WRITE_SECURE_SETTINGS`，并在符合条件时通过 Android 角色服务设置 Google 助理。应用会核对默认助理和电源键设置。
