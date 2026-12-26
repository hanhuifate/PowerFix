package com.operit.phonemcp;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;
import java.util.*;
import java.util.regex.*;

/**
 * Taobao (com.taobao.taobao) recommendation feed and search-result product card recognizer.
 * Exposes verified browse cards as clickable role=product controls even when child title/price
 * nodes are click=false or DinamicX cards handle touch on a container without ACTION_CLICK.
 * Never overrides real payment, checkout, cart, or order-submission controls.
 */
final class TaobaoControls {
    private static final Pattern PRICE_INLINE = Pattern.compile(
            "(?:[¥￥]\\s*[0-9]{1,6}(?:\\.[0-9]{1,2})?|[0-9]{1,6}(?:\\.[0-9]{1,2})?\\s*元)");
    private static final Pattern PRICE_NUMBER = Pattern.compile("^[0-9]{1,6}(?:\\.[0-9]{1,2})?$");
    private static final Pattern SALES_OR_BADGE_ONLY = Pattern.compile(
            "^(?:[¥￥]?\\s*[0-9.,万萬千亿億kKwW+]+(?:元|人(?:已)?(?:付款|购买|購買|买过|買過|加购|看过)|件)?|"
            + "(?:已售|热销|销量|月销|全网热销|百亿补贴|官方立减|退货宝|先用后付|假一赔四|买贵必赔|包邮|包邮券|领券|立减|红包|回头客|新品|爆款|热卖|推荐|广告|淘宝直播|直播中|进店|旗舰店|官方旗舰店).{0,10})$");

    int width, height;
    boolean homeFeed;

    void inspect(AccessibilityNodeInfo n, Rect b, int depth) {
        if (depth == 0) {
            width = b.width();
            height = b.height();
        }
        String res = String.valueOf(n.getViewIdResourceName()).toLowerCase(Locale.ROOT);
        if (res.contains("homepage_root_layout") || res.contains("tb_main_fragment")
                || res.contains("recommend") || res.contains("guess")) {
            homeFeed = true;
        }
    }

    static String extractPrice(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = PRICE_INLINE.matcher(text);
        return m.find() ? m.group().replaceAll("\\s+", "") : null;
    }

    static boolean isTitleCandidate(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.length() < 6 || t.length() > 140) return false;
        if (SALES_OR_BADGE_ONLY.matcher(t).matches()) return false;
        if (BridgeRules.checkout(t) || BridgeRules.privateView(t)) return false;
        return BridgeRules.safeProductCard(t);
    }

    private boolean isCardBounds(Rect b) {
        if (width <= 0 || height <= 0 || b == null || b.isEmpty()) return false;
        int minW = width * 32 / 100;
        int maxW = width * 99 / 100;
        int minH = width * 16 / 100;
        int maxH = width * 135 / 100;
        if (b.width() < minW || b.width() > maxW || b.height() < minH || b.height() > maxH) return false;
        if (b.top < width / 8) return false;
        long area = (long) b.width() * b.height();
        long screenArea = Math.max(1L, (long) width * height);
        return area < screenArea * 45L / 100L;
    }

    private static boolean containsBox(List<Rect> list, Rect box) {
        for (Rect existing : list) {
            if (existing.contains(box.centerX(), box.centerY())) return true;
        }
        return false;
    }

    private static boolean containsRealPaymentAction(BridgeScreen s, Rect cardBox, int skipIndex) throws JSONException {
        Rect inner = new Rect();
        for (int j = 0; j < s.nodes.size(); j++) {
            if (j == skipIndex) continue;
            AccessibilityNodeInfo part = s.nodes.get(j);
            part.getBoundsInScreen(inner);
            if (!cardBox.contains(inner.centerX(), inner.centerY())
                    || inner.top < cardBox.top - 6 || inner.bottom > cardBox.bottom + 6) continue;
            String label = s.rows.getJSONObject(j).optString("label", "");
            String desc = part.getContentDescription() == null ? "" : part.getContentDescription().toString();
            if (part.isEditable() || part.isPassword()
                    || BridgeRules.checkout(label) || BridgeRules.checkout(desc)
                    || BridgeRules.privateView(label) || BridgeRules.privateView(desc)
                    || BridgeRules.hardPaymentAction(label) || BridgeRules.hardPaymentAction(desc)) {
                return true;
            }
        }
        return false;
    }

    private String findPriceInBox(BridgeScreen s, Rect cardBox) throws JSONException {
        Rect inner = new Rect();
        List<Rect> currencyMarks = new ArrayList<>();
        List<Rect> numBoxes = new ArrayList<>();
        List<String> numTexts = new ArrayList<>();
        for (int j = 0; j < s.nodes.size(); j++) {
            AccessibilityNodeInfo part = s.nodes.get(j);
            if (part.isEditable()) continue;
            part.getBoundsInScreen(inner);
            if (!cardBox.contains(inner.centerX(), inner.centerY())
                    || inner.top < cardBox.top - 6 || inner.bottom > cardBox.bottom + 6) continue;
            String text = s.rows.getJSONObject(j).optString("label", "").trim();
            if (text.isEmpty()) continue;
            String inline = extractPrice(text);
            if (inline != null) return inline;
            if ("¥".equals(text) || "￥".equals(text)) {
                currencyMarks.add(new Rect(inner));
            } else if (PRICE_NUMBER.matcher(text).matches()) {
                numBoxes.add(new Rect(inner));
                numTexts.add(text);
            }
        }
        // Taobao DinamicX often splits "¥" and "69.9" into adjacent TextViews.
        for (Rect mark : currencyMarks) {
            int bestIdx = -1;
            int bestDx = Integer.MAX_VALUE;
            for (int k = 0; k < numBoxes.size(); k++) {
                Rect nb = numBoxes.get(k);
                int dx = nb.left - mark.right;
                int dy = Math.abs(nb.centerY() - mark.centerY());
                if (dx >= -12 && dx <= Math.max(48, width / 18) && dy <= Math.max(48, Math.max(mark.height(), nb.height()))) {
                    if (dx < bestDx) {
                        bestDx = dx;
                        bestIdx = k;
                    }
                }
            }
            if (bestIdx >= 0) return "¥" + numTexts.get(bestIdx);
        }
        return null;
    }

    private String findTitleInBox(BridgeScreen s, Rect cardBox) throws JSONException {
        Rect inner = new Rect();
        String best = null;
        for (int j = 0; j < s.nodes.size(); j++) {
            AccessibilityNodeInfo part = s.nodes.get(j);
            if (part.isEditable() || part.isScrollable()) continue;
            part.getBoundsInScreen(inner);
            if (!cardBox.contains(inner.centerX(), inner.centerY())
                    || inner.top < cardBox.top - 6 || inner.bottom > cardBox.bottom + 6) continue;
            if (inner.width() < cardBox.width() * 35 / 100) continue;
            String text = s.rows.getJSONObject(j).optString("label", "").trim();
            if (!isTitleCandidate(text)) continue;
            if (best == null || text.length() > best.length()) best = text;
        }
        return best;
    }

    private void markProduct(BridgeScreen s, int idx, String price, String title) throws JSONException {
        JSONObject row = s.rows.getJSONObject(idx);
        String cleanTitle = title.replaceAll("\\s+", " ").trim();
        String snippet = cleanTitle.substring(0, Math.min(60, cleanTitle.length()));
        String current = row.optString("label", "").trim();
        String label = current.length() >= 8 && extractPrice(current) != null && BridgeRules.safeProductCard(current)
                ? current.substring(0, Math.min(100, current.length()))
                : "查看商品 " + price + " " + snippet;
        row.put("label", label).put("role", "product").put("click", true);
        row.remove("risk");
        row.remove("riskReason");
        s.anchors.set(idx, s.identity(idx, s.nodes.get(idx)));
    }

    private Rect findCardAncestorBox(AccessibilityNodeInfo child, Rect childBox) {
        AccessibilityNodeInfo parent = child.getParent();
        int hops = 0;
        Rect best = null;
        while (parent != null) {
            if (++hops > 12) {
                parent.recycle();
                break;
            }
            if (!parent.isVisibleToUser() || !parent.isEnabled() || parent.isPassword() || parent.isEditable()
                    || !BridgeRules.safeViewId(String.valueOf(parent.getViewIdResourceName()))) {
                parent.recycle();
                break;
            }
            if (parent.isScrollable()) {
                parent.recycle();
                break;
            }
            Rect pb = new Rect();
            parent.getBoundsInScreen(pb);
            if (pb.contains(childBox) && isCardBounds(pb)) {
                best = new Rect(pb);
                if (parent.isClickable()) {
                    parent.recycle();
                    return best;
                }
            }
            AccessibilityNodeInfo next = parent.getParent();
            parent.recycle();
            parent = next;
        }
        return best;
    }

    private int findMatchingContainerInScreen(BridgeScreen s, Rect cardBox) {
        Rect b = new Rect();
        int bestClickable = -1;
        int bestAny = -1;
        for (int i = 0; i < s.nodes.size(); i++) {
            AccessibilityNodeInfo n = s.nodes.get(i);
            if (!n.isEnabled() || n.isEditable() || n.isScrollable()) continue;
            n.getBoundsInScreen(b);
            if (Math.abs(b.left - cardBox.left) <= 8 && Math.abs(b.top - cardBox.top) <= 8
                    && Math.abs(b.right - cardBox.right) <= 8 && Math.abs(b.bottom - cardBox.bottom) <= 8) {
                if (n.isClickable()) bestClickable = i;
                else if (bestAny < 0) bestAny = i;
            }
        }
        return bestClickable >= 0 ? bestClickable : bestAny;
    }

    void decorate(BridgeScreen s) throws JSONException {
        if (width <= 0 || height <= 0 || s.checkout) return;
        List<Rect> coveredCards = new ArrayList<>();

        // Pass 0: Already-labelled single-node Taobao product items (combined title + price card).
        for (int i = 0; i < s.nodes.size(); i++) {
            JSONObject row = s.rows.getJSONObject(i);
            if ("product".equals(row.optString("role"))) {
                Rect b = new Rect();
                s.nodes.get(i).getBoundsInScreen(b);
                coveredCards.add(b);
                continue;
            }
            AccessibilityNodeInfo n = s.nodes.get(i);
            if (!n.isEnabled() || n.isEditable() || n.isScrollable() || row.optBoolean("shop")) continue;
            String text = row.optString("label", "").trim();
            String price = extractPrice(text);
            if (price == null || text.length() < 8) continue;
            if (!BridgeRules.safeProductCard(text)) continue;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.top < width / 8 || (height > 0 && b.bottom > height - height / 14)) continue;
            if (containsRealPaymentAction(s, b, i)) continue;
            if (n.isClickable() || BridgeScreen.ancestorClickable(n) || isCardBounds(b)) {
                markProduct(s, i, price, text);
                coveredCards.add(b);
            }
        }

        // Pass 1: Clickable card containers enclosing separate title + price child nodes.
        for (int i = 0; i < s.nodes.size(); i++) {
            AccessibilityNodeInfo n = s.nodes.get(i);
            JSONObject row = s.rows.getJSONObject(i);
            if (!n.isEnabled() || !n.isClickable() || n.isEditable() || n.isScrollable() || row.optBoolean("shop")) continue;
            if ("product".equals(row.optString("role"))) continue;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (!isCardBounds(b) || containsBox(coveredCards, b)) continue;
            if (!BridgeRules.safeViewId(String.valueOf(n.getViewIdResourceName()))) continue;
            if (containsRealPaymentAction(s, b, i)) continue;
            String title = findTitleInBox(s, b);
            String price = findPriceInBox(s, b);
            if (title != null && price != null) {
                markProduct(s, i, price, title);
                coveredCards.add(b);
            }
        }

        // Pass 2: DinamicX / waterfall cards whose container is not marked clickable or was not collected.
        for (int j = 0; j < s.nodes.size(); j++) {
            AccessibilityNodeInfo part = s.nodes.get(j);
            JSONObject row = s.rows.getJSONObject(j);
            if (!part.isEnabled() || part.isEditable() || part.isScrollable() || row.optBoolean("shop")) continue;
            if ("product".equals(row.optString("role"))) continue;
            Rect jb = new Rect();
            part.getBoundsInScreen(jb);
            if (jb.top < width / 8 || (height > 0 && jb.bottom > height - height / 14)) continue;
            if (containsBox(coveredCards, jb)) continue;
            String text = row.optString("label", "").trim();
            if (!isTitleCandidate(text)) continue;
            Rect cardBox = findCardAncestorBox(part, jb);
            if (cardBox == null || containsBox(coveredCards, cardBox)) continue;
            if (containsRealPaymentAction(s, cardBox, -1)) continue;
            String price = findPriceInBox(s, cardBox);
            if (price == null) continue;
            int containerIdx = findMatchingContainerInScreen(s, cardBox);
            if (containerIdx >= 0) {
                markProduct(s, containerIdx, price, text);
            } else {
                markProduct(s, j, price, text);
            }
            coveredCards.add(cardBox);
        }

        int cards = 0;
        for (int i = 0; i < s.rows.length(); i++) {
            if ("product".equals(s.rows.getJSONObject(i).optString("role"))) cards++;
        }
        android.util.Log.d("PhoneMCP", "taobao homeFeed=" + homeFeed + " cards=" + cards);
    }
}
