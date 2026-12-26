package com.operit.phonemcp;

import java.util.regex.Pattern;

final class ResumePolicy {
    static final String APP="com.google.android.apps.bard",ASSIST="com.google.android.googlequicksearchbox";
    static boolean host(String p){return APP.equals(p)||ASSIST.equals(p);}
    static final Pattern LIMIT=Pattern.compile("(?is)(工具.{0,16}(调用上限|次数上限|次数已用完|调用次数已达|数量上限)|已达.{0,12}工具调用|tool (call |use )?limit|maximum number of tool calls)");
    static boolean trigger(String text){
        return !text.contains("[[DONE]]") && (text.trim().endsWith("[[CONTINUE]]") || LIMIT.matcher(text).find());
    }
    static boolean ready(boolean active,boolean busy,boolean same,boolean generating,boolean empty,int sent,int max){
        return active && !busy && same && !generating && empty && (max==0 || sent<max);
    }
}
