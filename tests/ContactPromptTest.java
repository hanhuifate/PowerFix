package com.operit.powerfix;
import java.util.ArrayList;

public class ContactPromptTest {
    public static void main(String[] args) {
        ContactPrompt data = new ContactPrompt();
        data.add(null, "123");
        data.add(" ", "123");
        data.add("invalid", "123;text");
        data.add("Test\n\"A\"", "+1 (202) 555-0111");
        data.add("Test \"A\"", "+12025550111");
        if (data.names.size()!=1 || ContactPrompt.batches(0)!=0) throw new AssertionError();
        ArrayList<Integer> selected = new ArrayList<>();
        selected.add(0);
        data.add("未选择", "123456");
        for (int i=0; i<25; i++) {
            data.add("测试"+i, "55500"+i);
            selected.add(i+2);
        }
        String one=data.render(selected,0), two=data.render(selected,1);
        if (!one.contains("Test \\\"A\\\"") || !one.contains("+12025550111")
                || one.contains("未选择") || one.contains("测试24") || !two.contains("测试24")
                || two.contains("测试23") || ContactPrompt.batches(selected.size())!=2) throw new AssertionError();
        System.out.println("ContactPrompt: filters, escaping, dedup, selection, pagination OK");
    }
}
