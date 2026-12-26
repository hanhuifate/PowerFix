package com.operit.phonemcp;
import java.net.URI;
import java.util.*;

final class BridgeRules {
    static boolean connected(boolean keep, long age, boolean unlocked) {
        return keep || (unlocked && age >= 0 && age < 600_000);
    }
    static boolean mayAct(boolean connected, boolean unlocked, boolean enabled,
                          boolean auto, boolean approved) {
        return connected && unlocked && enabled && (auto || approved);
    }
    static boolean validHost(String host) {
        return host != null && host.length() < 254
                && host.matches("([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");
    }
    static boolean rotateKey(String previous, String next, boolean oldAuto, boolean newAuto) {
        return !previous.equals(next) || (!oldAuto && newAuto);
    }
    static boolean allowed(String pkg) {
        return pkg != null && pkg.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")
                && !pkg.toLowerCase(Locale.ROOT).matches(".*(powerfix|phonemcp|permissioncontroller|settings|systemui|securitycenter|packageinstaller|credential|keyguard|password|bank|wallet|pay|authenticator|inputmethod|quicksearchbox|apps\\.bard|launcher|keychain|keystore|packageinstaller|biometric|autofill|incallui|contacts|dialer|android\\.phone|android\\.mms|authmanager|lockscreen|com\\.miui\\.home).*");
    }
    // Exclude common private and administrative apps from bulk approval.
    static boolean bulk(String pkg,String label) {
        return allowed(pkg) && !(pkg+" "+label).toLowerCase(Locale.ROOT).matches(
                "(?s).*(银行|钱包|证券|理财|借款|金融|交易所|信贷|借贷|基金|股票|支付|信用卡|保险|认证器|令牌|密码|密钥|安全中心|远程控制|终端|"
                +"finance|banking|crypto|vault|authenticat|passkey|keepass|bitwarden|1password|termux|shizuku|remotecontrol|"
                +"anydesk|teamviewer|binance|coinbase|okx|icbc|cmbchina|ccbft|chinastock|unionpay|jingdong.jr|jd.jrapp).*");
    }
    static boolean ocrEligible(String pkg,String label) {
        return bulk(pkg,label) && !(pkg+" "+label).toLowerCase(Locale.ROOT).matches(
                "(?s).*(银行|钱包|证券|理财|借款|金融|交易所|认证|令牌|密码|密钥|安全中心|文件管理|相册|通讯录|邮箱|短信|微信|设置|远程控制|终端|"
                +"finance|crypto|vault|authenticat|passkey|keepass|bitwarden|1password|proton|termux|shizuku|adb|remotecontrol|"
                +"anydesk|teamviewer|filemanager|documentsui|gallery|photos|messaging|tencent\\.mm|tencent\\.mobileqq|telegram|whatsapp|signal|mail).*");
    }
    static SortedSet<String> scope(String csv) {
        SortedSet<String> apps = new TreeSet<>();
        if (csv == null || csv.length()>32768) throw new IllegalArgumentException();
        for (String p : csv.split(",",-1)) {
            if (!allowed(p) || !apps.add(p)) throw new IllegalArgumentException();
        }
        return Collections.unmodifiableSortedSet(apps);
    }
    static boolean restore(boolean fixed, boolean keep, boolean requested) {
        return fixed && keep && requested;
    }
    static boolean searchBox(String hint, String id, String description) {
        String metadata = (hint+" "+id.substring(id.lastIndexOf('/')+1)+" "+description).toLowerCase(Locale.ROOT);
        return safe(metadata) && metadata.matches("(?s).*(搜索|搜一搜|搜商品|查找商品|search|query_input).*")
            && !metadata.matches("(?s).*(address|url_bar|地址|消息|聊天|评论|手机号|邮箱|证件|银行卡|验证码|密码|回复|chat|message|comment|email|phone).*");
    }
    static boolean query(String text) {
        return text!=null && !text.trim().isEmpty() && text.length()<=96
            && !text.matches("(?s).*[\\p{Cc}\\p{Cf}].*");
    }
    static boolean input(String text) {
        return text!=null && !text.isEmpty() && text.length()<=200
                && !text.matches("(?s).*[\\p{Cc}&&[^\\n\\t]].*") && !text.matches("(?s).*\\p{Cf}.*");
    }
    static boolean meaningful(String text) {
        if (text==null) return false;
        String t=text.trim();
        return !t.isEmpty() && !t.matches("[\\p{Punct}\\p{S}|｜/\\\\·•\\-_=+]+");
    }
    static boolean wheel(String text) {
        return text!=null && text.replaceAll("\\s+","").matches("[0-9]{8,}");
    }
    // Strip quantified sales counts and shipping timeframes; real payment copy in the same card is still checked.
    private static final java.util.regex.Pattern SALES=java.util.regex.Pattern.compile(
            "(?:[0-9][0-9,]{0,10}(?:[.][0-9]{1,2})?[万萬千亿億kKwW]?[+]?人(?:已)?(?:付款|购买|購買|买过|買過)|付款后[0-9]{1,3}(?:小时|天)内发货)");
    static String withoutSales(String text) {
        if (text==null) return "";
        String normalized=java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\s\\p{Z}\\p{Cf}]+","");
        return SALES.matcher(normalized).replaceAll("销量");
    }
    private static final java.util.regex.Pattern HARD_PAYMENT=java.util.regex.Pattern.compile(
            "(付钱|1分钱|0[.]01元|跳转至支付宝|支付宝|转账|汇款|扣款|续费|买单|收银台|下单|立即购买|马上购买|一键购买|"
            +"立即支付|去支付|确认支付|支付订单|跳转并支付|并付费|付费|去付款|立即付款|确认付款|请他人付款|代付|"
            +"去结算|去结账|结算\\([0-9]+\\)|提交订单|确认订单|立即下单|确认下单|加入购物车|加入购物袋|"
            +"立即充值|去充值|余额充值|话费充值|充值中心|在线充值|会员充值|充值[0-9]|提现|借款|免密支付|刷脸付|"
            +"placeorder|ordernow|paynow|paywith|proceedtopay|confirmorder|checkoutnow|buyitnow|buynow|addtocart|addtobag|payment|checkout|purchase|transfer|recharge)");
    private static final java.util.regex.Pattern RISK_SHORT=java.util.regex.Pattern.compile(
            "^(付款|支付|购买|结算|结账|充值|买单|下单|pay)$");
    static boolean hardPaymentAction(String text) {
        if (text==null) return false;
        String s=withoutSales(text).toLowerCase(Locale.ROOT);
        return HARD_PAYMENT.matcher(s).find() || (s.length()<=12 && RISK_SHORT.matcher(s).matches());
    }
    static boolean risk(String text) {
        return hardPaymentAction(text);
    }
    private static final java.util.regex.Pattern BLOCKED_VIEW_ID=java.util.regex.Pattern.compile(
            "(?i)(^|_|-)(payment|pay_now|pay_btn|btn_pay|confirm_pay|submit_order|order_submit|place_order|confirm_order|"
            +"buy_now|btn_buy_now|buy_btn|checkout|add_to_cart|add_cart|cart_btn|password|passwd|pwd|otp|verify_code|sms_code|"
            +"bank_card|credit_card|transfer|recharge|top_up|withdraw|delete_btn|btn_delete|uninstall|send_btn|btn_send|login_btn|btn_login)($|_|-|[0-9])");
    static boolean safeViewId(String viewId) {
        if (viewId==null || viewId.isEmpty() || "null".equals(viewId)) return true;
        String entry=viewId.substring(viewId.lastIndexOf('/')+1);
        return !BLOCKED_VIEW_ID.matcher(entry).find();
    }
    static boolean isLayoutContainerId(String viewId) {
        if (viewId==null || viewId.isEmpty() || "null".equals(viewId)) return false;
        String entry=viewId.substring(viewId.lastIndexOf('/')+1).toLowerCase(Locale.ROOT);
        return entry.contains("homepage_root_layout") || entry.contains("tb_main_fragment")
                || entry.equals("root_layout") || entry.endsWith("_root_layout")
                || entry.endsWith("_main_fragment") || entry.contains("recycler_view")
                || entry.contains("feed_container") || entry.contains("viewpager");
    }
    private static final java.util.regex.Pattern PRODUCT_BADGES=java.util.regex.Pattern.compile(
            "(先用后付|先享后付|退货宝|红包抵扣|领红包|满减红包|立减红包|大额红包|假一赔四|买贵必赔|官方立减|百亿补贴|分期免息|极速退款|破损包退|过敏包退|坏果包赔|回购|复购|团购|抢购|限购|已购|选购|买[0-9]+送[0-9]+|包邮)");
    static boolean safeProductCard(String text) {
        if (text==null || text.trim().isEmpty()) return false;
        if (checkout(text) || privateView(text) || hardPaymentAction(text)) return false;
        String cleaned=PRODUCT_BADGES.matcher(withoutSales(text)).replaceAll("");
        return safe(cleaned) && !risk(cleaned);
    }
    static boolean chooser(String pkg) {
        if (pkg==null) return false;
        String p=pkg.toLowerCase(Locale.ROOT);
        return PromptPolicy.system(pkg) || p.contains("resolver") || p.contains("intentresolver")
                || p.contains("xspace") || p.contains("doubleapp") || p.contains("multiapp") || p.contains("cloneapp");
    }
    static String closeLabel(String viewId, String desc) {
        String id=viewId==null ? "" : viewId.toLowerCase(Locale.ROOT);
        String d=desc==null ? "" : desc;
        if (id.matches(".*(close|dismiss|cancel|iv_close|btn_close).*") || d.matches("(?i).*(关闭|close|dismiss).*"))
            return d.trim().isEmpty() ? "关闭" : d.trim();
        return "";
    }
    static boolean validEndpoint(String address) {
        try {
            URI u = URI.create(address);
            return "https".equals(u.getScheme()) && u.getHost()!=null && u.getUserInfo()==null
                    && u.getRawQuery()==null && u.getRawFragment()==null
                    && u.getRawPath().matches("/device/[a-zA-Z0-9_-]{43}");
        } catch (RuntimeException bad) { return false; }
    }
    static boolean shopButton(String text) {
        if (text==null || text.length()>64) return false;
        String s=java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z} ]","").toLowerCase(Locale.ROOT);
        return s.matches("(加入购物车|加入购物袋|加购|去结算|结算|去结账|addtocart|addtobag|checkout|proceedtocheckout)(\\([0-9]{1,3}\\))?");
    }
    static boolean checkout(String label) {
        return label!=null && label.matches("(?is).*(提交订单|确认订单|订单确认|确认下单|立即下单|应付金额|收货地址|填写订单|确认付款|立即付款|确认支付|去支付|货到付款下单|place order|review order|order summary|pay now).*");
    }
    static boolean privateView(String label) {
        return label!=null && label.matches("(?is).*(输入验证码|短信验证码|支付密码|请输入密码|登录密码|输入银行卡|收银台|one.time pass(code|word)|enter password|security code|card number|verify your identity).*");
    }
    static boolean safe(String text) {
        if (text==null) return true;
        return !withoutSales(text).toLowerCase(Locale.ROOT).matches("(?s).*(结算|结账|加入购物袋|下单|免密|先用后付|货到付款|先享后付|分期付|立即付|刷脸付|立即订购|立即预订|确认预订|订金|定金|开通|buyitnow|paylater|cashondelivery|买单|立即买|马上买|立即抢|一键买|加入购物车|加购|去抢购|开通|签约|续费|扣款|付款|付费|充值|退款|确认订单|收货|收银|汇款|借款|提现|分享|允许|清空|注销|注册|验证身份|红包|扫码|确认兑换|checkout|placeorder|ordernow|paynow|paywith|purchase|confirmorder|checkoutnow|cancelorder|removeaccount|proceedtopay|subscribe|addtocart|addtobag|subscribe|authorize|password|支付|确认付款|转账|发送|同意|授权|删除|购买|卸载|安装|密码|登录|验证码|拨号|打电话|提交|发帖|发布|send|submit|buy|delete|confirm|log ?in|sign ?in|install|grant|allow|payment|purchase|transfer).*");
    }
}
