package com.operit.powerfix;
import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
public class Fixture extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        PowerFixUi ui = new PowerFixUi(this);
        LinearLayout root = ui.column(null,0);
        setContentView(root);
        android.widget.EditText input=new android.widget.EditText(this);
        input.setHint("搜索商品");
        root.addView(input);
        ui.primary(root,"搜索",()->{
            if (!"降噪耳机".contentEquals(input.getText())) return;
            root.removeAllViews();
            ui.primary(root,"耳机 A 199 元",()->{
                root.removeAllViews();
                ui.primary(root,"耳机 A 详情",()->{});
                ui.primary(root,"加入购物车",()->{
                    root.removeAllViews();
                    ui.primary(root,"去结算",()->{
                        root.removeAllViews();
                        ui.body(root,"模拟地址不应出现在返回值中",0);
                        ui.body(root,"合计 ￥199.00",0);
                        ui.primary(root,"提交订单",()->{throw new AssertionError("order");});
                    });
                });
            });
            ui.primary(root,"耳机 B 249 元",()->{});
        });
        ui.primary(root,"模拟联系人",()->{
            ContactPrompt data = new ContactPrompt();
            for(int n=0;n<26;n++) data.add("测试用户"+n,"+120255501"+(10+n));
            new ContactPicker(this,ui,()->{}).preview(data);
        });
    }
}
