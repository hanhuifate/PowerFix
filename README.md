# PowerFix 1.5.1

[下载已签名的 PowerFix APK](https://github.com/hanhuifate/PowerFix/releases/latest)。

## 首次使用

1. 确认已安装并启用 Google 应用。也可以先在系统里选好自己要用的助理。
2. 在 Android 11 及以上的手机开启开发者选项和无线调试。打开 PowerFix，点「打开无线调试设置」。
3. 在系统无线调试页面选择使用配对码配对。在 PowerFix 通知中填写六位码并提交。也可分屏从应用内提交。
4. 没选默认助理或仍是小爱时，PowerFix 会为手机主用户设置并核对 Google 的默认助理角色。成功后试一次长按电源键。已有授权且已选助理的设备可直接点「应用设置」。

## HyperOS 上切换应用后唤不出 Gemini

### 原因

在 Redmi K80（HyperOS 4.0.3.0）上复现时，HyperOS 的后台省电策略冻结了 Google 的语音助手进程。一次故障中，系统在冻结后约 35 毫秒收到了电源键长按请求，追踪里没看到 Google 收到正常唤出浮窗时的 Binder 调用。

把 Google 的省电策略设为「无限制」后，K80 的系统日志显示该应用被排除在这项限制之外。如果助手已经被冻结，重新绑定可以恢复当前会话。

### 修复步骤

1. 在 PowerFix 的「HyperOS 助手修复」中打开 Google 应用信息，进入「省电策略」并选择「无限制」。
2. 返回 PowerFix，点「重新绑定助手」，然后试一次长按电源键。重新绑定需要 PowerFix 已授权，且 Google 已是默认数字助理。

v1.5 已在 Redmi K80 上覆盖安装验证。点「重新绑定助手」后，切到系统设置停留 12 秒，再长按电源键成功唤出 Gemini。其他 HyperOS 机型尚未实测。

### v1.5.1 修复重新绑定后助理服务留空

v1.5 的「重新绑定助手」会先把 `voice_interaction_service` 临时写成空字符串，让系统解除当前服务的绑定。恢复时，旧版还会检查默认助理是否仍是 Google。如果在这段时间内默认助理的设置发生变化，且系统还没写入新的服务，PowerFix 就会跳过恢复，把临时空值留在系统设置里。此时长按电源键无法唤出 Gemini。

v1.5.1 会先备份原服务配置。结束时，如果服务设置仍为空，就写回备份。原值本来为空且已满足 Google 重新绑定条件时，会写回 Google 服务的组件名。系统已经写入新服务时，会保留新值。

已用模拟测试复现旧版的留空问题，并验证新版在默认助理变更、系统已写入新服务等情况下的行为。新版也已在 Redmi K80 上覆盖安装并确认原授权有效。

## 构建

Windows 上使用 Python 3.9+、JDK 17、Android SDK Platform 35 和 Build Tools 35.0.1。

```powershell
python build.py --sdk 'D:\Android' --output 'PowerFix-unsigned.apk'
```

该命令输出已对齐的未签名 APK。覆盖安装需用原 PowerFix 证书签名。签名密钥与密码由本机另行提供。

PowerFix 使用 Android 自带的无线配对授权，配对密钥仅保存在内存。连接只接受本机地址。配对会授予 PowerFix 自身 `WRITE_SECURE_SETTINGS`，并在符合条件时通过 Android 角色服务设置 Google 助理。应用会核对默认助理和电源键设置。
