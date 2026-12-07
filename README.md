# PowerFix 1.4

[下载已签名的 PowerFix APK](https://github.com/hanhuifate/PowerFix/releases/latest)。

## 首次使用

1. 确认已安装并启用 Google 应用。也可以先在系统里选好自己要用的助理。
2. 在 Android 11 及以上的手机开启开发者选项和无线调试。打开 PowerFix，点「打开无线调试设置」。
3. 在系统无线调试页面选择使用配对码配对。在 PowerFix 通知中填写六位码并提交。也可分屏从应用内提交。
4. 没选默认助理或仍是小爱时，PowerFix 会为手机主用户设置并核对 Google 的默认助理角色。成功后试一次长按电源键。已有授权且已选助理的设备可直接点「应用设置」。

## 构建

Windows 上使用 Python 3.9+、JDK 17、Android SDK Platform 35 和 Build Tools 35.0.1。

```powershell
python build.py --sdk 'D:\Android' --output 'PowerFix-unsigned.apk'
```

该命令输出已对齐的未签名 APK。覆盖安装需用原 PowerFix 证书签名。签名密钥与密码由本机另行提供。

PowerFix 使用 Android 自带的无线配对授权，配对密钥仅保存在内存。连接只接受本机地址。配对会授予 PowerFix 自身 `WRITE_SECURE_SETTINGS`，并在符合条件时通过 Android 角色服务设置 Google 助理。应用会核对默认助理和电源键设置。
