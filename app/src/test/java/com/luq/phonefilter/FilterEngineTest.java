package com.luq.phonefilter;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** 端侧引擎自测：概率与网页端一致 + 规则/模式/个性化决策。 */
public class FilterEngineTest {

    private static FilterEngine engine;

    private static final String[] TEXTS = {
            "【京东】验证码 738291，您正在登录京东账号，5 分钟内有效，请勿泄露给他人。",
            "专业代开各类发票，点数低，长期有效，联系扣扣 2096209202。",
            "【淘宝】双 12 预售开启！全场满 300 减 50，点击领取专属优惠券。",
            "明早 8 点在教学楼 A203 补课，记得带教材。",
            "热搜：明星片场路透曝光，点击查看详情。",
            "你关注的博主「阿泽学长」更新了新视频：大学宿舍搞笑日常，点击查看。",
            "好友「小李」邀请你开黑，点击加入房间。",
            "【教务处】期末考试安排已发布，请登录教务系统查看各科考试时间与考场。",
            "【图书馆】您预约的 A203 自习座位已保留至 21:30，请按时签到。",
            "【招商银行】您尾号 6688 的储蓄卡 12 月 3 日 14:26 消费人民币 42.50 元，余额 8231.07 元。",
            "【兼职】在家刷单日结 300 元，加微信 yyy666 领取任务，无需押金。",
            "0 元领取考研名师公开课，加微信 13812345678 咨询。",
            "限时秒杀！奶茶第二杯半价，点击抢购。",
            "回家路线拥堵，预计通行时间增加 15 分钟，建议绕行。",
            "【顺丰】您的快递因地址异常被退回，请点击 http://sf-express-ck.com 重新填写地址。"
    };
    private static final double[] EXPECTED_P = {
            0.706006, 0.984404, 0.704972, 0.367137, 0.876165,
            0.313279, 0.424225, 0.725695, 0.510892, 0.866453,
            0.992990, 0.941038, 0.697631, 0.350537, 0.835895
    };

    @BeforeClass
    public static void setUp() throws Exception {
        String[] candidates = {"src/main/assets/model", "app/src/main/assets/model", "../app/src/main/assets/model"};
        File dir = null;
        for (String c : candidates) {
            File f = new File(c);
            if (new File(f, "vocab.txt").exists()) {
                dir = f;
                break;
            }
        }
        assertNotNull("model assets not found (cwd=" + new File(".").getAbsolutePath() + ")", dir);
        FilterEngine.Model m = FilterEngine.loadModel(
                new FileInputStream(new File(dir, "vocab.txt")),
                new FileInputStream(new File(dir, "idf.f32")),
                new FileInputStream(new File(dir, "w.i8")),
                new FileInputStream(new File(dir, "meta.txt")));
        engine = new FilterEngine(m);
        assertEquals(20000, engine.vocabularySize());
    }

    private static FilterEngine.Profile profile(String mode) {
        FilterEngine.Profile p = new FilterEngine.Profile();
        p.mode = mode;
        p.threshold = "strict".equals(mode) ? 0.35f : 0.5f;
        return p;
    }

    private static FilterEngine.Decision decide(String text, String app, String sender, FilterEngine.Profile p) {
        return engine.decide(text, app, sender, p);
    }

    private static boolean hasRule(FilterEngine.Decision d, String name) {
        for (FilterEngine.Rule r : d.rules) {
            if (name.equals(r.name)) return true;
        }
        return false;
    }

    @Test
    public void probabilitiesMatchWebModel() {
        for (int i = 0; i < TEXTS.length; i++) {
            double p = engine.predictP(TEXTS[i]);
            assertEquals("p mismatch for: " + TEXTS[i], EXPECTED_P[i], p, 0.01);
        }
    }

    @Test
    public void normalizationAndWhitelist() {
        FilterEngine.Profile std = profile("standard");
        // 全角数字 → NFKC 归一化后与半角等价
        String full = "【京东】验证码 ７３８２９１，您正在登录京东账号，5 分钟内有效，请勿泄露给他人。";
        assertEquals(FilterEngine.normalize(TEXTS[0]), FilterEngine.normalize(full));
        assertEquals(engine.predictP(TEXTS[0]), engine.predictP(full), 1e-6);
        // 服务层会先归一化再交给规则/模型（与 FilterService 一致）
        FilterEngine.Decision d = decide(FilterEngine.normalize(full), "短信", "京东", std);
        assertEquals("放行", d.action);
        assertTrue(hasRule(d, "验证码白名单"));

        FilterEngine.Decision bank = decide(TEXTS[9], "短信", "招商银行", std);
        assertEquals("放行", bank.action);
        assertTrue(hasRule(bank, "银行通知白名单"));

        FilterEngine.Decision school = decide(TEXTS[7], "短信", "教务处", std);
        assertEquals("放行", school.action);
        assertTrue(hasRule(school, "学校教务白名单"));

        FilterEngine.Decision lib = decide(TEXTS[8], "短信", "图书馆", std);
        assertEquals("放行", lib.action);
        assertTrue(hasRule(lib, "学校教务白名单"));
    }

    @Test
    public void normalizationEdgeCases() {
        // 零宽字符、NBSP、换行/制表符与控制字符：与网页 normalize 行为一致
        assertEquals("a b c d", FilterEngine.normalize("A\u200b B\u00A0C\n\tD"));
        assertEquals("", FilterEngine.normalize("\u200b \u0001 \n"));
        assertEquals("验证码 738291", FilterEngine.normalize("验证码\u00a0７３８２９１"));
    }

    @Test
    public void standardModeRules() {
        FilterEngine.Profile std = profile("standard");

        FilterEngine.Decision scam = decide(TEXTS[1], "短信", "未知号码", std);
        assertEquals("拦截", scam.action);
        assertTrue(hasRule(scam, "私域引流"));
        assertTrue(hasRule(scam, "违法服务"));

        FilterEngine.Decision ad = decide(TEXTS[2], "淘宝", "淘宝", std);
        assertEquals("折叠", ad.action);
        assertTrue(hasRule(ad, "营销推广词"));

        FilterEngine.Decision parttime = decide(TEXTS[10], "短信", "未知号码", std);
        assertEquals("拦截", parttime.action);
        assertTrue(hasRule(parttime, "刷单兼职"));

        FilterEngine.Decision phishing = decide(TEXTS[14], "短信", "顺丰速运", std);
        assertEquals("拦截", phishing.action);
        assertTrue(hasRule(phishing, "可疑链接/短链"));
        assertTrue(hasRule(phishing, "钓鱼诱导话术"));

        // 高德：p≈0.3505，标准模式处于折叠区间
        FilterEngine.Decision map = decide(TEXTS[13], "高德地图", "高德地图", std);
        assertEquals("折叠", map.action);

        // 微博热搜：标准模式按模型概率拦截
        FilterEngine.Decision weibo = decide(TEXTS[4], "微博", "微博", std);
        assertEquals("拦截", weibo.action);
        // 抖音内容：命中内容推送 → 折叠
        FilterEngine.Decision douyin = decide(TEXTS[5], "抖音", "抖音", std);
        assertEquals("折叠", douyin.action);
        assertTrue(hasRule(douyin, "内容推送"));
    }

    @Test
    public void studyMode() {
        FilterEngine.Profile study = profile("study");

        FilterEngine.Decision teacher = decide(TEXTS[3], "短信", "李老师", study);
        assertEquals("放行", teacher.action);
        assertTrue(hasRule(teacher, "学习模式 · 学业消息优先"));
        assertTrue(hasRule(teacher, "学校教务白名单"));

        FilterEngine.Decision edu = decide(TEXTS[7], "短信", "教务处", study);
        assertEquals("放行", edu.action);

        FilterEngine.Decision weibo = decide(TEXTS[4], "微博", "微博", study);
        assertEquals("折叠", weibo.action);
        assertTrue(hasRule(weibo, "学习模式 · 娱乐内容"));

        FilterEngine.Decision douyin = decide(TEXTS[5], "抖音", "抖音", study);
        assertEquals("折叠", douyin.action);

        FilterEngine.Decision honor = decide(TEXTS[6], "王者荣耀", "王者荣耀", study);
        assertEquals("折叠", honor.action);
        assertTrue(hasRule(honor, "学习模式 · 娱乐内容"));

        FilterEngine.Decision iqiyi = decide("《庆余年》更新至第 12 集，点击立即观看。", "爱奇艺", "爱奇艺", study);
        assertEquals("折叠", iqiyi.action);

        FilterEngine.Decision taobao = decide(TEXTS[2], "淘宝", "淘宝", study);
        assertEquals("折叠", taobao.action);
    }

    @Test
    public void strictMode() {
        FilterEngine.Profile strict = profile("strict");

        FilterEngine.Decision taobao = decide(TEXTS[2], "淘宝", "淘宝", strict);
        assertEquals("拦截", taobao.action);

        FilterEngine.Decision weibo = decide(TEXTS[4], "微博", "微博", strict);
        assertEquals("拦截", weibo.action);

        FilterEngine.Decision douyin = decide(TEXTS[5], "抖音", "抖音", strict);
        assertEquals("拦截", douyin.action);

        // 高德 p≈0.3505 ≥ 0.35 → 严格模式直接拦截
        FilterEngine.Decision map = decide(TEXTS[13], "高德地图", "高德地图", strict);
        assertEquals("拦截", map.action);

        // 白名单仍然优先
        FilterEngine.Decision edu = decide("【学习通】您有一份《人工智能导论》作业即将截止，请在 12 月 8 日 23:59 前提交。", "学习通", "学习通", strict);
        assertEquals("放行", edu.action);
        FilterEngine.Decision lib = decide(TEXTS[8], "短信", "图书馆", strict);
        assertEquals("放行", lib.action);
    }

    @Test
    public void personalization() {
        // 自定义屏蔽词：普通低风险文本也拦截
        FilterEngine.Profile p1 = profile("standard");
        p1.customBlock.add("手表");
        FilterEngine.Decision d1 = decide("周末去图书馆借了本手表维修的书。", "短信", "同学", p1);
        assertEquals("拦截", d1.action);
        assertTrue(hasRule(d1, "个性化屏蔽词"));

        // 自定义放行词：命中则放行（即使有营销折叠规则）
        FilterEngine.Profile p2 = profile("standard");
        p2.customPass.add("答辩");
        FilterEngine.Decision d2 = decide("论文答辩资料包限时领取，点击查看。", "短信", "未知号码", p2);
        assertEquals("放行", d2.action);
        assertTrue(hasRule(d2, "个性化放行词"));

        // 屏蔽 App：即使标准模式下本该折叠，也强制拦截
        FilterEngine.Profile p3 = profile("standard");
        p3.blockApps.add("抖音");
        FilterEngine.Decision d3 = decide("你关注的博主更新了新视频", "抖音", "抖音", p3);
        assertEquals("拦截", d3.action);
        assertTrue(hasRule(d3, "个性化屏蔽 App / 发送者"));

        // 营销/内容直接拦截（标准模式）
        FilterEngine.Profile p4 = profile("standard");
        p4.blockFold = true;
        assertEquals("拦截", decide(TEXTS[2], "淘宝", "淘宝", p4).action);
        assertEquals("拦截", decide(TEXTS[5], "抖音", "抖音", p4).action);

        // 学习模式下娱乐直接拦截
        FilterEngine.Profile p5 = profile("study");
        p5.blockEnt = true;
        assertEquals("拦截", decide(TEXTS[4], "微博", "微博", p5).action);
        assertEquals("拦截", decide(TEXTS[6], "王者荣耀", "王者荣耀", p5).action);
        // 学业消息仍优先放行
        assertEquals("放行", decide(TEXTS[3], "短信", "李老师", p5).action);
    }
}
