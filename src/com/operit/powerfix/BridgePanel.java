package com.operit.powerfix;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.PersistableBundle;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.*;

final class BridgePanel {
    private final Activity a;
    private final PowerFixUi ui;
    private final Switch service, adb;
    private final Button route, operations, lifetime;
    private Button backgroundPermission;
    private static final String[] ROUTES = {"临时隧道", "固定域名", "自建中转"};
    private static final String[] ACCESS = {"只读", "逐次确认", "自动放行"};
    private static final String[] DURATION = {"10 分钟", "保持至断开", "重启解锁后恢复"};
    private int channel, access, duration;
    private boolean direct() { return channel!=2; }
    private boolean fixed() { return channel==1; }
    private boolean controls() { return access!=0; }
    private boolean automatic() { return access==2; }
    private boolean keep() { return duration!=0; }
    private boolean restore() { return duration==2; }
    private void pick(String title, String[] choices, int value, java.util.function.IntConsumer save) {
        dialog = new AlertDialog.Builder(a).setTitle(title)
                .setSingleChoiceItems(choices, value, (d,index) -> {
                    d.dismiss();
                    save.accept(index);
                    edit();
                }).setNegativeButton("取消",null).show();
    }
    private final Button app, connect, copy, credentials, bulk;
    private final TextView notice;
    private final EditText endpoint;
    private final TextView status;
    private final LinearLayout body;
    private String target;
    private android.content.SharedPreferences profile() {
        return a.getSharedPreferences("bridge_panel_profile",Activity.MODE_PRIVATE);
    }
    private void loadProfile() {
        syncing=true;
        android.content.SharedPreferences p=profile();
        android.content.SharedPreferences old=a.getSharedPreferences("bridge_start_v1",Activity.MODE_PRIVATE);
        String prior=p.getString("apps",null);
        if(prior==null && old.getBoolean("restore",false)) prior=old.getString("scope",null);
        if(prior==null) target=ordinary();
        else if(prior.isEmpty()) target=null;
        else {
            try { BridgeRules.scope(prior); target=prior; }
            catch(IllegalArgumentException bad) { target=null; }
        }
        boolean configured=NamedTunnel.configured(a);
        channel=!p.getBoolean("direct",true) ? 2 : p.getBoolean("named",configured) ? 1 : 0;
        access=!p.getBoolean("clicks",old.getBoolean("clicks",true)) ? 0
                : p.getBoolean("auto",old.getBoolean("auto",false)) ? 2 : 1;
        duration=fixed() && p.getBoolean("restore",old.getBoolean("restore",false)) ? 2
                : p.getBoolean("keep",configured) ? 1 : 0;
        adb.setChecked(p.getBoolean("adb",false) && AdbIdentity.saved(a));
        syncing=false;
    }
    private void remember() {
        profile().edit().putString("apps",target==null?"":target).putBoolean("direct",direct())
                .putBoolean("named",fixed()).putBoolean("clicks",controls())
                .remove("shop").putBoolean("keep",keep())
                .putBoolean("auto",automatic()).putBoolean("restore",restore())
                .putBoolean("adb",adb.isChecked()).apply();
    }
    private void edit() {
        if (syncing) return;
        refresh();
        remember();
    }
    private boolean syncing;
    private AlertDialog dialog;

    BridgePanel(Activity a, PowerFixUi ui, LinearLayout page) {
        this.a = a;
        this.ui = ui;
        LinearLayout panel = ui.panel(page, 16);
        // Keep the connection state visible even when the setup controls are folded.
        status = ui.feedback(panel);
        LinearLayout card = ui.disclosure(panel, "手机 MCP", false);
        SetupGuide.mcp(ui,ui.disclosure(card,"配置与使用指南",false));
        service = ui.toggle(card, "PowerFix 手机控制", false);
        ui.body(card, "在系统无障碍中开启同名服务，允许读取和操作所选应用。只用电源键唤醒无需开启。", 0);
        service.setOnCheckedChangeListener((v, enabled) -> {
            if (syncing) return;
            refresh();
            if (!enabled && PhoneBridgeService.instance != null) {
                PhoneBridgeService.instance.disconnect("已断开，已取消自动恢复");
                PhoneBridgeService.instance.disableSelf();
                service.setEnabled(false);
                return;
            }
            try { a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (RuntimeException e) { Toast.makeText(a, "请在无障碍设置中手动开启。", Toast.LENGTH_LONG).show(); }
        });
        body = ui.column(card, 8);
        copy = ui.primary(body, "复制 Gemini 连接地址", this::copyAddress);
        route = ui.link(body,"",() -> pick("连接方式",ROUTES,channel,i -> channel=i));
        operations = ui.link(body,"",() -> pick("屏幕操作",ACCESS,access,i -> access=i));
        lifetime = ui.link(body,"",() -> pick("连接时长",fixed()?DURATION:Arrays.copyOf(DURATION,2),
                duration,i -> duration=i));
        NamedTunnel.incoming(a);
        if (PowerFixSettings.isHyperOs())
            backgroundPermission=ui.link(body,"PowerFix · 后台弹出界面",this::openBackgroundAccess);
        backgroundStatus(null);
        endpoint = new EditText(a);
        endpoint.setHint("粘贴手机连接地址");
        endpoint.setTextSize(15);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        endpoint.setSingleLine(true);
        endpoint.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) endpoint.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        body.addView(endpoint, ui.params(8));
        notice = ui.body(body, "", 6);
        connect = ui.primary(body, "启动手机 MCP", this::connect);
        LinearLayout options = ui.disclosure(body,"应用范围与高级选项",false);
        bulk = ui.link(options, "恢复默认应用范围", this::selectOrdinary);
        app = ui.link(options, "选择允许控制的应用", this::choose);
        adb = ui.toggle(options, "本机 ADB · 读取屏幕参数", false);
        ui.body(options,"只查分辨率和密度，需已配对并打开无线调试。普通操作和 OCR 无需此权限。",0);
        credentials = ui.link(options,"导入独立隧道",this::configure);
        loadProfile();
        adb.setOnCheckedChangeListener((v,on)->edit());
        body.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { PhoneBridgeService.changed = change; }
            public void onViewDetachedFromWindow(View v) { close(); }
        });
    }
    private final Runnable change = this::refresh;

    void refresh() {
        syncing = true;
        PhoneBridgeService s = PhoneBridgeService.instance;
        service.setEnabled(true);
        service.setChecked(s != null);
        body.setVisibility(s == null ? View.GONE : View.VISIBLE);
        boolean active = s != null && s.session != null;
        if (active) {
            target = s.session.scope;
            duration=s.restoring()?2:s.session.keep?1:0;
            channel=s.session.named?1:s.session.direct?0:2;
            access=!s.session.clicks?0:s.session.auto?2:1;
            adb.setChecked(s.session.adb);
        }
        app.setText(target == null ? "选择应用 · 可多选" : "允许控制 " + BridgeRules.scope(target).size() + " 个应用 · 查看范围");
        bulk.setVisibility(!active && target==null ? View.VISIBLE : View.GONE);
        app.setEnabled(true);
        adb.setEnabled(!active && Build.VERSION.SDK_INT >= 30 && AdbIdentity.saved(a));
        boolean local = direct();
        boolean fixed = fixed();
        if(!fixed && restore()) duration=1;
        route.setText("连接方式　" + ROUTES[channel] + (active ? "" : "  ▾"));
        operations.setText("屏幕操作　" + ACCESS[access] + (active ? "" : "  ▾"));
        lifetime.setText("连接时长　" + DURATION[duration] + (active ? "" : "  ▾"));
        for(Button choice:new Button[]{route,operations,lifetime}) choice.setEnabled(!active);
        credentials.setVisibility(fixed && !active ? View.VISIBLE : View.GONE);
        credentials.setText(NamedTunnel.configured(a) ? "移除固定地址和隧道凭据" : "导入独立隧道");
        endpoint.setVisibility(active || local ? View.GONE : View.VISIBLE);
        notice.setText((fixed ? "更改应用范围或读写权限后需更新地址。" : local ? "临时地址每次启动都会变。" : "请使用可信的 HTTPS 中转。")
                + (keep() ? "锁屏暂停。" : "息屏断开。")
                + (controls() && Build.VERSION.SDK_INT>=34 ? "控件不可用时默认用本机 OCR。" : "")
                + (active && controls() && !s.session.shop ? "沿用旧授权，需重新启动并确认才含购物操作。"
                   : controls() ? "含加购与进入结算页，下单和付款由你完成。" : "")
                + (active ? "断开后可修改配置。" : ""));
        // Runtime restoration intentionally omits ADB. Keep the user’s saved profile intact.
        copy.setVisibility(active && s.session.publicUrl != null ? View.VISIBLE : View.GONE);
        connect.setText(active ? "立即断开" : fixed && !NamedTunnel.configured(a) ? "导入独立隧道" : local ? "启动手机 MCP" : "连接自建中转");
        ui.show(status, s == null ? "" : s.status, active ? ui.success : ui.secondary);
        syncing = false;
    }

    void backgroundStatus(Boolean allowed) {
        if(backgroundPermission!=null) ui.permissionButton(backgroundPermission,"PowerFix · 后台弹出界面",allowed);
    }

    private void openBackgroundAccess() {
        try {
            a.startActivity(new Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter")
                    .putExtra("extra_pkgname",a.getPackageName()));
        } catch (RuntimeException missing) {
            try { a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package",a.getPackageName(),null))); }
            catch (RuntimeException unavailable) {
                Toast.makeText(a,"请在系统应用管理中打开 PowerFix 的权限设置",Toast.LENGTH_LONG).show();
            }
        }
    }

    private void configure() {
        if (NamedTunnel.configured(a)) {
            dialog = new AlertDialog.Builder(a).setTitle("移除手机中的隧道凭据？")
                    .setMessage("之前的连接地址将失效。下次需重新导入，不会删除 Cloudflare 站点。")
                    .setNegativeButton("取消",null).setPositiveButton("移除",(d,i) -> {
                        NamedTunnel.forget(a);
                        refresh();
                    }).show();
            return;
        }
        java.io.File f = NamedTunnel.incoming(a);
        if (f == null || !f.isFile()) {
            ui.show(status,"请先用电脑把本隧道的 powerfix-tunnel.json 放入 PowerFix 专属文件夹，详见「配置与使用指南」。",ui.danger);
            return;
        }
        try {
            NamedTunnel.provision(a);
            refresh();
            ui.show(status,"已加密保存独立隧道。请选应用并启动。",ui.success);
        } catch (Exception invalid) { ui.show(status,"导入失败，请重新传入独立隧道文件。",ui.danger); }
    }

    private void copyAddress() {
        PhoneBridgeService s = PhoneBridgeService.instance;
        if (s == null || s.session == null || !s.session.live() || s.session.publicUrl == null) return;
        ClipData data = ClipData.newPlainText("PowerFix MCP",s.session.publicUrl);
        PersistableBundle flags = new PersistableBundle();
        flags.putBoolean("android.content.extra.IS_SENSITIVE",true);
        data.getDescription().setExtras(flags);
        try {
            a.getSystemService(ClipboardManager.class).setPrimaryClip(data);
            Toast.makeText(a,"地址含访问密钥，请仅粘贴到 Gemini 连接器设置。",Toast.LENGTH_LONG).show();
        } catch (SecurityException e) { Toast.makeText(a,"剪贴板不可用。",Toast.LENGTH_SHORT).show(); }
    }

    private TreeMap<String,String> available() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        TreeMap<String,String> apps = new TreeMap<>();
        for (ResolveInfo r : a.getPackageManager().queryIntentActivities(i, 0)) {
            String p = r.activityInfo.packageName;
            if (BridgeRules.bulk(p,r.loadLabel(a.getPackageManager()).toString()))
                apps.put(r.loadLabel(a.getPackageManager()) + "\n" + p, p);
        }
        return apps;
    }

    private String ordinary() {
        Set<String> selected = new TreeSet<>();
        for (Map.Entry<String,String> e:available().entrySet())
            if(BridgeRules.bulk(e.getValue(),e.getKey())) selected.add(e.getValue());
        return selected.isEmpty() ? null : android.text.TextUtils.join(",",selected);
    }
    private void selectOrdinary() {
        target=ordinary();
        edit();
    }

    private void choose() {
        PhoneBridgeService current = PhoneBridgeService.instance;
        if (current!=null && current.session!=null) {
            dialog = new AlertDialog.Builder(a).setTitle("本次允许的应用")
                    .setMessage(current.session.scope.replace(",","\n"))
                    .setPositiveButton("关闭",null).show();
            return;
        }
        TreeMap<String,String> apps=available();
        String[] labels = apps.keySet().toArray(new String[0]);
        Set<String> selected = new TreeSet<>();
        if (target != null) selected.addAll(BridgeRules.scope(target));
        selected.retainAll(apps.values());
        boolean[] checked = new boolean[labels.length];
        for(int n=0;n<labels.length;n++) checked[n]=selected.contains(apps.get(labels[n]));
        dialog = new AlertDialog.Builder(a).setTitle("允许控制的应用 · 可多选")
                .setMultiChoiceItems(labels, checked, (d,n,on) -> {
                    String p=apps.get(labels[n]);
                    if(on) selected.add(p); else selected.remove(p);
                })
                .setNeutralButton("全选普通应用",null)
                .setPositiveButton("确定",(d,which)->{
                    target = selected.isEmpty() ? null : android.text.TextUtils.join(",",selected);
                    edit();
                }).setNegativeButton("取消", null).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            int found=0;
            for(int n=0;n<labels.length;n++) {
                boolean on=BridgeRules.bulk(apps.get(labels[n]),labels[n]);
                dialog.getListView().setItemChecked(n,on);
                if(on) { selected.add(apps.get(labels[n])); found++; } else selected.remove(apps.get(labels[n]));
            }
            Toast.makeText(a,"已勾选 "+found+" 个普通应用，可继续调整",Toast.LENGTH_SHORT).show();
        });
    }

    private void connect() {
        PhoneBridgeService s = PhoneBridgeService.instance;
        if (s == null) { refresh(); return; }
        if (s.session != null) { s.disconnect("已断开，已取消自动恢复"); loadProfile(); refresh(); return; }
        boolean local = direct();
        boolean fixed = local && fixed();
        if (fixed && !NamedTunnel.configured(a)) { configure(); return; }
        if (target == null) { choose(); return; }
        String url = local ? "" : endpoint.getText().toString().trim();
        if (!local && !BridgeRules.validEndpoint(url)) {
            ui.show(status, "请输入中转生成的 HTTPS 手机连接地址，勿填 Gemini 地址。", ui.danger);
            return;
        }
        if (adb.isChecked() && PairingPanel.wirelessOff(a)) {
            ui.show(status, "请先开启无线调试，或关闭本机 ADB 选项。", ui.danger);
            return;
        }
        dialog = new AlertDialog.Builder(a).setTitle(automatic() ? "允许自动操作所选应用？" : controls() ? "逐次确认操作所选应用？" : "允许读取所选应用？")
                .setMessage("共 "+BridgeRules.scope(target).size()+" 个应用。"+ (local ? (fixed ? "通过独立 Cloudflare 隧道连接。" : "通过 Cloudflare 临时隧道连接。")
                        : "中转主机 " + java.net.URI.create(url).getHost())
                        + "\n持有完整地址的人可读取所选应用的可见文字。"
                        + (controls() && Build.VERSION.SDK_INT>=34 ? "\n允许按需截取目标应用窗口并在本机 OCR 识别，连接方可得到识别文字和位置。聊天、相册等应用可能含隐私，请核对列表。" : "")
                        + (automatic() ? "还可直接打开、搜索、点击、返回与滚动，无需你逐次确认。" : "")
                        + (controls() ? "\n屏幕操作包括加购与进入结算页，会更改购物车。下单和付款由你完成。" : "")
                        + (restore() ? "\n重启解锁后自动恢复上述权限。立即断开可取消。" : keep() ? "\n连接不限时，解锁后恢复。使用完请立即断开。" : "") + "\n\n" + target.replace(",","\n"))
                .setNegativeButton("取消", null).setPositiveButton(keep() ? "保持连接" : "连接 10 分钟", (d,i) -> {
                    if(s!=PhoneBridgeService.instance || s.session!=null) return;
                    remember();
                    endpoint.setText("");
                    s.begin(url, target, controls(), adb.isChecked(),automatic(),keep(),fixed,restore());
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    void close() {
        if (PhoneBridgeService.changed == change) PhoneBridgeService.changed = null;
        if (dialog != null) dialog.dismiss();
    }
}
