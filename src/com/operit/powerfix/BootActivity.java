package com.operit.powerfix;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public final class BootActivity extends Activity {
    private final SettingsObserver observer = new SettingsObserver(this, this::refresh);
    private Dialog guideDialog;
    private PowerFixUi ui;
    private PairingSetup setup;
    private PairingPanel pairing;
    private VoicePanel voicePanel;
    private XiaoAiRelay relay;
    private ScrollView scroll;
    private ScrollView extensions;
    private ExtensionPanel extensionPanel;
    private Button wakeTab, extensionTab;
    private LinearLayout intro, controls, computer, advanced, voice, voiceCard;
    private TextView title, description, assistant, power, result, restriction, serviceHint, pulseResult, access, actionHint;
    private Button apply, backToStatus, managePairing;
    private Button shortcutHelp,googleLock,googlePopup,selfPopup,checkPermissions;
    private TextView permissionInfo;
    private LinearLayout wakeChecks;
    private WirelessAdbSetup permissionReader;
    private boolean checkedOnce;
    private boolean applying;
    private boolean showingPairing;
    private boolean resumed;
    private static final String ADVANCED = "advanced";
    private static final String VOICE = "voice";
    private static final String RELAY = "relay_choice";
    private boolean managingPairing;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        VoicePanel.retireLocalWake(this);
        ui = new PowerFixUi(this);
        setup = PairingSetup.get(this);
        managingPairing = state != null && state.getBoolean("managing_pairing");
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = ui.column(null, 0);
        page.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= 26) {
            page.setDefaultFocusHighlightEnabled(false);
        }
        int side = ui.dp(Math.max(ui.compact ? 12 : 18,
                (getResources().getConfiguration().screenWidthDp - 520) / 2));
        page.setPadding(side, ui.dp(ui.compact ? 2 : 10), side, ui.dp(26));
        scroll.addView(page);
        LinearLayout root = ui.column(null, 0);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        extensions = new ScrollView(this);
        root.addView(extensions, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout extra = ui.column(null, 0);
        extra.setPadding(side, ui.dp(18), side, ui.dp(26));
        extensions.addView(extra);
        extensionPanel = new ExtensionPanel(this, ui, extra);
        ui.divider(root, 0);
        LinearLayout nav = ui.row(root, 0);
        nav.setPadding(side, ui.dp(7), side, ui.dp(7));
        wakeTab = tab(nav, "助手唤醒", false);
        extensionTab = tab(nav, "扩展功能", true);
        setContentView(root);
        selectPage(state != null && state.getBoolean("extensions"));
        buildHeader(page);
        pairing = new PairingPanel(this, ui, setup, page);
        pairing.restore(state);
        if (managingPairing && state != null && !setup.running()) setup.setRelay(state.getBoolean(RELAY) || state.getBoolean("wake_lock_choice") || state.getBoolean("circle_choice"));
        backToStatus = ui.link(page, "保留当前助理，返回首页", () -> {
            managingPairing = false;
            PairingService.dismiss(this);
            setup.setRelay(false);
            pairing.clearInputs();
            refresh();
            scroll.scrollTo(0, 0);
        });
        backToStatus.setGravity(Gravity.CENTER);
        computer = ui.panel(page, 18);
        SetupGuide.computer(ui, computer);
        controls = ui.column(page, 0);
        buildStatus(state);
        buildPreferences(state);
        // Looking up Google's native capabilities must not require ADB pairing.
        voiceCard = ui.panel(controls, 14);
        voice = ui.disclosure(voiceCard, "Hey Google 与 Voice Match",
                state != null && state.getBoolean(VOICE), () -> voicePanel.refresh());
        voicePanel = new VoicePanel(this, ui, voice);
        updateVoiceCard();
        refresh();
    }

    private Button tab(LinearLayout nav, String name, boolean extra) {
        Button item = ui.link(nav, name, () -> selectPage(extra));
        item.setGravity(Gravity.CENTER);
        ui.stretch(item);
        return item;
    }

    private void selectPage(boolean extra) {
        scroll.setVisibility(extra ? View.GONE : View.VISIBLE);
        extensions.setVisibility(extra ? View.VISIBLE : View.GONE);
        for (Button button : new Button[]{wakeTab, extensionTab}) {
            boolean active = (button == extensionTab) == extra;
            button.setSelected(active);
            button.setTextColor(active ? ui.primary : ui.secondary);
            button.setBackground(ui.round(active ? ui.tonal : ui.page, 22));
        }
        if (extra) extensionPanel.refresh();
    }

    @Override public void onBackPressed() {
        if (extensions.getVisibility() == View.VISIBLE) selectPage(false);
        else super.onBackPressed();
    }

    private void buildHeader(LinearLayout page) {
        LinearLayout bar = ui.row(page, 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic);
        bar.addView(logo, new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        TextView brand = ui.title(bar, "PowerFix", 21, 0);
        brand.setPadding(ui.dp(10), 0, 0, 0);
        ui.stretch(brand);
        Button guide = ui.link(bar, "使用指南", () -> {
            if (guideDialog == null || !guideDialog.isShowing()) {
                guideDialog = SetupGuide.show(this, ui);
            }
        });
        guide.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        intro = ui.row(page, ui.compact ? 2 : 8);
        LinearLayout copy = ui.column(intro, 0);
        ui.stretch(copy);
        title = ui.title(copy, "", ui.compact ? 21 : 24, 0);
        description = ui.body(copy, "", 8);
        if (!ui.compact && getResources().getConfiguration().screenWidthDp >= 340
                && getResources().getConfiguration().fontScale < 1.3f) {
            ImageView picture = new ImageView(this);
            picture.setImageResource(R.drawable.ic_side_key);
            intro.addView(picture, new LinearLayout.LayoutParams(ui.dp(68), ui.dp(66)));
        }
    }

    private void buildStatus(Bundle state) {
        LinearLayout panel = ui.panel(controls, 14);
        ui.section(panel, "唤醒方式");
        power = setting(panel, "长按电源键");
        assistant = setting(panel, "数字助理");
        if(PowerFixSettings.isXiaomi()) {
            shortcutHelp=ui.link(panel,"关闭「长按电源键唤醒小爱」",this::openPowerShortcut);
            ui.body(panel,"请关闭小爱的电源键唤醒，避免按键冲突。要用小爱转接，请保留「语音唤醒」。",0);
        }
        if (XiaoAiRelay.supported()) {
            relay = new XiaoAiRelay(this, ui, panel, this::refresh);
            if (state != null) {
                relay.select(state.getBoolean(RELAY, relay.selected()));
                relay.selectCircle(state.getBoolean("circle_choice",relay.circleSelected()));
                relay.selectHold(state.getInt("circle_hold",relay.selectedHold()));
            }
            else if (setup.relayMode()) relay.select(XiaoAiRelay.voiceEnabled(this));
        }
        if (PowerFixSettings.isXiaomi()) {
            LinearLayout lock = ui.disclosure(panel,"息屏唤醒",false);
            ui.body(lock,"长按电源键有声音却没有浮窗？请为 Google 允许「锁屏显示」，再到 Gemini 设置里开启「在锁屏状态下使用 Gemini」。",0);
            ui.external(lock,"打开 Google 锁屏显示权限",this::openLockPermission);
            ui.external(lock,"打开 Gemini",() -> ContactPicker.openGemini(this));
            if (relay!=null && PowerFixSettings.isHyperOs()) {
                relay.addLockOption(lock);
                if(state!=null) relay.selectLock(state.getBoolean("wake_lock_choice",relay.lockSelected()));
            }
            ui.body(lock,"锁屏上可能显示回答。涉及个人信息的请求仍可能要求解锁。手机 MCP 保持暂停。",6);
        }
        actionHint = ui.feedback(panel);
        result = ui.feedback(panel);
        apply = ui.primary(panel, "应用设置", this::applySettings);
        if(PowerFixSettings.isXiaomi()) buildWakeChecks();
    }

    private void buildWakeChecks() {
        LinearLayout card=ui.panel(controls,14);
        LinearLayout body=ui.disclosure(card,"唤醒权限检查",false);
        wakeChecks=body;
        if(XiaoAiRelay.supported() && PowerFixSettings.canChooseDefault(this)) {
            checkPermissions=ui.link(body,"检查锁屏与后台弹出权限",this::inspectWakePermissions);
            permissionInfo=ui.feedback(body);
            ui.body(body,"用已配对的本机无线调试只读检查下方三项。也可直接点各项去设置。",4);
        }
        googleLock=ui.link(body,"",this::openLockPermission);
        ui.body(body,"锁屏时只有声音、看不到 Gemini，先检查此项。",0);
        googlePopup=ui.link(body,"",this::openLockPermission);
        ui.body(body,"允许 Google 从后台显示助手界面。",0);
        selfPopup=ui.link(body,"",() -> {
            if (PluginHost.installed(this)) PluginHost.appDetails(this);
            else PluginHost.install(this);
        });
        ui.body(body,"手机 MCP 插件切换应用时需要。只用电源键唤醒可跳过。",0);
        showPermissionResults(null);
        ui.divider(body,12);
        ui.external(body,"后台自启动 · Google 和 PowerFix",this::openBackgroundAutostartSettings);
        ui.body(body,"在自启动列表中核对两项。要开机恢复脚本或 MCP，请允许 PowerFix。",0);
        ui.external(body,"Google 省电策略",this::openGoogleAppInfo);
        ui.body(body,"切换应用后经常唤不出助手，可在应用信息中将省电策略设为「无限制」。",0);
        ui.external(body,"Gemini 锁屏设置",() -> ContactPicker.openGemini(this));
        ui.body(body,"打开 Gemini 后，进入设置 → 在锁屏状态下使用 Gemini。",0);
    }

    private void showPermissionResults(String output) {
        ui.permissionButton(googleLock,"Google · 锁屏显示",WakePermissionRules.value(output,false,10020));
        ui.permissionButton(googlePopup,"Google · 后台弹出界面",WakePermissionRules.value(output,false,10021));
        ui.permissionButton(selfPopup,"手机 MCP · 后台弹出界面", PluginHost.installed(this) ? null : false);
        extensionPanel.backgroundStatus(PluginHost.installed(this) ? null : false);
    }

    private void inspectWakePermissions() {
        if(permissionReader!=null || checkPermissions==null) return;
        showPermissionResults(null);
        if(!AdbIdentity.saved(this) || PairingPanel.wirelessOff(this) || setup.running()) {
            ui.show(permissionInfo,"本机配对或无线调试暂不可用。可直接点下方各项去系统核对。",ui.secondary);
            return;
        }
        WirelessAdbSetup reader=new WirelessAdbSetup(false,true);
        permissionReader=reader;
        checkPermissions.setEnabled(false);
        ui.show(permissionInfo,"正在读取权限状态…",ui.secondary);
        Context app=getApplicationContext();
        new Thread(() -> {
            String value=null;
            try { value=reader.wakePermissions(app); }
            catch(Exception unavailable) { /* Manual links stay available. */ }
            final String output=value;
            runOnUiThread(() -> {
                if(isDestroyed() || isFinishing() || permissionReader!=reader) return;
                permissionReader=null;
                checkPermissions.setEnabled(true);
                checkedOnce=output!=null;
                showPermissionResults(output);
                ui.show(permissionInfo,output==null ? "未能读取，请点各项去系统核对。"
                        : "已检查。标为「去核对」的项目需在系统中查看。",ui.secondary);
            });
        },"PowerFixPermissionCheck").start();
    }

    private TextView setting(LinearLayout parent, String label) {
        LinearLayout row = ui.row(parent, 0);
        row.setMinimumHeight(ui.dp(39));
        ui.stretch(ui.text(row, label, 15, ui.secondary, 0));
        TextView value = ui.text(row, "", 15, ui.success, 0);
        value.setGravity(Gravity.END);
        ui.stretch(value);
        return value;
    }

    private void buildPreferences(Bundle state) {
        LinearLayout repair = ui.panel(controls, 16);
        ui.section(repair, "后台维护");
        Switch automatic = ui.toggle(repair, "自动修复", Maintenance.isEnabled(this));
        automatic.setOnCheckedChangeListener((view, enabled) -> {
            Maintenance.setEnabled(this, enabled);
            observer.update();
            if (enabled) {
                checkSettingsOnResume();
            }
            refresh();
        });
        ui.body(repair, "开机时检查设置，之后约每 15 分钟复查。", 0);
        restriction = ui.feedback(repair);
        if (PowerFixSettings.isXiaomi()) {
            ui.external(repair, "允许后台自启动", this::openBackgroundAutostartSettings);
        }
        LinearLayout more = ui.panel(controls, 16);
        advanced = ui.disclosure(more, "进阶选项", state != null && state.getBoolean(ADVANCED));
        ui.section(advanced, "权限与配对");
        access = setting(advanced, "写入系统设置");
        serviceHint = ui.body(advanced, "", 4);
        ui.body(advanced, "亮屏解锁时按变化修复，响应可达毫秒级，减少轮询开销。息屏暂停。", 6);
        ui.external(advanced, "打开无障碍设置", this::openAccessibilitySettings);
        if (Build.VERSION.SDK_INT >= 30) {
            managePairing = ui.link(advanced, "无线调试配对", () -> {
                managingPairing = true;
                setup.resetScreen();
                setup.setRelay(relay != null && relay.requested());
                refresh();
                scroll.scrollTo(0, 0);
            });
        }
        ui.divider(advanced, 8);
        Switch haptic = ui.toggle(advanced, "唤醒轻振", WakeFeedback.enabled(this));
        boolean supported = WakeFeedback.supported(this);
        haptic.setEnabled(supported);
        ui.body(advanced, supported
                ? "需开启上方无障碍服务。电源键或小爱转接唤起 Gemini 时，轻振一次。"
                : "设备没有可用的振动器。", 0);
        if (supported) {
            RadioGroup styles = new RadioGroup(this);
            styles.setOrientation(getResources().getConfiguration().fontScale > 1.15f
                    || getResources().getConfiguration().screenWidthDp < 350
                    ? RadioGroup.VERTICAL : RadioGroup.HORIZONTAL);
            advanced.addView(styles, ui.params(8));
            String[] names = {"轻点", "沉稳", "长振"};
            for (int i = 0; i < names.length; i++) {
                RadioButton item = new RadioButton(this);
                item.setId(View.generateViewId());
                item.setText(names[i]);
                item.setTextColor(ui.ink);
                item.setTextSize(14);
                item.setMinHeight(ui.dp(48));
                styles.addView(item, styles.getOrientation() == RadioGroup.HORIZONTAL
                        ? new RadioGroup.LayoutParams(0, -2, 1) : new RadioGroup.LayoutParams(-1, -2));
            }
            styles.check(styles.getChildAt(WakeFeedback.style(this)).getId());
            styles.setOnCheckedChangeListener((group, id) -> {
                int index = group.indexOfChild(group.findViewById(id));
                if (index >= 0) {
                    Maintenance.preferences(this).edit().putInt(WakeFeedback.STYLE, index).apply();
                }
            });
            ui.link(advanced, "试一下振动", () -> {
                boolean sent = WakeFeedback.pulse(this);
                ui.show(pulseResult, sent ? "已请求一次轻振。" : "请检查系统的触感反馈开关。", sent ? ui.success : ui.danger);
            });
        }
        pulseResult = ui.feedback(advanced);
        haptic.setOnCheckedChangeListener((v, enabled) -> {
            Maintenance.preferences(this).edit().putBoolean(WakeFeedback.ENABLED, enabled).apply();
            ui.show(pulseResult, enabled && !serviceEnabled() ? "还需在上方开启无障碍服务。" : "", ui.primary);
        });
        if (relay != null && XiaoAiRelay.hasXiaoAi(this)) {
            ui.divider(advanced, 10);
            ui.section(advanced, "小爱转接");
            relay.details(advanced);
        }
    }

    private boolean serviceEnabled() {
        ComponentName service = new ComponentName(this, AssistantAccessibilityService.class);
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (info.getId() != null && service.equals(ComponentName.unflattenFromString(info.getId()))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == PairingPanel.NOTIFICATIONS) pairing.permissionResult();
        if (requestCode == ExtensionPanel.CONTACTS) extensionPanel.permissionResult();
    }

    private void updateVoiceCard() {
        NativeVoice info = NativeVoice.read(this);
        voiceCard.setVisibility(info.canShowPanel() ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(ADVANCED, advanced.getVisibility() == View.VISIBLE);
        state.putBoolean("extensions", extensions.getVisibility() == View.VISIBLE);
        state.putBoolean(VOICE, voice.getVisibility() == View.VISIBLE);
        if (relay != null) {
            state.putBoolean(RELAY, relay.selected());
            state.putBoolean("wake_lock_choice",relay.lockSelected());
            state.putBoolean("circle_choice",relay.circleSelected());
            state.putInt("circle_hold",relay.selectedHold());
        }
        state.putBoolean("managing_pairing", managingPairing);
        pairing.save(state);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (relay != null) relay.start();
        setup.setListener(this::onPairingChanged);
        onPairingChanged();
    }

    private void onPairingChanged() {
        if (setup.running()) {
            scroll.scrollTo(0, 0);
        } else {
            if ((showingPairing || setup.relayMode()) && !setup.status().isEmpty() && !setup.failed()
                    && PowerFixSettings.hasPermission(this)) {
                managingPairing = false;
                setup.setRelay(false);
                if (relay != null) {
                    if (RelayRestore.enabled(this)) relay.select(XiaoAiRelay.voiceEnabled(this));
                    relay.check();
                }
                scroll.scrollTo(0, 0);
            }
            if (!setup.status().isEmpty()) {
                ui.show(result, setup.status(), setup.failed() ? ui.danger : ui.success);
            }
            if (resumed) {
                observer.update();
            }
        }
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if(checkedOnce && checkPermissions!=null && wakeChecks.getVisibility()==View.VISIBLE && scroll.getVisibility()==View.VISIBLE) inspectWakePermissions();
        else if(checkedOnce) {
            checkedOnce=false;
            showPermissionResults(null);
            ui.show(permissionInfo,"",ui.secondary);
        }
        if (extensions.getVisibility() == View.VISIBLE) extensionPanel.refresh();
        updateVoiceCard();
        refresh();
        observer.update();
        if (!setup.running()) {
            checkSettingsOnResume();
        }
    }

    private void checkSettingsOnResume() {
        String source = PowerFixSettings.RESUME_SOURCE;
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                Maintenance.updateAlarm(context);
                if (Maintenance.isEnabled(context)) {
                    PowerFixSettings.onSystemEvent(context, source);
                }
                if (!setup.running()) RelayRestore.schedule(context);
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=restore result=FAILED", error);
            } finally {
                Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=end");
                runOnUiThread(this::refresh);
            }
        });
    }

    @Override
    protected void onPause() {
        resumed = false;
        if(permissionReader!=null) {
            permissionReader.cancel();
            permissionReader=null;
            checkPermissions.setEnabled(true);
            ui.show(permissionInfo,"",ui.secondary);
        }
        observer.stop();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (relay != null) relay.detach();
        setup.setListener(null);
        // Leaving for Settings must not cancel the request or remove the task.
        pairing.clearCode();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (extensionPanel != null) extensionPanel.close();
        if (guideDialog != null) {
            guideDialog.dismiss();
        }
        super.onDestroy();
    }

    private void refresh() {
        if (isDestroyed() || voiceCard == null) {
            return;
        }
        if (voiceCard.getVisibility() == View.VISIBLE && voice.getVisibility() == View.VISIBLE) {
            voicePanel.refresh();
        }
        boolean granted = PowerFixSettings.hasPermission(this);
        boolean wireless = Build.VERSION.SDK_INT >= 30;
        boolean chooseGoogle = wireless && PowerFixSettings.canChooseDefault(this)
                && PowerFixSettings.wantsGoogle(this) && PowerFixSettings.googleIsAvailable(this);
        showingPairing = setup.running() || (wireless && (managingPairing || setup.relayMode()));
        pairing.render(showingPairing, chooseGoogle);
        backToStatus.setVisibility(showingPairing && !setup.running() ? View.VISIBLE : View.GONE);
        backToStatus.setText("返回首页");
        computer.setVisibility(!wireless && !granted ? View.VISIBLE : View.GONE);
        intro.setVisibility(ui.compact && showingPairing ? View.GONE : View.VISIBLE);
        controls.setVisibility(!showingPairing ? View.VISIBLE : View.GONE);
        if (showingPairing) {
            title.setText(setup.running() ? "正在应用设置" : "无线调试");
            description.setText(setup.relayMode() ? "一次连接，应用已选唤醒方式。" : "配对成功后，自动应用电源键设置。");
            return;
        }
        boolean linked = PowerFixSettings.serviceMatchesAssistant(this);
        boolean googleSelected = PowerFixSettings.googleIsSelected(this);
        boolean key = "5".equals(Settings.Global.getString(getContentResolver(), PowerFixSettings.POWER_BUTTON));
        if (managePairing != null) managePairing.setText(AdbIdentity.saved(this)
                ? "管理无线配对 · 已保存" : "管理无线配对 · 未保存");
        PowerFixSettings.Shortcut.State shortcut = PowerFixSettings.shortcutState(this);
        boolean conflict = shortcut == PowerFixSettings.Shortcut.State.CONFLICT;
        boolean unknownShortcut = shortcut == PowerFixSettings.Shortcut.State.UNKNOWN;
        if(shortcutHelp!=null) {
            Boolean off=null;
            try { off=WakePermissionRules.xiaoOff(Settings.System.getString(getContentResolver(),PowerFixSettings.XIAOAI_KEY)); }
            catch(SecurityException restricted) { /* Show a manual check instead. */ }
            boolean ok=Boolean.TRUE.equals(off);
            shortcutHelp.setText(ok ? "长按电源键唤醒小爱  ✓ 已关闭" : off==null
                    ? "检查「长按电源键唤醒小爱」" : "去关闭「长按电源键唤醒小爱」");
            ui.secondaryStyle(shortcutHelp,ok);
            shortcutHelp.setCompoundDrawablesRelativeWithIntrinsicBounds(0,0,ok?0:R.drawable.ic_external,0);
        }
        boolean ready = granted && linked && key && !conflict && !unknownShortcut;
        title.setText(!granted ? "设置数字助理" : ready ? "电源键已就绪" : "检查助理设置");
        description.setText(!granted ? (wireless ? "首次使用需连接 Wi-Fi，授权后自动应用。" : "请先用电脑授予写入权限。")
                : ready ? "长按电源键即可唤起助理。" : unknownShortcut && linked && key ? "请手动确认长按电源键能打开助理。" : "点「应用设置」修复电源键和助理服务。");
        ui.show(access, granted ? "已授权" : "待授权", granted ? ui.success : ui.primary);
        ui.show(assistant, googleSelected ? "Google" : chooseGoogle ? "将改为 Google" : linked ? "跟随系统" : "待设置",
                googleSelected || linked ? ui.ink : ui.primary);
        ui.show(power, conflict ? "与小爱冲突" : unknownShortcut ? "待核对快捷键" : key && linked ? "已启用" : "待设置",
                conflict ? ui.danger : unknownShortcut ? ui.secondary : key && linked ? ui.success : ui.primary);
        boolean want = relay != null && relay.requested();
        boolean needAdb = needsWireless(granted, chooseGoogle, want, relay != null && relay.running());
        ui.show(actionHint, conflict ? "点「应用设置」会尝试关闭冲突快捷键。"
                : chooseGoogle ? "应用后会尝试将默认助理改为 Google。"
                : want && needAdb ? "启动后可关闭无线调试。重启后，无线调试可用时自动恢复。"
                : unknownShortcut ? "未能读取长按快捷方式，请在系统设置中核对。"
                : !want && relay != null && relay.running() ? "应用后停止转接，保留电源键唤醒。" : "", ui.secondary);
        apply.setEnabled(!applying && (wireless || granted));
        boolean restricted = Maintenance.isEnabled(this) && Build.VERSION.SDK_INT >= 28
                && getSystemService(ActivityManager.class).isBackgroundRestricted();
        ui.show(restriction, restricted ? "系统限制了后台运行，自动修复可能延迟。" : "", ui.danger);
        boolean enabled = serviceEnabled();
        ui.show(serviceHint, enabled ? "无障碍服务「PowerFix 助手修复」已开启。"
                : "按需开启无障碍服务「PowerFix 助手修复」。", enabled ? ui.success : ui.primary);
        if (enabled) {
            pulseResult.setVisibility(View.GONE);
        }
    }

    private void openPowerShortcut() {
        openSystemPage(new Intent("com.miui.voiceassist.settings.WakeupSettingsActivity")
                        .setPackage("com.miui.voiceassist"),
                "请进入超级小爱 → 设置 → 唤醒与对话，关闭长按电源键唤醒小爱。");
    }

    private void openLockPermission() { openAppPermissions(PowerFixSettings.GOOGLE_PACKAGE); }

    private void openAppPermissions(String pkg) {
        try {
            startActivity(new Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setPackage("com.miui.securitycenter")
                    .putExtra("extra_pkgname",pkg));
        } catch(ActivityNotFoundException | SecurityException unavailable) {
            openSystemPage(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package",pkg,null)), "请在系统应用管理中查看权限。");
        }
    }

    private void openGoogleAppInfo() {
        openSystemPage(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", PowerFixSettings.GOOGLE_PACKAGE, null)),
                "请在系统应用管理中打开 Google 的应用信息。");
    }

    private void openAccessibilitySettings() {
        openSystemPage(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                "请在系统设置中搜索「无障碍」。");
    }

    private void openBackgroundAutostartSettings() {
        try {
            startActivity(new Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter"));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            openSystemPage(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)), "请在系统设置中搜索「后台自启动」。");
        }
    }

    private void openSystemPage(Intent intent, String fallback) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            ui.show(result, fallback, ui.danger);
            scroll.smoothScrollTo(0, 0);
        }
    }

    static boolean needsWireless(boolean granted, boolean chooseGoogle, boolean relay, boolean active) {
        return !granted || chooseGoogle || (relay && !active);
    }

    private void applySettings() {
        if (applying || setup.running()) return;
        boolean want = relay != null && relay.requested();
        boolean granted = PowerFixSettings.hasPermission(this);
        boolean choose = Build.VERSION.SDK_INT >= 30 && PowerFixSettings.canChooseDefault(this)
                && PowerFixSettings.wantsGoogle(this) && PowerFixSettings.googleIsAvailable(this);
        setup.resetScreen();
        ui.show(result, "", ui.secondary);
        if (want && (!PowerFixSettings.canChooseDefault(this)
                || !PowerFixSettings.allowsSelectingGoogle(this) || !PowerFixSettings.googleIsAvailable(this))) {
            ui.show(result, "圈搜、息屏补救和小爱转接需要 Google。请先在主用户下选择 Google 助理。", ui.danger);
            return;
        }
        if (relay != null) relay.prepare();
        boolean useSavedForShortcut = Build.VERSION.SDK_INT >= 30 && PowerFixSettings.hasXiaoAiConflict(this)
                && AdbIdentity.saved(this) && !PairingPanel.wirelessOff(this);
        if (Build.VERSION.SDK_INT >= 30 && (useSavedForShortcut
                || needsWireless(granted, choose, want, relay != null && relay.running()))) {
            managingPairing = true;
            setup.setRelay(want);
            refresh();
            scroll.scrollTo(0, 0);
            pairing.begin();
            return;
        }
        applying = true;
        apply.setEnabled(false);
        if (relay != null) relay.setEnabled(false);
        apply.setText("正在应用…");
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.apply(context);
                boolean remaining = PowerFixSettings.hasXiaoAiConflict(context);
                runOnUiThread(() -> applied(remaining ? "系统未关闭小爱快捷方式，请在系统设置中关闭长按电源键唤醒小爱。"
                        : "设置已应用，请长按电源键试试。", remaining ? ui.danger : ui.success));
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] trigger=apply action=null step=handle result=FAILED", error);
                String message = error instanceof IllegalStateException ? error.getMessage()
                        : "应用失败，请检查写入权限和系统限制。";
                runOnUiThread(() -> applied(message, ui.danger));
            }
        });
    }

    private void applied(String message, int color) {
        applying = false;
        if (!isDestroyed()) {
            apply.setEnabled(true);
            if (relay != null) {
                relay.setEnabled(true);
                if (color == ui.success && relay.requested() && relay.running()) RelayRestore.remember(this);
            }
            apply.setText("应用设置");
            ui.show(result, message, color);
            refresh();
        }
    }
}
