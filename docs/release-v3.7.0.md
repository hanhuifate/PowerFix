# PowerFix v3.7.0

手机 MCP 已独立为插件。请同时安装 PowerFix 与「手机 MCP」。

## 插件拆分

- 读屏、点击、隧道和 OCR 从 PowerFix 移到独立应用 `com.operit.phonemcp`。
- PowerFix「扩展功能」检测插件，未安装时引导安装，已安装时直接打开。
- 旧版「PowerFix 手机控制」不再随 PowerFix 提供。升级后需改装插件并重新开启无障碍。固定域名请把隧道文件放到插件目录后重新导入。

## 操作与助手

- 可用应用名打开，按可见文字查找、点击和搜索。
- 操作后等待界面事件，OCR 引擎复用，屏幕参数不再依赖无线调试。
- 连接后助手应调用 `phone_ready` 等工具继续操作。插件可复制试用提示词。

构建：

```sh
python3 build.py --test --sdk "$ANDROID_HOME" --output PowerFix-unsigned.apk
python3 phone-mcp/build.py --test --sdk "$ANDROID_HOME" --output PhoneMcp-unsigned.apk
```
