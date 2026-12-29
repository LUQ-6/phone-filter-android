package com.luq.phonefilter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 端侧推理 + 规则引擎：与网页版 web/model.js、web/index.html 的逻辑保持一致。
 * 纯 Java，无 Android 依赖，便于在 JVM 单元测试里直接验证。
 */
public final class FilterEngine {

    public static final String KIND_STRONG = "strong";
    public static final String KIND_WHITE = "white";
    public static final String KIND_FOLD = "fold";
    public static final String KIND_INFO = "info";

    public static final String ACT_BLOCK = "拦截";
    public static final String ACT_FOLD = "折叠";
    public static final String ACT_PASS = "放行";

    private static final Map<String, Integer> KIND_ORDER = new HashMap<>();
    static {
        KIND_ORDER.put(KIND_STRONG, 0);
        KIND_ORDER.put(KIND_WHITE, 1);
        KIND_ORDER.put(KIND_FOLD, 2);
        KIND_ORDER.put(KIND_INFO, 3);
    }

    // ------------------------------------------------------------------ 数据类
    public static final class Profile {
        public String mode = "standard";          // standard / study / strict
        public float threshold = 0.5f;
        public boolean blockFold = false;
        public boolean blockEnt = false;
        public List<String> customBlock = new ArrayList<>();
        public List<String> customPass = new ArrayList<>();
        public List<String> blockApps = new ArrayList<>();

        public Profile copy() {
            Profile p = new Profile();
            p.mode = mode;
            p.threshold = threshold;
            p.blockFold = blockFold;
            p.blockEnt = blockEnt;
            p.customBlock = new ArrayList<>(customBlock);
            p.customPass = new ArrayList<>(customPass);
            p.blockApps = new ArrayList<>(blockApps);
            return p;
        }
    }

    public static final class Rule {
        public final String kind;
        public final String name;
        public String evidence;
        public final String sub;
        public final String label;

        Rule(String kind, String name, String evidence, String sub, String label) {
            this.kind = kind;
            this.name = name;
            this.evidence = evidence == null ? "" : evidence;
            this.sub = sub;
            this.label = label;
        }
    }

    public static final class Decision {
        public double p;
        public String base;
        public String action;
        public String reason;
        public List<Rule> rules = new ArrayList<>();
        public boolean strongPresent;
        public boolean whitePresent;
        public boolean foldPresent;
    }

    public static final class Model {
        final Map<String, Integer> vocab;
        final float[] idf;
        final byte[] w;          // int8，有符号
        final float wScale;
        final float bias;

        Model(Map<String, Integer> vocab, float[] idf, byte[] w, float wScale, float bias) {
            this.vocab = vocab;
            this.idf = idf;
            this.w = w;
            this.wScale = wScale;
            this.bias = bias;
        }
    }

    private static final class RawRule {
        final String kind, name, evidence, sub, label;

        RawRule(String kind, String name, String evidence, String sub, String label) {
            this.kind = kind;
            this.name = name;
            this.evidence = evidence;
            this.sub = sub;
            this.label = label;
        }
    }

    // ------------------------------------------------------------------ 模型
    private final Model model;

    public FilterEngine(Model model) {
        this.model = model;
    }

    public static Model loadModel(InputStream vocabIn, InputStream idfIn, InputStream wIn, InputStream metaIn) throws IOException {
        byte[] vb = readAll(vocabIn);
        String vs = new String(vb, StandardCharsets.UTF_8);
        if (vs.endsWith("\n")) vs = vs.substring(0, vs.length() - 1);
        String[] words = vs.split("\n", -1);
        Map<String, Integer> vocab = new HashMap<>(words.length * 2 + 16);
        for (int i = 0; i < words.length; i++) vocab.put(words[i], i);

        byte[] ib = readAll(idfIn);
        ByteBuffer bb = ByteBuffer.wrap(ib).order(ByteOrder.LITTLE_ENDIAN);
        float[] idf = new float[ib.length / 4];
        for (int i = 0; i < idf.length; i++) idf[i] = bb.getFloat();

        byte[] w = readAll(wIn);
        String meta = new String(readAll(metaIn), StandardCharsets.UTF_8).trim();
        String[] ml = meta.split("\\s+");
        if (ml.length < 2) throw new IOException("bad meta.txt");
        float wScale = Float.parseFloat(ml[0]);
        float bias = Float.parseFloat(ml[1]);
        if (words.length != idf.length || words.length != w.length) {
            throw new IOException("model asset size mismatch: vocab=" + words.length + " idf=" + idf.length + " w=" + w.length);
        }
        return new Model(vocab, idf, w, wScale, bias);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    public int vocabularySize() {
        return model.vocab.size();
    }

    // ------------------------------------------------------------------ 归一化 + 模型推理
    // 重要：Android 的 java.util.regex 由 ICU 实现，不支持 JVM 专有的 Pattern.UNICODE_CHARACTER_CLASS 等标志
    // （会抛 IllegalArgumentException → ExceptionInInitializerError）。因此：
    //   1) 归一化不用正则，改为普通字符循环；
    //   2) 规则用的 Pattern 全部改为实例字段（在 FilterEngine 构造时编译，失败可被 FilterService 捕获并提示）。

    private static boolean isJsSpace(char c) {
        return Character.isWhitespace(c) || c == '\u00A0' || c == '\u1680' || c == '\u2028' || c == '\u2029'
                || c == '\u202F' || c == '\u205F' || c == '\u3000';
    }

    /**
     * 与 web/model.js 的 normalize 对应：NFKC → 去零宽/控制字符 → 空白压缩 → 小写。
     * 用普通字符循环实现，避免依赖 Android ICU 对正则标志/转义的支持差异。
     */
    public static String normalize(String s) {
        if (s == null) s = "";
        s = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(s.length());
        boolean pendingSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u200b' || c == '\u200e' || c == '\ufeff') continue;
            if ((c >= '\u0000' && c <= '\u0008') || c == '\u000b' || c == '\u000c'
                    || (c >= '\u000e' && c <= '\u001f') || c == '\u007f') continue;
            if (c == '\n' || c == '\t' || isJsSpace(c)) {
                if (sb.length() > 0) pendingSpace = true;
                continue;
            }
            if (pendingSpace) {
                sb.append(' ');
                pendingSpace = false;
            }
            sb.append(c);
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    /** 与 web/model.js predict 保持一致：字符 1~3-gram、次线性 TF×IDF、L2、int8 点积、sigmoid。 */
    public double predictP(String text) {
        String s = normalize(text);
        int[] cps = s.codePoints().toArray();
        Map<Integer, Integer> counts = new HashMap<>();
        for (int n = 1; n <= 3; n++) {
            for (int k = 0; k + n <= cps.length; k++) {
                String g = new String(cps, k, n);
                Integer j = model.vocab.get(g);
                if (j != null) counts.merge(j, 1, Integer::sum);
            }
        }
        int size = counts.size();
        int[] idx = new int[size];
        double[] val = new double[size];
        double norm2 = 0.0;
        int c = 0;
        for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
            int j = e.getKey();
            double v = (1.0 + Math.log(e.getValue())) * model.idf[j];
            idx[c] = j;
            val[c] = v;
            norm2 += v * v;
            c++;
        }
        norm2 = norm2 > 0 ? Math.sqrt(norm2) : 1.0;
        double score = model.bias;
        for (int i = 0; i < c; i++) {
            score += (double) model.w[idx[i]] * model.wScale * val[i] / norm2;
        }
        double z = Math.max(-40.0, Math.min(40.0, score));
        return 1.0 / (1.0 + Math.exp(-z));
    }

    // ------------------------------------------------------------------ 规则
    private final Pattern P_CODE = Pattern.compile("验证码|校验码|动态码");
    private final Pattern P_4_8 = Pattern.compile("\\d{4,8}");
    private final Pattern P_BANK_FULL = Pattern.compile("【(招商银行|工商银行|建设银行|中国银行|农业银行|交通银行|邮储银行|民生银行|浦发银行|中信银行|平安银行|兴业银行|光大银行|广发银行)】");
    private final Pattern P_BANK_TAIL = Pattern.compile("尾号\\s?\\d{4}");
    private final Pattern P_BANK_WORDS = Pattern.compile("消费|入账|余额|转账|支出|收入|到账");
    private final Pattern P_PARCEL_FULL = Pattern.compile("【(菜鸟驿站|顺丰速运|京东物流|中通快递|圆通速递|韵达快递|申通快递|中国邮政|邮政EMS|EMS)】");
    private final Pattern P_PARCEL_WORDS = Pattern.compile("取件码|包裹|快递|签收|派送|驿站|柜");
    private final Pattern P_SCHOOL_FULL = Pattern.compile("【(教务系统|学习通|学校|教务处|班主任|辅导员|学院|图书馆)】");
    private final Pattern P_SCHOOL_KW = Pattern.compile("老师|补课|选课|作业|教务|教学楼|考试|课程");
    private final Pattern P_SCHOOL_COND = Pattern.compile("明早|明天|截止|上课|提交|发布");
    private final Pattern P_TAKEOUT_KW = Pattern.compile("美团外卖|饿了么|骑手|外卖");
    private final Pattern P_TAKEOUT_COND = Pattern.compile("送达|取餐|订单|评价|配送|预计");

    private final Pattern P_URL = Pattern.compile("(https?://|www\\.[a-z0-9-]+\\.(?:com|cn|net|top|xyz|info)\\b|bit\\.ly|t\\.cn|dwz\\.cn|suo\\.im|s\\.click)", Pattern.CASE_INSENSITIVE);
    private final Pattern P_URL_EV = Pattern.compile("(https?://[^\\s，。；]+|www\\.[a-z0-9-]+\\.(?:com|cn|net|top|xyz|info)|bit\\.ly|t\\.cn|dwz\\.cn|suo\\.im|s\\.click)", Pattern.CASE_INSENSITIVE);
    private final Pattern P_FUND = Pattern.compile("安全账户|涉嫌洗钱|资金转入|账户.{0,8}冻结|冻结.{0,8}账户");
    private final Pattern P_PHISH = Pattern.compile("重新激活|医保卡.{0,8}停用|重新填写|地址异常|账户异常|点击链接|点击网址|扫码.{0,6}领取");
    private final Pattern P_GAMBLE = Pattern.compile("单双|真人荷官|博彩|彩金|下注|赌场|六合彩|棋牌|注册即送");
    private final Pattern P_PARTTIME = Pattern.compile("刷单|返佣|日结|兼职|日赚|在家.{0,6}赚|零成本|高回报|稳赚|刷信誉");
    private final Pattern P_CONTACT = Pattern.compile("加微信|加薇|加V|加微|扣扣|QQ群|滴滴我|看主页|卫星|wx[0-9a-z]{3,}|微信\\s?[a-z0-9]{4,}", Pattern.CASE_INSENSITIVE);
    private final Pattern P_ILLEGAL = Pattern.compile("代开发票|办证|洗钱|发票");

    private final Pattern P_MKT = Pattern.compile("优惠券|满\\s?\\d+\\s?减|秒杀|限时|无门槛|领券|抢购|半价|预售|专属优惠|仅限今日|0\\s?元领取|折扣|特惠");
    private final Pattern P_CONTENT = Pattern.compile("你关注的|你收藏|歌单更新|新回答|已上线|推荐给你|新歌");

    private final Pattern P_INFO_PHONE = Pattern.compile("拨打|回拨|致电|联系电话|客服电话|骑手电话");
    private final Pattern P_LONGNUM = Pattern.compile("(?:\\d\\s?){7,}");
    private final Pattern P_ACCOUNT = Pattern.compile("账号|账户|卡号|尾号\\s?\\d{4}|余额|金额");

    private final Pattern P_STUDY = Pattern.compile("学习通|教务|选课|作业|考试|成绩|课程|论文|答辩|图书馆|四六级|考研|讲座|网课|MOOC|老师|辅导员|班主任|补课|上课|教学楼|学院|学校|实验报告|学分|保研|实习|校招|宣讲会");
    private final Pattern P_STUDY_APP = Pattern.compile("学习通|教务|学校|超星|知网|中国大学MOOC|考研|图书馆");
    private final Pattern P_ENT = Pattern.compile("抖音|快手|微博热搜|热搜|开黑|游戏|直播|追剧|综艺|八卦|短视频|王者|和平精英|原神|英雄联盟|吃鸡|电影|电视剧|动漫|演唱会|小说|恋爱|交友|相亲|剧本杀|密室");
    private final Pattern P_ENT_APP = Pattern.compile("抖音|快手|微博|王者荣耀|和平精英|原神|爱奇艺|腾讯视频|优酷|哔哩哔哩|bilibili|芒果TV|网易云音乐|豆瓣|游戏");

    private static String firstMatch(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group() : null;
    }

    private static boolean has(Pattern p, String text) {
        return p.matcher(text).find();
    }

    private static String snippet(String s, int n) {
        if (s == null) s = "";
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    private static RawRule white(String name, String evidence) {
        return new RawRule(KIND_WHITE, name, evidence, null, null);
    }

    private static RawRule strong(String name, String evidence) {
        return new RawRule(KIND_STRONG, name, evidence, null, null);
    }

    private static RawRule fold(String name, String evidence, String sub) {
        return new RawRule(KIND_FOLD, name, evidence, sub, null);
    }

    private static RawRule info(String name, String evidence) {
        return new RawRule(KIND_INFO, name, evidence, null, null);
    }

    /** 与 web/index.html 的 detectRules 对应；返回按 strong→white→fold→info 排序、去重后的规则列表。 */
    public List<Rule> detectRules(String text, String app, String sender, String mode, Profile prof) {
        String t = text == null ? "" : text;
        String appName = app == null ? "" : app;
        String senderName = sender == null ? "" : sender;
        if (mode == null) mode = "standard";
        if (prof == null) prof = new Profile();
        List<RawRule> raw = new ArrayList<>();
        String ev;
        Matcher m;

        // 5 类白名单
        if (has(P_CODE, t) && has(P_4_8, t)) raw.add(white("验证码白名单", firstMatch(P_CODE, t)));
        m = P_BANK_FULL.matcher(t);
        if (m.find()) {
            raw.add(white("银行通知白名单", m.group(1)));
        } else if (has(P_BANK_TAIL, t) && has(P_BANK_WORDS, t)) {
            raw.add(white("银行通知白名单", firstMatch(P_BANK_TAIL, t)));
        }
        m = P_PARCEL_FULL.matcher(t);
        if (m.find() && has(P_PARCEL_WORDS, t)) raw.add(white("快递物流白名单", m.group(1)));
        m = P_SCHOOL_FULL.matcher(t);
        if (m.find()) {
            raw.add(white("学校教务白名单", m.group(1)));
        } else if (has(P_SCHOOL_KW, t) && has(P_SCHOOL_COND, t)) {
            raw.add(white("学校教务白名单", firstMatch(P_SCHOOL_KW, t)));
        }
        if (has(P_TAKEOUT_KW, t) && has(P_TAKEOUT_COND, t)) {
            raw.add(white("外卖生活白名单", firstMatch(P_TAKEOUT_KW, t)));
        }

        // 强风险规则
        if (has(P_URL, t)) raw.add(strong("可疑链接/短链", firstMatch(P_URL_EV, t)));
        if (has(P_FUND, t)) raw.add(strong("诈骗资金话术", firstMatch(P_FUND, t)));
        if (has(P_PHISH, t)) raw.add(strong("钓鱼诱导话术", firstMatch(P_PHISH, t)));
        if (has(P_GAMBLE, t)) raw.add(strong("赌博博彩", firstMatch(P_GAMBLE, t)));
        if (has(P_PARTTIME, t)) raw.add(strong("刷单兼职", firstMatch(P_PARTTIME, t)));
        if (has(P_CONTACT, t)) raw.add(strong("私域引流", firstMatch(P_CONTACT, t)));
        if (has(P_ILLEGAL, t)) raw.add(strong("违法服务", firstMatch(P_ILLEGAL, t)));

        // 低优先级：折叠
        if (has(P_MKT, t)) raw.add(fold("营销推广词", firstMatch(P_MKT, t), "mkt"));
        if (has(P_CONTENT, t)) raw.add(fold("内容推送", firstMatch(P_CONTENT, t), "mkt"));

        // 提示类
        if (has(P_INFO_PHONE, t)) raw.add(info("电话回拨请求", firstMatch(P_INFO_PHONE, t)));
        if (has(P_LONGNUM, t)) raw.add(info("长数字串/账号", snippet(firstMatch(P_LONGNUM, t), 20)));
        if (has(P_ACCOUNT, t)) raw.add(info("账户/金额信息", firstMatch(P_ACCOUNT, t)));
        int unusual = 0;
        StringBuilder unusualBuf = new StringBuilder();
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            boolean ok = cp <= 0x7F || (cp >= 0x4e00 && cp <= 0x9fff) || (cp >= 0x3000 && cp <= 0x303f) || (cp >= 0xff00 && cp <= 0xffef);
            if (!ok) {
                unusual++;
                if (unusualBuf.codePointCount(0, unusualBuf.length()) < 4) unusualBuf.appendCodePoint(cp);
            }
        }
        if (unusual >= 2 || (unusual >= 1 && (double) unusual / Math.max(1, t.length()) > 0.05)) {
            raw.add(info("乱码/特殊符号", unusualBuf.toString()));
        }

        // 个性化屏蔽方案
        for (String w : prof.customBlock) {
            if (w != null && !w.isEmpty() && t.contains(w)) raw.add(new RawRule(KIND_STRONG, "个性化屏蔽词", w, null, "屏蔽"));
        }
        for (String w : prof.customPass) {
            if (w != null && !w.isEmpty() && t.contains(w)) raw.add(new RawRule(KIND_WHITE, "个性化放行词", w, null, "放行"));
        }
        for (String kw : prof.blockApps) {
            if (kw != null && !kw.isEmpty() && (appName.contains(kw) || senderName.contains(kw) || t.contains(kw))) {
                raw.add(new RawRule(KIND_STRONG, "个性化屏蔽 App / 发送者", kw, null, "屏蔽"));
            }
        }

        // 学习模式：学业消息优先、娱乐内容静默
        if ("study".equals(mode)) {
            ev = firstMatch(P_STUDY, t);
            if (ev == null) ev = firstMatch(P_STUDY_APP, appName + " " + senderName);
            if (ev != null) raw.add(new RawRule(KIND_WHITE, "学习模式 · 学业消息优先", ev, null, "学习"));
        }
        if ("study".equals(mode) || "strict".equals(mode)) {
            ev = firstMatch(P_ENT, t);
            if (ev == null) ev = firstMatch(P_ENT_APP, appName + " " + senderName);
            if (ev != null) {
                raw.add(new RawRule(KIND_FOLD, ("study".equals(mode) ? "学习模式" : "严格模式") + " · 娱乐内容", ev, "ent", "娱乐"));
            }
        }

        // 去重（同名只保留第一条）
        List<RawRule> dedup = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (RawRule r : raw) {
            String key = r.kind + "|" + r.name;
            if (seen.add(key)) dedup.add(r);
        }
        Collections.sort(dedup, new Comparator<RawRule>() {
            @Override
            public int compare(RawRule a, RawRule b) {
                return Integer.compare(KIND_ORDER.get(a.kind), KIND_ORDER.get(b.kind));
            }
        });
        List<Rule> out = new ArrayList<>(dedup.size());
        for (RawRule r : dedup) {
            String evd = snippet(r.evidence == null ? "" : r.evidence, 24);
            if (evd.isEmpty()) evd = "—";
            out.add(new Rule(r.kind, r.name, evd, r.sub, r.label));
        }
        return out;
    }

    private static String fmtPct(double p) {
        return String.format(Locale.ROOT, "%.1f%%", p * 100.0);
    }

    private static String fmt2(double x) {
        return String.format(Locale.ROOT, "%.2f", x);
    }

    private static String joinNames(List<RawRule> list) {
        StringBuilder sb = new StringBuilder();
        for (RawRule r : list) {
            if (sb.length() > 0) sb.append("、");
            sb.append(r.name);
        }
        return sb.toString();
    }

    /** 与 web/index.html 的 decide 对应：规则优先于概率；学习/严格/个性化可改变折叠为拦截。 */
    public Decision decide(String text, String app, String sender, Profile prof) {
        if (prof == null) prof = new Profile();
        double p = predictP(text);
        double t = prof.threshold <= 0 ? 0.5 : prof.threshold;
        String mode = prof.mode == null ? "standard" : prof.mode;
        String base = p >= t ? ACT_BLOCK : (p >= t * 0.65 ? ACT_FOLD : ACT_PASS);
        List<Rule> rules = detectRules(text, app, sender, mode, prof);
        List<Rule> strong = new ArrayList<>();
        List<Rule> white = new ArrayList<>();
        List<Rule> folds = new ArrayList<>();
        boolean foldEnt = false, foldMkt = false;
        for (Rule r : rules) {
            if (KIND_STRONG.equals(r.kind)) strong.add(r);
            else if (KIND_WHITE.equals(r.kind)) white.add(r);
            else if (KIND_FOLD.equals(r.kind)) {
                folds.add(r);
                if ("ent".equals(r.sub)) foldEnt = true; else foldMkt = true;
            }
        }
        Decision d = new Decision();
        d.p = p;
        d.base = base;
        d.rules = rules;
        d.strongPresent = !strong.isEmpty();
        d.whitePresent = !white.isEmpty();
        d.foldPresent = !folds.isEmpty();
        String action = base;
        String reason;
        if (!strong.isEmpty()) {
            action = ACT_BLOCK;
            reason = "风险规则「" + strong.get(0).name + "」触发，强制拦截（规则优先于概率）";
        } else if (!white.isEmpty()) {
            action = ACT_PASS;
            reason = "白名单「" + white.get(0).name + "」命中，强制放行（规则优先于概率）";
        } else if (!folds.isEmpty()) {
            boolean blockFold = "strict".equals(mode) || (foldEnt && prof.blockEnt) || (foldMkt && prof.blockFold);
            if (blockFold) {
                action = ACT_BLOCK;
                String prefix = "strict".equals(mode) ? "严格模式：" : "个性化方案：";
                reason = prefix + "命中「" + folds.get(0).name + "」，直接拦截（规则优先于概率）";
            } else {
                action = ACT_FOLD;
                reason = "命中「" + folds.get(0).name + "」，按低优先级推送折叠处理";
            }
        } else if (ACT_BLOCK.equals(base)) {
            reason = "模型概率 " + fmtPct(p) + " ≥ 阈值 " + fmt2(t) + "，判定为垃圾消息";
        } else if (ACT_FOLD.equals(base)) {
            if ("strict".equals(mode)) {
                action = ACT_BLOCK;
                reason = "严格模式：模型概率 " + fmtPct(p) + " 位于折叠区间，严格模式下一律拦截";
            } else {
                reason = "模型概率 " + fmtPct(p) + " 位于折叠区间（≥ " + fmt2(t * 0.65) + "，未达拦截阈值）";
            }
        } else {
            reason = "模型概率 " + fmtPct(p) + " 低于折叠阈值 " + fmt2(t * 0.65) + "，正常放行";
        }
        d.action = action;
        d.reason = reason;
        return d;
    }
}
