package com.operit.powerfix;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.PersistableBundle;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

final class ContactPicker {
    private final Activity a;
    private final PowerFixUi ui;
    private final Runnable refresh;
    private CancellationSignal pending;
    private Dialog dialog;

    ContactPicker(Activity a, PowerFixUi ui, Runnable refresh) {
        this.a = a;
        this.ui = ui;
        this.refresh = refresh;
    }

    boolean loading() { return pending != null; }

    void close() {
        if (pending != null) pending.cancel();
        pending = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void open() {
        if (loading() || dialog != null) return;
        CancellationSignal job = new CancellationSignal();
        pending = job;
        refresh.run();
        new Thread(() -> {
            ContactPrompt data = new ContactPrompt();
            try (Cursor c = a.getContentResolver().query(Phone.CONTENT_URI,
                    new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, Phone.SORT_KEY_PRIMARY + " ASC", job)) {
                if (c == null) throw new IllegalStateException();
                while (!job.isCanceled() && c.moveToNext()) data.add(c.getString(0), c.getString(1));
            } catch (RuntimeException failure) {
                a.runOnUiThread(() -> complete(job, null));
                return;
            }
            a.runOnUiThread(() -> complete(job, data));
        }, "ContactSelection").start();
    }

    private void complete(CancellationSignal job, ContactPrompt data) {
        if (job != pending || a.isDestroyed() || a.isFinishing()) return;
        pending = null;
        refresh.run();
        if (!a.hasWindowFocus() || a.checkSelfPermission(Manifest.permission.READ_CONTACTS) != 0) return;
        if (data == null || data.names.isEmpty()) {
            Toast.makeText(a, data == null ? "无法读取，请检查权限后重试。" : "未找到同时包含姓名和有效电话号码的联系人。", Toast.LENGTH_LONG).show();
            return;
        }
        preview(data);
    }

    void preview(ContactPrompt data) {
        Dialog d = new Dialog(a);
        dialog = d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = d.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setBackgroundDrawable(ui.round(ui.surface, 20));
        d.setOnDismissListener(v -> { if (dialog == d) dialog = null; });
        LinearLayout root = ui.column(null, 0);
        root.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(12));
        root.setSaveFromParentEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        LinearLayout top = ui.row(root, 0);
        TextView title = ui.title(top, "选择联系人", 19, 0);
        ui.stretch(title);
        ui.link(top, "关闭", d::dismiss).setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        LinearLayout select = ui.column(root, 0);
        select.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        ui.body(select, "仅列出有姓名和普通电话号码的条目。每 25 条生成一批。", 0);
        Button all = ui.link(select, "全选", () -> {});
        ListView list = new ListView(a);
        select.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        list.setSaveEnabled(false);
        List<String> labels = new ArrayList<>();
        for (int i=0; i<data.names.size(); i++) labels.add(data.names.get(i) + "\n" + data.numbers.get(i));
        list.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_list_item_multiple_choice, labels));
        Button next = ui.primary(select, "", () -> {});
        Runnable changed = () -> {
            int count = list.getCheckedItemCount();
            next.setEnabled(count > 0);
            next.setAlpha(count > 0 ? 1f : .5f);
            next.setText("预览提示词 · 已选 " + count + " 条");
            all.setText(count == labels.size() ? "取消全选" : "全选 " + labels.size() + " 条");
        };
        list.setOnItemClickListener((p,v,i,id) -> changed.run());
        all.setOnClickListener(v -> {
            boolean check = list.getCheckedItemCount() != labels.size();
            for (int i=0; i<labels.size(); i++) list.setItemChecked(i, check);
            changed.run();
        });
        changed.run();
        LinearLayout preview = ui.column(root, 0);
        preview.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        preview.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(a);
        preview.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout box = ui.column(null, 0);
        scroll.addView(box);
        TextView content = ui.body(box, "", 0);
        content.setSaveEnabled(false);
        LinearLayout pager = ui.row(preview, 2);
        Button prev = ui.link(pager, "重选", () -> {});
        ui.stretch(prev);
        Button more = ui.link(pager, "下一批", () -> {});
        more.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ui.stretch(more);
        ui.body(preview, "复制会将姓名和号码放入剪贴板。请在 Gemini 粘贴，确认后再发送。", 2);
        Button copy = ui.primary(preview, "复制本批提示词", () -> {});
        Button launch = ui.link(preview, "打开 Gemini", () -> openGemini(a));
        launch.setGravity(Gravity.CENTER);
        ArrayList<Integer> selected = new ArrayList<>();
        int[] page = {0};
        Runnable render = () -> {
            int count = ContactPrompt.batches(selected.size());
            title.setText("提示词  " + (page[0]+1) + " / " + count);
            content.setText(data.render(selected, page[0]));
            scroll.scrollTo(0, 0);
            prev.setText(page[0] == 0 ? "重选" : "上一批");
            more.setVisibility(page[0]+1 < count ? View.VISIBLE : View.INVISIBLE);
            copy.setText("复制本批提示词");
        };
        next.setOnClickListener(v -> {
            selected.clear();
            for (int i=0; i<labels.size(); i++) if (list.isItemChecked(i)) selected.add(i);
            if (selected.isEmpty()) return;
            page[0] = 0;
            select.setVisibility(View.GONE);
            preview.setVisibility(View.VISIBLE);
            render.run();
        });
        prev.setOnClickListener(v -> {
            if (page[0] > 0) { page[0]--; render.run(); }
            else {
                title.setText("选择联系人");
                select.setVisibility(View.VISIBLE);
                preview.setVisibility(View.GONE);
            }
        });
        more.setOnClickListener(v -> { page[0]++; render.run(); });
        copy.setOnClickListener(v -> {
            ClipData clip = ClipData.newPlainText("PowerFix", content.getText().toString());
            PersistableBundle flags = new PersistableBundle();
            flags.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(flags);
            try {
                a.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                copy.setText("已复制 · 去 Gemini 粘贴");
            } catch (SecurityException failed) { copy.setText("复制失败，点此重试"); }
        });
        d.setContentView(root);
        d.show();
        int w = a.getResources().getConfiguration().screenWidthDp;
        int h = a.getResources().getConfiguration().screenHeightDp;
        window.setLayout(ui.dp(Math.min(500, w-24)), ui.dp(Math.min(650, h-32)));
    }

    static void openGemini(Activity a) {
        Intent intent = a.getPackageManager().getLaunchIntentForPackage("com.google.android.apps.bard");
        if (intent != null) {
            try { a.startActivity(intent); return; } catch (RuntimeException ignored) {}
        }
        Toast.makeText(a, "请手动打开 Gemini 普通对话。", Toast.LENGTH_LONG).show();
    }
}
