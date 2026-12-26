# Phone MCP 1.2.0 会话与续接

本次改造以 PowerFix 的 cursor/phone-mcp-plugin-790c 分支 2f11cb3（Phone MCP 1.1.0）为基准，先合入本机独立插件 1.1.3，再修改 phone-mcp。保留原有 23 个工具和必填参数，新增 4 项。未签名 APK 供检查构建结果，同签名签署后才能覆盖安装。

## 架构与使用

Android 插件同时托管直连 HTTP 服务。只有设备能复核当前窗口、节点身份、授权、锁屏和急停，所以批处理和检查点都在手机内存中。Node 中转共用工具定义，单设备串行执行，不排队重放。网页生成状态和输入框由油猴处理。Live 可使用同一工具集，脚本不接管语音模式。

- 前台已授权时直接用 phone_screen。换包清旧目标，revision、节点身份和白名单校验继续有效。跨轮不必启动应用。批次绑定起始包。
- 每个动作优先使用返回的 screen。观察窗口事件和树摘要，加载中继续等，超时有快照时返回 stable=false。离开授权范围、锁屏或受保护页面时不读取新页面。回桌面返回 screenUnavailable。
- phone_wait 默认等 600 ms，有 text 时可提前命中，无 text 时等待完整 ms。默认 returnScreen=true，保留顶层 nodes、revision 等，并附 screen。设 false 跳过结束快照。倒计时示例为 {"ms":16000,"returnScreen":true}。网络超时先核对进度，避免重放。
- phone_checkpoint 只读。返回 state、busy、stopped、lastAction、lastUpdatedAt、app、lastTargetLabel、lastRevision、recentHash，等待期间有 pendingWaitUntil。标签提示最近选择的原生控件，不记录输入参数。摘要只用于辅助比较，到账情况以页面余额为准。idle 保留最近进度，断开、锁屏、显式结束或急停清理目标。急停后在手机上重新连接才能恢复动作。
- phone_config 不传参数可读当前连接配置。单位均为毫秒或次数。idleMs 默认 25000，settleMs 2400，quietMs 320，retries 2（只重试读取），approvalMs 18000，maxSteps 0（不限制），noProgress 3（连续动作后摘要重复次数，0 关闭）。新连接恢复默认。批次执行、等待期间暂停空闲回收，完成后重新计时。原有十分钟连接授权仍单独生效。
- phone_batch 的 steps 为工具和参数数组，repeat 默认 1。支持 screen、find、act、wait、click、tap、scroll、swipe、global、back、long_click、ocr、ocr_click、query、input、search、shop，工具名需加 phone_。不嵌套批次。页面变化时优先唯一完整标签，旧 id 不自动映射到新页面。optional 仅跳过 not_found。风险、歧义、离开应用、手动页、无进展和急停都停止，返回 completed、可用的 screen 和原因，failedStep 从 0 开始。紧急停止不再抓屏，screenIsLastKnown 表示最后一次授权快照。已派发的系统手势可能执行完毕。
- session_end 主动结束并取消通知。客户端无法通过此工具解除手机急停。中转忙时使用手机停止按钮。

下面的单次 phone_batch 调用适用于已核对存在这些唯一标签的页面。关闭按钮不同时会停下。

    {"steps":[
      {"tool":"phone_act","args":{"text":"领金币"}},
      {"tool":"phone_wait","args":{"ms":16000}},
      {"tool":"phone_act","args":{"text":"关闭"}},
      {"tool":"phone_act","args":{"text":"放弃奖励"},"optional":true}
    ]}

## 风险、节点和诊断

付费词命中后向同框、可点祖先和局部兄弟传播，不把派生风险用作新证据。列表边界、容器几何、语义和绘制顺序属于启发式判断。明确退出标签豁免派生风险。点击、长按、坐标、购物和 OCR 工具默认拒绝付款风险。只有用户明确允许该目标时才可为单步传 allowPayment=true，该字段只解除付款风险标记，系统保护、不可点控件和原有结账人工页仍有效。

dispatched 表示进入操作派发，performed 对应系统调用返回，windowChanged 为观察到窗口事件，executionStatus 区分 accepted、window_changed_unconfirmed 和 unconfirmed。后两者需核对屏幕，切勿重复点击。调试日志 PhoneMCP 记录单调时钟、revision、id、box、返回值和窗口变化，不写输入。

节点字段包括 viewId、parentLabel（同名序号）、occludedBy（当前快照 id）、coveredFraction、rewardValue、exitCandidate。rewardValue 包含纯数字候选，先核对单位、排除余额及倒计时，再排序。遮挡由不同分支在共同祖先下的 drawingOrder 推断，层级相同时不猜测。原生无关闭按钮的广告页可出现 ocrExitHints，使用候选自己的 revision 和 id，二次识别确认框位置。Tesseract 可能漏掉纯图形 ×。系统选择器和权限提示仅回传固定短语 promptHints，需人工选择。

通知渠道为 mcp_active_session，使用平台 Notification.Builder，HIGH、静音、无振动角标、ongoing、排序键 0000，计时起点为会话开始。仅显示应用名和固定动作词，逐次确认使用通知按钮，操作后收起通知栏。无悬浮窗。前台服务启动受阻时保留普通通知。检查 phone_ready 或 phone_device 中的 POST_NOTIFICATIONS、notificationsEnabled、foregroundHosted、backgroundPopupGranted（null 表示系统未返回确定结果）、notificationHint、popupHint、unlocked、bridgeVersion 和 tools。拒绝通知时无法看到急停，逐次确认会拒绝动作。状态探测不弹通知。临时隧道重连后地址可能变化，需同步更新 Gemini 和脚本。

## Gemini 用户脚本

1. 安装 Tampermonkey，新建脚本，粘贴 scripts/auto_continue.user.js 的完整内容并保存。仅在 gemini.google.com 生效。为适应自建域名声明 @connect *，可改成自己的主机。完整 MCP 地址等同控制凭证，只粘贴在脚本启动提示框，不要发到对话。脚本不持久化地址。
2. 打开已有会话，先让手机进入 active。用油猴菜单或 Alt+Shift+J 开启，粘贴完整 HTTPS MCP 地址，允许油猴访问该主机。再按一次暂停。跳过启动时已有的最后一条回复，切换会话自动暂停。任务结束要求模型调用 session_end 并输出 [[DONE]]。
3. 用菜单“校验选择器”。输入框应为 1，已有回复时 reply 至少 1，输入草稿后 send 为 1，生成时 generating 应大于 0，结束后归零。页面更新时在顶部 cfg 按优先级调整 input、send、generating、reply。使用语义标签、ARIA、role 或 contenteditable。无法唯一确定输入框或按钮时跳过，保留用户草稿。
4. cfg 默认 poll 1200、stable 2200、cooldown 4500、keepalive 10000，单位 ms。max 8，0 关闭次数保护。message、done、limit 可改，requireLimit 默认 true，设 false 时每个稳定的新回复都可触发。只有手机 active 且不忙、回复结束、无草稿、无结束标记才发送。发送前二次核对。503 暂缓，其他连接失败暂停。最后一次状态响应到浏览器点击之间仍有网络竞态，手机急停锁存会拒绝后续动作。

### HTTP 契约

在完整 MCP 地址后追加 /session/status 发 GET，例如 https://host/mcp/<key>/session/status。固定地址还支持原有 /aat 前缀。根路径不裸露状态。响应为 no-store JSON，时间为 Unix 毫秒。

    {"state":"active","stopped":false,"busy":true,"lastAction":"phone_wait","lastUpdatedAt":1800000000000,"pendingWaitUntil":1800000015000}

state 为 idle、active、stopped、done。GET 不续租。仅在生成过程中，脚本可 POST 到同一地址后缀 /session/keepalive，只延长已活跃租约，不恢复结束的会话。中转占用中或手机离线返回 503，密钥路径错误 404，非 Gemini Origin 返回 403。仅用完整受信任 HTTPS 地址，网关禁止记录路径和请求体。自建中转同步更新 relay.mjs 和 assets/phone-tools.json。PHONE_TIMEOUT_MS 默认 240000，网关和宿主超时需覆盖整批。请求体上限 128 KiB。

## 复测

在仓库根目录运行以下命令。第三项需要 Python mcp 和 httpx。

    python phone-mcp/build.py --sdk D:/Android --output PhoneMCP-unsigned.apk --test
    node --test phone-mcp/relay/relay.test.mjs phone-mcp/tests/continue.test.mjs
    python phone-mcp/relay/client_smoke.py
