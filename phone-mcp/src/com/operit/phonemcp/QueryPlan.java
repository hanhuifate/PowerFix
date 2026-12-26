package com.operit.phonemcp;

import org.json.*;

/** Choose a single safe native control. Never submit OCR or ambiguous matches. */
final class QueryPlan {
    static boolean performed(JSONObject result) {
        return result!=null && !result.has("error") && !result.has("manual")
                && result.optBoolean("performed",false);
    }

    static int unique(JSONObject page,String kind) throws JSONException {
        JSONArray rows=page.optJSONArray("nodes");
        if (rows==null || !"native".equals(page.optString("source"))) return -1;
        int id=-1;
        for (int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            boolean clickable=row.optBoolean("click") && !row.optBoolean("shop");
            boolean match;
            switch (kind) {
                case "field": match=row.optBoolean("search"); break;
                case "entry": match=clickable && "search_entry".equals(row.optString("role")); break;
                case "button": match=clickable && !row.has("role")
                        && row.optString("label").trim().matches("(?i)(搜索|查找|Search|搜尋)( *按钮| *按鈕| +button)?"); break;
                default: throw new IllegalArgumentException();
            }
            if (match) {
                if (id!=-1) return -2;
                id=row.getInt("id");
            }
        }
        return id;
    }
    private QueryPlan() {}
}
