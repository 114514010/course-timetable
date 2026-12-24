import org.json.JSONArray;
import org.json.JSONObject;
import org.wyx.kcb.Kcb;
import org.wyx.kcb.Schedule;
import org.wyx.kcb.Store;

/**
 * .kcb 读写的往返与安全边界测试（纯 Java，不需要 Android）。
 * 跑法见同目录 README。
 */
public class KcbTest {

    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  PASS  " + name);
        } else {
            fail++;
            System.out.println("  FAIL  " + name + "   " + (detail == null ? "" : detail));
        }
    }

    public static void main(String[] a) {
        System.out.println("== .kcb 往返与边界 ==");

        // 1) 正常往返
        JSONObject st = Store.defaultState();
        JSONArray periods = st.getJSONArray("periods");
        JSONObject per = periods.optJSONObject(1);
        String pid = per == null ? "p1" : per.optString("id");
        String sid = st.getJSONArray("subjects").optJSONObject(0).optString("id");
        Schedule sch = new Schedule(st);
        sch.setCell(1, 0, pid, sid, "08:10", "08:55", true, 5, "带练习册");

        String file = Kcb.build(st);
        Kcb.Result r = Kcb.parse(file);
        check("导出再导入应成功", r.ok, r.msg);

        if (r.ok) {
            Schedule s2 = new Schedule(r.data);
            JSONObject cell = s2.cellAt(1, 0, pid);
            check("格子内容应还原", cell != null && sid.equals(cell.optString("s")),
                    cell == null ? "cell=null" : cell.toString());
            check("备注应还原", cell != null && "带练习册".equals(cell.optString("note")),
                    cell == null ? "" : cell.optString("note"));
        }

        // 2) 缺校验值：v2 必须拒绝
        String noSum = file.replaceFirst("checksum=[0-9a-f]+\\n", "");
        Kcb.Result r2 = Kcb.parse(noSum);
        check("v2 缺校验值应拒绝", !r2.ok, r2.msg);

        // 3) 正文被改一个字符：必须拒绝
        int bodyAt = file.lastIndexOf('}');
        String tampered = file.substring(0, bodyAt) + " " + file.substring(bodyAt);
        Kcb.Result r3 = Kcb.parse(tampered);
        check("正文改动应被校验值拦住", !r3.ok, r3.msg);

        // 4) v1 老文件没校验值：放行（兼容），但要能迁移
        String v1 = file.replace("version=2", "version=1").replaceFirst("checksum=[0-9a-f]+\\n", "");
        Kcb.Result r4 = Kcb.parse(v1);
        check("v1 无校验值应放行（老文件兼容）", r4.ok, r4.msg);

        // 5) 结构上限：节次超过 64 条应拒绝
        try {
            JSONObject big = new JSONObject(st.toString());
            JSONArray ps = big.getJSONArray("periods");
            while (ps.length() < 70) {
                JSONObject o = new JSONObject();
                o.put("id", "x" + ps.length());
                o.put("name", "第" + ps.length() + "节");
                o.put("start", "08:00");
                o.put("end", "08:45");
                o.put("kind", "lesson");
                ps.put(o);
            }
            Kcb.Result r5 = Kcb.parse(Kcb.build(big));
            check("节次 70 条应被结构上限拒绝", !r5.ok, r5.msg);
        } catch (Exception e) {
            check("节次 70 条应被结构上限拒绝", false, e.toString());
        }

        // 6) 不是 .kcb 的文件
        Kcb.Result r6 = Kcb.parse("随便一个文本文件");
        check("非 .kcb 应拒绝", !r6.ok, r6.msg);

        // 7) 损坏的 JSON 正文（校验值是对的，但结构坏了）
        String badJson = "KCB\nversion=2\nchecksum=deadbeef\n---\n{不是JSON}\n";
        Kcb.Result r7 = Kcb.parse(badJson);
        check("正文不是 JSON 应拒绝且不崩", !r7.ok, r7.msg);

        // 8) 识别词归一化：标准科目映射；救不回的残缺词返回空，不沉淀进候选列表
        check("「外语」归一成英语", "英语".equals(Store.normalizeSubject("外语")), Store.normalizeSubject("外语"));
        check("「外」归一成英语", "英语".equals(Store.normalizeSubject("外")), Store.normalizeSubject("外"));
        check("「物」归一成物理", "物理".equals(Store.normalizeSubject("物")), Store.normalizeSubject("物"));
        check("「语」归一成语文", "语文".equals(Store.normalizeSubject("语")), Store.normalizeSubject("语"));
        check("「体育育与健」归一成体育", "体育".equals(Store.normalizeSubject("体育育与健")), Store.normalizeSubject("体育育与健"));
        check("「道德与法治」归一道法", "道法".equals(Store.normalizeSubject("道德与法治")), Store.normalizeSubject("道德与法治"));
        check("「德与法治」归一道法", "道法".equals(Store.normalizeSubject("德与法治")), Store.normalizeSubject("德与法治"));
        check("「生物学」归一成生物", "生物".equals(Store.normalizeSubject("生物学")), Store.normalizeSubject("生物学"));
        check("「体与康」残缺归一成体育", "体育".equals(Store.normalizeSubject("体与康")), Store.normalizeSubject("体与康"));
        check("「外一」救不回应为空", "".equals(Store.normalizeSubject("外一")), Store.normalizeSubject("外一"));

        System.out.println("\n结果：" + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
