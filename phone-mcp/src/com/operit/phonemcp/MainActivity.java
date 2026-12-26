package com.operit.phonemcp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.*;

public final class MainActivity extends Activity {
    private PluginUi ui;
    private Switch service, launchMode;
    private Button leave, route, operations, lifetime, app, connect, copy, aatCopy, credentials, bulk, prompt, rotate, migrate;
    private TextView notice, status, progress;
    private LinearLayout body;
    private EditText endpoint;
    private static final String[] ROUTES = {"临时隧道", "固定域名", "自建中转"};
    private static final String[] ACCESS = {"只读", "逐次确认", "自动放行"};
    private static final String[] DURATION = {"10 分钟", "保持至断开", "重启解锁后恢复"};
    private int channel, access, duration;
    private String target;
    private boolean syncing, legacyAvailable;
    private AlertDialog dialog;
    private boolean direct() { return channel!=2; }
    private boolean fixed() { return channel==1; }
    private boolean controls() { return access!=0; }
    private boolean automatic() { return access==2; }
    private boolean keep() { return duration!=0; }
    private boolean restore() { return duration==2; }

    private android.content.SharedPreferences profile() {
        return getSharedPreferences("bridge_panel_profile", MODE_PRIVATE);
    }
    private void loadProfile() {
        syncing=true;
        android.content.SharedPreferences p=profile();
        android.content.SharedPreferences old=getSharedPreferences("bridge_start_v1", MODE_PRIVATE);
        String prior=p.getString("apps",null);
        if(prior==null && old.getBoolean("restore",false)) prior=old.getString("scope",null);
        if(prior==null) target=ordinary();
        else if(prior.isEmpty()) target=null;
        else {
            try { BridgeRules.scope(prior); target=prior; }
            catch(IllegalArgumentException bad) { target=null; }
        }
        boolean configured=NamedTunnel.configured(this);
        channel=!p.getBoolean("direct",true) ? 2 : p.getBoolean("named",configured) ? 1 : 0;
        access=!p.getBoolean("clicks",old.getBoolean("clicks",true)) ? 0
                : p.getBoolean("auto",old.getBoolean("auto",false)) ? 2 : 1;
        duration=fixed() && p.getBoolean("restore",old.getBoolean("restore",false)) ? 2
                : p.getBoolean("keep",configured) ? 1 : 0;
        syncing=false;
    }
    private void remember() {
        profile().edit().putString("apps",target==null?"":target).putBoolean("direct",direct())
                .putBoolean("named",fixed()).putBoolean("clicks",controls())
                .putBoolean("keep",keep()).putBoolean("auto",automatic()).putBoolean("restore",restore()).apply();
    }
    private void edit() {
        if (syncing) return;
        refresh();
        remember();
    }
    private void pick(String title, String[] choices, int value, java.util.function.IntConsumer save) {
        dialog = new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(choices, value, (d,index) -> {
                    d.dismiss();
                    save.accept(index);
                    edit();
                }).setNegativeButton("取消",null).show();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0
                && !getPreferences(0).getBoolean("noticeAsked",false)){
            getPreferences(0).edit().putBoolean("noticeAsked",true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},71);
        }
        ui = new PluginUi(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = ui.column(null, 0);
        page.setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(24));
        scroll.addView(page);
        setContentView(scroll);
        scroll.setBackgroundColor(ui.page);
        ui.title(page, "手机 MCP", 24, 0);
        ui.body(page, "让对话助手读取和操作你选定的应用。可单独使用。",6);
        LinearLayout guide=ui.disclosure(page,"连接与使用指南",false);
        ui.step(guide,1,"授权","在系统无障碍中允许「手机 MCP 控制」。如无法切换应用，请允许本插件从后台弹出界面。");
        ui.step(guide,2,"连接","首次试用可选临时隧道、逐次确认和 10 分钟。在「应用范围与高级选项」核对应用，再启动连接。");
        ui.body(guide,"固定域名可从新版 PowerFix 导入旧配置，或将 phone-mcp-tunnel.json 放入 Android/data/com.operit.phonemcp/files 后导入。需要重启恢复时请选择「重启解锁后恢复」并允许插件后台自启动。",6);
        ui.step(guide,3,"接入助手","复制完整地址，仅粘贴到连接器。自建中转请使用服务端提供的对话地址。");
        ui.body(guide,"Gemini 网页版 → 设置 → 关联应用 → 添加自定义应用。需要操作时，用鼠标左键点「可执行操作」，改为「允许」。这和手机上的逐次确认互相独立。",6);
        ui.step(guide,4,"验证","在新对话选择 @AAT，发送复制的连接测试指令。先检查 phone_device，再试打开计算器、点击 7。");
        ui.body(guide,"旧连接提示 404 时，请重新复制完整地址并更新连接。点「立即断开」也会取消自动恢复。",6);
        status = ui.feedback(page);
        progress=ui.feedback(page);
        migrate=ui.link(page,"从 PowerFix 导入",this::migrate);
        service = ui.toggle(page, "手机 MCP 控制", false);
        ui.body(page, "开启后用「保留连接并退出」关闭页面。清理后台可能导致系统关闭无障碍。锁屏时暂停屏幕操作。", 0);
        leave=ui.link(page,"保留连接并退出",this::finishAndRemoveTask);
        if ("Xiaomi".equalsIgnoreCase(Build.MANUFACTURER) || "Redmi".equalsIgnoreCase(Build.BRAND))
            ui.external(page,"允许后台自启动",()->{
                try { startActivity(new Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter")); }
                catch(RuntimeException unavailable){ openBackgroundAccess(); }
            });
        service.setOnCheckedChangeListener((v, enabled) -> {
            if (syncing) return;
            refresh();
            if (!enabled && PhoneBridgeService.instance != null) {
                dialog=new AlertDialog.Builder(this).setTitle("关闭手机 MCP 控制？")
                        .setMessage("会关闭系统无障碍并取消自动恢复。只想退出页面，请选「保留连接并退出」。")
                        .setNegativeButton("取消",null).setPositiveButton("关闭控制",(d,i)->{
                            PhoneBridgeService current=PhoneBridgeService.instance;
                            if(current==null)return;
                            current.disconnect("已断开，已取消自动恢复");
                            current.disableSelf();
                        }).show();
                return;
            }
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (RuntimeException e) { Toast.makeText(this, "请在无障碍设置中手动开启。", Toast.LENGTH_LONG).show(); }
        });
        android.content.SharedPreferences local=getSharedPreferences("local_resume",0);
        Switch resume=ui.toggle(page,"Gemini 手机自动续接",local.getBoolean("enabled",false));
        Switch reopen=ui.toggle(page,"允许返回原 Gemini 对话检查进度",local.getBoolean("reopen",false));
        reopen.setEnabled(resume.isChecked());
        resume.setOnCheckedChangeListener((v,on)->{
            local.edit().putBoolean("enabled",on).apply();reopen.setEnabled(on);
            PhoneBridgeService bridge=PhoneBridgeService.instance;
            if(!on && bridge!=null && bridge.session!=null)bridge.session.progress.resume.reset();
        });
        reopen.setOnCheckedChangeListener((v,on)->local.edit().putBoolean("reopen",on).apply());
        ui.body(page,"仅自动放行模式。核对当前 Gemini 对话后，遇工具上限或 [[CONTINUE]] 时发送「继续」。返回检查可能切换前台应用。通知栏可急停。",6);
        body = ui.column(page, 8);
        copy = ui.primary(body, "复制 MCP 连接地址", () -> copyAddress(false));
        aatCopy = ui.link(body, "仍显示旧名称？复制 AAT 专用地址", () -> copyAddress(true));
        prompt = ui.link(body, "复制连接测试指令", () -> {
            String prompt="请调用 AAT 的 phone_device 一次，只报告连接是否正常、桥接版本、电量、操作模式和 OCR 状态。不要读屏或点击。";
            try {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("PowerFix",prompt));
                Toast.makeText(this,"已复制测试指令，请发给已接入的助手。",Toast.LENGTH_SHORT).show();
            } catch (SecurityException e) { Toast.makeText(this,"剪贴板不可用。",Toast.LENGTH_SHORT).show(); }
        });
        route = ui.link(body,"",() -> pick("连接方式",ROUTES,channel,i -> channel=i));
        operations = ui.link(body,"",() -> pick("屏幕操作",ACCESS,access,i -> access=i));
        launchMode=ui.toggle(body,"无需审批 · 应用启动",false);
        ui.body(body,"自动放行模式下，仅处理小米系统询问手机 MCP 能否打开已选应用的弹窗。可在连接中开启。",0);
        launchMode.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            PhoneBridgeService b=PhoneBridgeService.instance;
            BridgeSession current=b==null?null:b.session;
            if(!on){profile().edit().remove("launch_scope").apply();return;}
            refresh();
            if(current==null || !current.auto || !current.clicks)return;
            dialog=new AlertDialog.Builder(this).setTitle("允许自动确认跨应用启动？")
                .setMessage("只对当前范围内的 "+current.apps.size()+" 个应用生效。遇到小米系统的跨应用启动提示，会自动选择「始终允许」。系统可能长期记住这个选择，关闭此模式不会撤销已允许的启动。相机、定位、通讯录、支付等不包含在内。")
                .setNegativeButton("取消",null).setPositiveButton("开启",(d,i)->{
                    if(b==PhoneBridgeService.instance && b.session==current && current.live())
                        profile().edit().putString("launch_scope",current.scope).apply();
                    refresh();
                }).show();
        });
        lifetime = ui.link(body,"",() -> pick("连接时长",fixed()?DURATION:Arrays.copyOf(DURATION,2),
                duration,i -> duration=i));
        NamedTunnel.incoming(this);
        ui.external(body,"后台弹出与自启动权限",this::openBackgroundAccess);
        endpoint = new EditText(this);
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
        rotate = ui.link(options,"更换连接密钥 · 保留固定域名",this::rotateKey);
        credentials = ui.link(options,"导入独立隧道",this::configure);
        loadProfile();
        body.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { PhoneBridgeService.changed = change; }
            public void onViewDetachedFromWindow(View v) {
                if (PhoneBridgeService.changed == change) PhoneBridgeService.changed = null;
            }
        });
        refresh();
    }

    private final Runnable change = this::refresh;

    @Override protected void onResume() {
        super.onResume();
        legacyAvailable = LegacyImport.available(this);
        refresh();
    }

    private boolean controlGranted() {
        android.content.ComponentName own=new android.content.ComponentName(this,PhoneBridgeService.class);
        try {
            String list=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if(list!=null) for(String entry:list.split(":"))
                if(own.equals(android.content.ComponentName.unflattenFromString(entry)))return true;
        } catch(SecurityException ignored) {}
        return false;
    }

    void refresh() {
        if (ui==null) return;
        syncing = true;
        PhoneBridgeService s = PhoneBridgeService.instance;
        service.setEnabled(true);
        boolean waiting=s==null && controlGranted();
        service.setChecked(s!=null || waiting);
        leave.setVisibility(s!=null && s.session!=null ? View.VISIBLE : View.GONE);
        body.setVisibility(s == null ? View.GONE : View.VISIBLE);
        boolean active = s != null && s.session != null;
        if (active) {
            target = s.session.scope;
            duration=s.restoring()?2:s.session.keep?1:0;
            channel=s.session.named?1:s.session.direct?0:2;
            access=!s.session.clicks?0:s.session.auto?2:1;
        }
        app.setText(target == null ? "选择应用 · 可多选" : "允许控制 " + BridgeRules.scope(target).size() + " 个应用 · 查看范围");
        bulk.setVisibility(!active && target==null ? View.VISIBLE : View.GONE);
        boolean local = direct();
        boolean named = fixed();
        if(!named && restore()) duration=1;
        route.setText("连接方式　" + ROUTES[channel] + (active ? "" : "  ▾"));
        boolean opted=active && s.session.scope.equals(profile().getString("launch_scope",null));
        launchMode.setEnabled(active && (opted || (s.session.auto && s.session.clicks && s.session.live())));
        launchMode.setChecked(opted);
        operations.setText("屏幕操作　" + ACCESS[access] + (active ? "" : "  ▾"));
        lifetime.setText("连接时长　" + DURATION[duration] + (active ? "" : "  ▾"));
        for(Button choice:new Button[]{route,operations,lifetime}) choice.setEnabled(!active);
        migrate.setVisibility(!active && !NamedTunnel.configured(this) && legacyAvailable ? View.VISIBLE : View.GONE);
        rotate.setVisibility(named && !active && NamedTunnel.configured(this) ? View.VISIBLE : View.GONE);
        credentials.setVisibility(named && !active ? View.VISIBLE : View.GONE);
        credentials.setText(NamedTunnel.configured(this) ? "移除固定地址和隧道凭据" : "导入独立隧道");
        endpoint.setVisibility(active || local ? View.GONE : View.VISIBLE);
        notice.setText((named ? "原配置覆盖升级可沿用完整地址。变更授权后请留意换址提示。" : local ? "临时地址每次启动都会变。" : "请使用可信的 HTTPS 中转。")
                + (keep() ? (named ? "锁屏仅可查询连接状态、版本和电量。" : "锁屏暂停。") : "息屏断开。")
                + (controls() && Build.VERSION.SDK_INT>=34 ? "控件不可用时默认用本机 OCR。" : "")
                + (controls() ? "含加购与进入结算页，下单和付款由你完成。" : "")
                + (active ? "断开后可修改配置。" : ""));
        boolean online=active && s.session.health.online();
        boolean live=online && s.session.live();
        copy.setVisibility(live && s.session.publicUrl != null ? View.VISIBLE : View.GONE);
        aatCopy.setVisibility(live && s.session.named && s.session.publicUrl!=null ? View.VISIBLE : View.GONE);
        prompt.setVisibility(live ? View.VISIBLE : View.GONE);
        ui.show(progress,online ? s.session.health.summary(local,live) : "",ui.secondary);
        connect.setText(active ? "立即断开" : named && !NamedTunnel.configured(this) ? "导入独立隧道" : local ? "启动手机 MCP" : "连接自建中转");
        ui.show(status, s == null ? (waiting ? "无障碍已授权，等待系统连接。请检查后台自启动。" : "请开启「手机 MCP 控制」，原连接配置会保留。") : online && !live ? "手机 MCP · 已连接，屏幕操作暂停" : s.status,
                live ? ui.success : active ? ui.primary : ui.secondary);
        syncing = false;
    }

    private void migrate() {
        dialog=new AlertDialog.Builder(this).setTitle("导入旧版手机 MCP 配置？")
                .setMessage("从同签名 PowerFix 复制隧道、应用范围和连接选项，替换插件中的选择。固定域名保留，连接密钥会更换。请核对后再启动。不会复制无线调试配对或自动授权。")
                .setNegativeButton("取消",null).setPositiveButton("导入",(d,i)->{
                    PhoneBridgeService svc=PhoneBridgeService.instance;
                    if (svc!=null && svc.session!=null) return;
                    try {
                        if (!LegacyImport.copy(this,new HashSet<>(available().values()))) {
                            ui.show(status,"PowerFix 中没有可迁移的旧配置。",ui.secondary);
                            return;
                        }
                        loadProfile();
                        refresh();
                        ui.show(status,NamedTunnel.configured(this) ? "已导入。请核对应用后启动，复制新地址更新连接。" : "已导入连接选项，请核对应用范围。",ui.success);
                    } catch (Exception e) { ui.show(status,"导入失败，请确认已覆盖升级同签名 PowerFix。原配置保留。",ui.danger); }
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    private void openBackgroundAccess() {
        try {
            startActivity(new Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter")
                    .putExtra("extra_pkgname",getPackageName()));
        } catch (RuntimeException missing) {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package",getPackageName(),null))); }
            catch (RuntimeException unavailable) {
                Toast.makeText(this,"请在系统应用管理中打开「手机 MCP」的权限设置",Toast.LENGTH_LONG).show();
            }
        }
    }

    private void rotateKey() {
        dialog=new AlertDialog.Builder(this).setTitle("更换连接密钥？")
                .setMessage("旧连接地址将失效。域名、隧道配置和应用范围保留。重新启动后，请复制完整新地址并更新客户端。")
                .setNegativeButton("取消",null).setPositiveButton("更换",(d,i)->{
                    PhoneBridgeService current=PhoneBridgeService.instance;
                    if (current==null || current.session!=null || !NamedTunnel.configured(this)) return;
                    try {
                        NamedTunnel.rotate(this);
                        current.update("密钥已更换，请启动后复制新地址。");
                    } catch (Exception failed) { ui.show(status,"更换失败，请检查固定域名配置。",ui.danger); }
                }).show();
    }

    private void configure() {
        if (NamedTunnel.configured(this)) {
            dialog = new AlertDialog.Builder(this).setTitle("移除手机中的隧道凭据？")
                    .setMessage("插件中的连接地址将失效。下次需重新导入。PowerFix 中的旧副本和 Cloudflare 站点会保留。")
                    .setNegativeButton("取消",null).setPositiveButton("移除",(d,i) -> {
                        PhoneBridgeService current=PhoneBridgeService.instance;
                        if (current==null || current.session!=null) return;
                        current.disconnect("已移除插件中的固定地址");
                        NamedTunnel.forget(this);
                        refresh();
                    }).show();
            return;
        }
        java.io.File f = NamedTunnel.incoming(this);
        if (f == null || !f.isFile()) {
            ui.show(status,"请先用电脑把本隧道的 phone-mcp-tunnel.json 放入 Android/data/com.operit.phonemcp/files，详见「连接与使用指南」。",ui.danger);
            return;
        }
        try {
            boolean removed=NamedTunnel.provision(this);
            refresh();
            ui.show(status,removed ? "已加密保存独立隧道。请选应用并启动。" : "凭据已保存，请手动删除导入目录中的明文配置文件。",removed ? ui.success : ui.danger);
        } catch (Exception invalid) { ui.show(status,"导入失败，原文件已保留，请核对隧道配置后重试。",ui.danger); }
    }

    private void copyAddress(boolean aat) {
        PhoneBridgeService s = PhoneBridgeService.instance;
        BridgeSession session=s==null ? null : s.session;
        String url=session==null ? null : session.publicUrl;
        if (url==null || !session.live() || !session.health.online()) return;
        if (aat) {
            if (!session.named || !url.contains("/mcp/")) return;
            url=url.replace("/mcp/","/aat/mcp/");
        }
        ClipData data = ClipData.newPlainText("PowerFix MCP",url);
        PersistableBundle flags = new PersistableBundle();
        flags.putBoolean("android.content.extra.IS_SENSITIVE",true);
        data.getDescription().setExtras(flags);
        try {
            getSystemService(ClipboardManager.class).setPrimaryClip(data);
            Toast.makeText(this,"地址含访问密钥，请仅粘贴到可信的 MCP 连接器设置。",Toast.LENGTH_LONG).show();
        } catch (SecurityException e) { Toast.makeText(this,"剪贴板不可用。",Toast.LENGTH_SHORT).show(); }
    }

    private TreeMap<String,String> available() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        TreeMap<String,String> apps = new TreeMap<>();
        for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
            String p = r.activityInfo.packageName;
            String label = r.loadLabel(getPackageManager()).toString();
            if (BridgeRules.bulk(p, label)) apps.put(label + "\n" + p, p);
        }
        return apps;
    }
    private String ordinary() {
        Set<String> selected = new TreeSet<>();
        selected.addAll(available().values());
        return selected.isEmpty() ? null : android.text.TextUtils.join(",",selected);
    }
    private void selectOrdinary() {
        target=ordinary();
        edit();
    }
    private void choose() {
        PhoneBridgeService current = PhoneBridgeService.instance;
        if (current!=null && current.session!=null) {
            dialog = new AlertDialog.Builder(this).setTitle("本次允许的应用")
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
        dialog = new AlertDialog.Builder(this).setTitle("允许控制的应用 · 可多选")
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
            Toast.makeText(this,"已勾选 "+found+" 个普通应用，可继续调整",Toast.LENGTH_SHORT).show();
        });
    }

    private void connect() {
        PhoneBridgeService s = PhoneBridgeService.instance;
        if (s == null) { refresh(); return; }
        if (s.session != null) { s.disconnect("已断开，已取消自动恢复"); loadProfile(); refresh(); return; }
        boolean local = direct();
        boolean named = local && fixed();
        if (named && !NamedTunnel.configured(this)) { configure(); return; }
        if (target == null) { choose(); return; }
        TreeSet<String> currentApps=new TreeSet<>(BridgeRules.scope(target));
        if (currentApps.retainAll(available().values())) {
            target=currentApps.isEmpty() ? null : android.text.TextUtils.join(",",currentApps);
            edit();
            ui.show(status,"已移除不可用的应用，请核对范围后再启动。",ui.secondary);
            return;
        }
        String url = local ? "" : endpoint.getText().toString().trim();
        if (!local && !BridgeRules.validEndpoint(url)) {
            ui.show(status, "请输入中转生成的 HTTPS 手机连接地址，勿填 Gemini 地址。", ui.danger);
            return;
        }
        dialog = new AlertDialog.Builder(this).setTitle(automatic() ? "允许自动操作所选应用？" : controls() ? "逐次确认操作所选应用？" : "允许读取所选应用？")
                .setMessage("共 "+BridgeRules.scope(target).size()+" 个应用。"+ (local ? (named ? "通过独立 Cloudflare 隧道连接。" : "通过 Cloudflare 临时隧道连接。")
                        : "中转主机 " + java.net.URI.create(url).getHost())
                        + "\n持有完整地址的人可读取所选应用的可见文字。"
                        + (controls() && Build.VERSION.SDK_INT>=34 ? "\n允许按需截取目标应用窗口并在本机 OCR 识别，连接方可得到识别文字和位置。" : "")
                        + (automatic() ? "还可直接打开、搜索、点击、返回与滚动，无需你逐次确认。" : "")
                        + (controls() ? "\n屏幕操作包括加购与进入结算页，会更改购物车。下单和付款由你完成。" : "")
                        + (named && keep() ? "\n锁屏后，持有完整地址的人仍可查询在线状态、版本和电量。" : "")
                        + (restore() ? "\n重启解锁后自动恢复上述权限。立即断开可取消。" : keep() ? "\n连接不限时，解锁后恢复。使用完请立即断开。" : "") + "\n\n" + target.replace(",","\n"))
                .setNegativeButton("取消", null).setPositiveButton(keep() ? "保持连接" : "连接 10 分钟", (d,i) -> {
                    if(s!=PhoneBridgeService.instance || s.session!=null) return;
                    remember();
                    endpoint.setText("");
                    s.begin(url, target, controls(), automatic(), keep(), named, restore());
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    @Override protected void onDestroy() {
        if (dialog!=null) dialog.dismiss();
        if (PhoneBridgeService.changed==change) PhoneBridgeService.changed=null;
        super.onDestroy();
    }
}
