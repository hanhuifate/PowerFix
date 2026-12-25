# 手机 MCP 插件 · 1.1.0

独立 Android 应用。让 Gemini 或其他 MCP 客户端读取并操作你授权的应用。PowerFix 可以像接入扩展一样打开本插件，也可以单独安装使用。

[PowerFix 接入](../README.md#连接-gemini-和手机-mcp) · [自建中转](#自建-https-中转)

## 安装与接入

1. 安装本插件 APK。若已安装 PowerFix，打开「扩展功能 → 手机 MCP 插件 → 打开手机 MCP」。
2. 在插件中开启「手机 MCP 控制」，到系统无障碍允许同名服务。HyperOS 给 **手机 MCP** 允许「后台弹出界面」。
3. 选择「临时隧道 / 逐次确认 / 10 分钟」，核对应授权应用，首次建议只留计算器。点「启动手机 MCP」。
4. 复制完整连接地址，到 Gemini 网页版「设置 → 关联应用 → 添加自定义应用」粘贴。把「可执行操作」改为「允许」。
5. 新对话选择 `@PowerFix Phone Bridge`。可先点插件里的「复制试用提示词」，或发送：「先调用 phone_ready，再打开计算器，点一次 7，再读屏确认。不要说做不到。」

**完整地址相当于密码。** 只粘贴到连接器设置。

从旧版 PowerFix 升级后，原来的「PowerFix 手机控制」不再提供。请改装本插件，并重新开启无障碍。固定域名需把隧道文件放到 `Android/data/com.operit.phonemcp/files/phone-mcp-tunnel.json` 后重新导入。

## 给助手的操作方式

连接后助手应直接调用工具，而不是回复无法操作手机。

- `phone_ready` 确认连接、可用应用和后台弹出权限
- `phone_launch` 可用应用名或包名打开
- `phone_screen` / `phone_find` 读屏或查找文字
- `phone_act` 按可见标签点击
- `phone_query` / `phone_input` 填写搜索或其他非密码输入框
- `phone_swipe` / `phone_long_click` / `phone_wait` 处理滑动、长按和动画
- 控件缺失时用 `phone_ocr`

普通点击、打开、搜索和滚动不再标成破坏性操作。加购和结算仍走 `phone_shop`，下单和付款由本人完成。含「付费」的按钮会标 `risk=payment`，普通点击不会点它。

连接地址必须包含完整 `/mcp/...` 路径，只填域名会返回 404。截图、剪贴板和通知读取仍不向连接方开放。

## 速度

操作后等待界面停稳，并过滤被遮挡节点、滚轮噪音和重复悬浮窗。OCR 引擎会复用。HTTP 连接可保持。屏幕参数直接读系统显示信息，不再依赖无线调试。

## 自建 HTTPS 中转

在 `phone-mcp/relay` 目录用 Node.js 22+ 运行 `node relay.mjs`。环境变量 `MCP_KEY`、`PHONE_KEY` 为两个独立的 32 字节 base64url 密钥。验证：`node --test relay.test.mjs`。

## 构建

```sh
python3 phone-mcp/build.py --sdk "$ANDROID_HOME" --output PhoneMcp-unsigned.apk --test
```

依赖与 PowerFix 共用仓库内 `third_party/`。首次构建会按 `tunnel_lib.py` 核对 cloudflared。
