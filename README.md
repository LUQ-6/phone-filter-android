# 消息过滤器 Android 版（真机通知过滤）

《人工智能导论》期中作业「手机消息智能分类与过滤」的 Android 真机版本：用同一个端侧模型 + 同一套规则/学习模式，**真正读取通知栏推送、本地判定、拦截/折叠**。

- 在线演示（浏览器版）：https://luq-6.github.io/phone-filter/
- 本 App：`app-debug.apk`（debug 签名，侧载安装即可；不联网、不上传数据）

## 下载 APK

- **直接下载**：<https://github.com/LUQ-6/phone-filter-android/releases/download/android-v1.0.1/phone-filter-android-v1.0.1-debug.apk>（约 123 KB）
- **发布页**：<https://github.com/LUQ-6/phone-filter-android/releases/tag/android-v1.0.1>
- 源码：<https://github.com/LUQ-6/phone-filter-android>
- 本仓库内也有：`dist/phone-filter-android-v1.0.1-debug.apk`

> **v1.0.1（2026-12-29）修复真机启动崩溃**：Android 的 `java.util.regex` 由 ICU 实现，不支持 JVM 专有的 `Pattern.UNICODE_CHARACTER_CLASS` 标志；旧版 v1.0.0 在 `FilterEngine` 的静态初始化里编译该正则，真机抛 `IllegalArgumentException → ExceptionInInitializerError`（JVM 单元测试发现不了）。
> 修复：① 归一化（NFKC/去零宽/控制字符/空白/小写）改为纯字符循环，不再用正则；② 所有规则 `Pattern` 改为实例字段，在 `FilterEngine` 构造时编译，失败可被捕获；③ `FilterService.onCreate` 捕获 `Throwable`，把错误显示在 App 顶部状态栏（不再崩溃）；④ 新增归一化边界单测，单测 **7/7** 通过。
> **请先卸载旧版 v1.0.0，再安装 v1.0.1。**

## 它能做什么

- 监听**通知栏**新通知（短信通知 + 微信/抖音/淘宝/微博/爱奇艺/美团等所有 App 推送）；
- 端侧离线分类：字符 1~3-gram TF-IDF（20,000 维）→ int8 量化逻辑回归 → sigmoid，与网页版/训练端一致（概率误差 < 0.01）；
- 规则引擎（与网页版一致）：
  - 白名单：验证码、银行通知、快递物流、学校教务/学习、外卖生活；
  - 风险规则（命中即拦截）：可疑链接/短链、诈骗资金话术、钓鱼诱导、赌博博彩、刷单兼职、私域引流、违法服务；
  - 折叠规则：营销推广、内容推送；
  - 学习模式：学习通/教务/老师/图书馆/作业/考试等学业消息优先放行；抖音/王者荣耀/爱奇艺/微博等娱乐内容与营销推送静默折叠；
  - 严格模式：营销/内容/娱乐与折叠区一律拦截（阈值预设 0.35）；
  - 个性化屏蔽：自定义屏蔽词、放行词、屏蔽 App/发送者；“营销/内容直接拦截”“学习模式娱乐直接拦截”开关；设置存本机 SharedPreferences；
- 动作：
  - **拦截 / 折叠** → 调用 `cancelNotification(key)` 取消该通知，并在 App 内「拦截 / 折叠记录」里留痕（时间、App、发送者、文本、概率、原因）；
  - **放行** → 保持原通知不动；
  - 统计：已处理 / 拦截 / 折叠 / 放行。
- 完全离线：模型资源内嵌在 APK（vocab 127 KB + idf 80 KB + w 20 KB + meta），不申请网络权限。

## 安装与使用（Android 8.0+，建议 Android 10+）

1. 把 `app-debug.apk` 传到手机（微信/QQ/数据线均可）→ 点击安装 → 如提示，允许「安装未知来源应用」；
2. 打开「消息过滤器」→ 点 **打开「通知使用权」设置** → 在系统列表找到「消息过滤器」并允许（部分 ROM 在「设置 → 通知与状态栏 → 通知使用权」）；
3. 回到 App，状态应显示「通知使用权：已开启 · 服务已连接」；
4. 选择模式（标准/学习/严格）、阈值、屏蔽词等；
5. 收到垃圾推送时，通知会被取消，记录出现在 App 的「⑤ 拦截 / 折叠记录」里；正常消息保持原样；
6. 想停用：在系统设置里撤销「消息过滤器」的通知使用权，或直接卸载 App，立即恢复原状。

> 演示建议：用另一台手机给自己发几条短信（验证码 / 银行 / 营销 / 加微信兼职 / “学习通作业”），或让朋友发微信/QQ 消息，观察哪些被拦截/折叠/放行。

## 已知限制（如实说明）

- 只处理**文本**通知；纯图片/语音通知会被跳过；系统常驻通知、媒体播放通知、前台服务通知、通知组汇总（group summary）会被跳过；
- 只能取消通知栏里的通知，**不会删除短信**；短信仍留在系统短信 App 收件箱（要移出收件箱需把本 App 做成默认短信应用，工作量大且限制多，未包含在本版本）；
- 部分国产 ROM（MIUI/HyperOS、EMUI/HarmonyOS、ColorOS、OriginOS 等）会清理后台服务：如发现不生效，请在系统设置中允许本 App「自启动」「后台运行」「电池不限制」；重新打开 App 或重新授予通知使用权通常会恢复绑定；
- 无法拦截系统在通知产生前就合并/静音的通知，也无法读取已被其他安全软件拦截的通知；
- 侧载（debug 签名）适合课程演示；上架应用商店需满足平台对通知监听/短信权限的严格审核（本版本未上架、未申请短信/网络权限）；
- 本 App 不申请 INTERNET 权限，无法联网上传任何内容；记录仅保存在本机。

## 目录结构

```
android/
├── settings.gradle / build.gradle / gradle.properties
├── app/
│   ├── build.gradle
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/model/           # vocab.txt、idf.f32、w.i8、meta.txt（由 code/export_android.py 生成）
│       │   └── java/com/luq/phonefilter/
│       │       ├── FilterEngine.java   # 归一化 + int8 推理 + 规则 + 决策（纯 Java，可 JVM 单测）
│       │       ├── FilterService.java  # NotificationListenerService：读取/取消通知
│       │       ├── Store.java          # SharedPreferences：配置/统计/记录
│       │       └── MainActivity.java   # 设置 + 状态 + 记录界面（纯代码 UI）
│       └── test/java/com/luq/phonefilter/FilterEngineTest.java  # 概率一致性 + 规则/模式/个性化单测
├── .github/workflows/build-apk.yml     # GitHub Actions 云端构建（可选）
└── README.md
```

## 构建

### 方式 A：本机（本次交付即用此方式构建）

需要 JDK 17 + Android SDK（platforms;android-34、build-tools;34.0.0）+ Gradle 8.7：

```bash
cd android
gradle testDebugUnitTest assembleDebug --no-daemon
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

模型资源重新生成：`python code/export_android.py`（从 `results/model.npz` 导出，与网页版同一套量化参数）。

### 方式 B：GitHub Actions（无需本地环境）

把 `android/` 目录作为仓库根目录（含 `.github/workflows/build-apk.yml`）推送到 GitHub，Actions 会自动运行单测并 `assembleDebug`，在 Artifact 里下载 `phone-filter-apk`。

## 与网页版/训练端的一致性

- `code/export_android.py` 使用与 `code/export_web.py` 相同的公式：`w_scale = max(|w|)/127`、`w_int8 = clip(round(w/w_scale), -127, 127)`；idf 为 float32 小端；
- `FilterEngine` 的 normalize / 1~3-gram / 次线性 TF×IDF / L2 / int8 点积 / sigmoid 与 `web/model.js` 对齐；单测用网页端算出的 15 条概率作为期望值（容差 0.01，实测远小于此）；
- 规则/模式/个性化逻辑逐条移植自 `web/index.html` 的 `detectRules`/`decide`，并补充了 Android 端单元测试。

## 隐私

- 不申请网络权限；无第三方 SDK；无广告；无统计上报；
- 通知文本仅在内存中判定，并写入本机 SharedPreferences 的记录（最多 80 条，可一键清空）；卸载即删除。
