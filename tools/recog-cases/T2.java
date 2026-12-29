import com.takegai.fastcode.code.CodeMeta;

public class T2 {
    static void check(String desc, String text, String code, String expect) {
        String got = CodeMeta.courier(text, code);
        System.out.println((got.equals(expect) ? "PASS" : "FAIL") + " " + desc
                + " -> [" + got + "] expect [" + expect + "]");
    }
    public static void main(String[] args) {
        // 公司名在码前面（【中通快递】开头短信）
        check("前缀品牌", "【中通快递】您的取件码3-3-1111已到菜鸟驿站", "3-3-1111", "中通");
        // 紧挨两家
        check("紧挨两家", "取件码 6-6-3333 圆通顺丰驿站", "6-6-3333", "顺丰");
        // 纯驿站
        check("纯驿站", "取件码 8-8-1234 已存放至菜鸟驿站", "8-8-1234", "菜鸟");
        // EMS ascii
        check("EMS", "Your EMS parcel 9-9-5555 ready", "9-9-5555", "EMS");
        // 一行多码两家
        check("一行多码1", "中通 3-3-7777 圆通 4-4-8888", "4-4-8888", "圆通");
        check("一行多码2", "中通 3-3-7777 圆通 4-4-8888", "3-3-7777", "中通");
        // 复合地名不误伤
        check("无品牌", "取件码 2-2-9999 请凭码领取", "2-2-9999", "");
    }
}
