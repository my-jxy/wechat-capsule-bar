# 微信胶囊「小米系统样式」诊断报告（Miuix 参数 + HyperOS 系统模糊可用性）

核查日期：2026-12-08。性质：**只诊断，未改代码、未装机。**
参数来源：社区开源库 compose-miuix-ui/miuix（YuKongA 等，Apache-2.0）源码只读 clone 后逐文件核对——注意它是**社区对小米设计语言的复刻库，不是小米官方 SDK**，数值与 HyperOS 系统 App 内部 miuix 框架可能有出入；系统 App 的真机像素采样本轮未拿到（见 §5）。

## 0. 结论先行（三档）

| 档 | 内容 | 状态 |
|---|---|---|
| 参数可抄 | Miuix 玻璃浮动栏的几何、材质混色、阴影、描边、弹簧数值全部有源码出处（§1），可像 FlClash 那次一样 1:1 移植进现架构 | ✅ 已证 |
| 系统效果可借 | ①进程内 `BackgroundBlurDrawable`（AOSP 内部类，反射创建）把模糊区域登记给 SurfaceFlinger 实时糊——有 LSPosed 模块在 SystemUI/启动器语境的先例，**微信进程内未验证**；②悬浮窗 + 公开 API blur-behind——公开 API 且有 HyperOS 真机生效先例，但代价是 v3 讨论过的自绘图标同步 | ⚠️ 有路，未验 |
| 完全没路 | 直接调用小米日历/时钟的内部控件或内部 miuix 框架；让微信主窗口「只糊底栏一带」的整窗 blur-behind（blur-behind 糊的是整窗背后，不是窗内局部） | ❌ |

## 1. Miuix 参数清单（逐项带出处）

仓库结构：`miuix-glass`（玻璃组件）、`miuix-material`（玻璃材质/风格）、`miuix-blur`（模糊管线）、`miuix-ui`（基础组件与主题）。

### 1.1 玻璃浮动底栏几何（miuix-glass `GlassNavigationBar.kt` 的 `GlassNavigationBarDefaults`）

| 参数 | 值 | 备注 |
|---|---|---|
| 栏高 | **54 dp**（最小高，标签两行时可长高） | `Height` |
| 形状 | 全胶囊：四角 `CornerSize(50)` + squircle 连续角平滑（`GlassDefaults.Smoothing = 1`） | 与现胶囊的 superellipse 同族 |
| 图标 | 25 dp | `IconSize` |
| 标签 | 11 dp（footnote2 字样；系统字体缩放 ≥1.6 时 16 dp），与图标间距 0 dp | `LabelSize` |
| 内容上下 padding | 6 dp | `ContentPaddingVertical` |
| 内容水平内边距 | 8 dp | `ContentPaddingHorizontal` |
| 指示器上下内缩 | 3 dp（指示器高 = 54 − 6 = **48 dp**） | `IndicatorPaddingVertical` |
| 指示器水平外延 | 每侧超出所在格 **5 dp** | `IndicatorOverhang` |
| 底部边距 | 系统底部 inset ≤16 dp 时 **20 dp**；≥28 dp 时取系统值；其间 = 12 + 系统值 | 组件内 `bottomPaddingProvider` |
| 左右边距 | 组件本身不设；官方示例 App 用 **水平 padding 24 dp**（`example/AppContent.kt` 的 `GlassNavigationBar` 调用处） | 示例值，非组件常量 |
| 按压 | 手指下整项 alpha **0.6** | `PressedAlpha` |

### 1.2 栏体材质（`GlassNavigationBarDefaults.material()` → miuix-material `GlassMaterials.puredThinGlass`）

| 参数 | 浅色 | 深色 |
|---|---|---|
| 背景模糊半径 | **20 dp** | **20 dp** |
| 混色层 1 | `#05000000` PlusDarker | `#1A000000` PlusDarker |
| 混色层 2 | `#99FFFFFF` SoftLight | `#66565656` Luminosity |
| 混色层 3 | `#66FFFFFF` HardLight | `#993F3F3F` Overlay |

无 backdrop（采样不到）时的回退：`surfaceContainer` 实色填充（浅 `#FFFFFF` / 深 `#242424`，见 §1.5）。

### 1.3 默认玻璃风格（miuix-material `GlassDefaults.Style` = `CommonMediumRegularLowLight` / `CommonMediumRegularDark`，`GlassStyles.kt`）

这是 shader 材质模型的参数（折射/边缘光等），**不是**简单的「模糊+染色」：

| 参数 | 浅色 | 深色 |
|---|---|---|
| blend amount | 0.2 | 0.2 |
| blend saturation | 2.0 | 3.0 |
| blend brightness | 0.2 | 0.2 |
| blend darker | 0 | 0 |
| inner tint | (0.9, 0.9, 0.9)，strength 1.0 | (0.06, 0.06, 0.06)，strength 0.4 |
| edge | width 60，pow 4，thickness 80，reflectOffset 600 | 同左 |
| reflect | lighten 1.0，strength 0.8 | 同左 |
| light 方向 | (−0.4, 0.6, −0.8) | 同左 |
| light intensity | 1.4 | 2.4 |
| refract ior | 3.0 | 3.0 |
| blur（shader 内参） | small 36 / big 500 | 同左 |

注意：`blur small/big` 与 edge/light 等值是按 `GlassDefaults.SourceDensity = 3` 的像素创作的 shader 内参，**不能直接当 dp 读**；栏体实际背景模糊半径以 §1.2 的 20 dp 为准。通用模糊默认值另见 miuix-blur `BlurDefaults`：`BlurRadius = 20 dp`、`MaxBlurRadius = 100 dp`，`BlurColors` 默认 brightness 0 / contrast 1 / saturation 1（即不调色，调色靠材质混色层完成）。

### 1.4 指示器、阴影、描边

| 参数 | 值 | 出处 |
|---|---|---|
| 指示器填充 | tint 色（开动态色时 = primary；否则深色主题用白、浅色主题用黑）× alpha **深 0.12 / 浅 0.06** | `GlassNavigationBarDefaults.indicatorColor()` |
| 指示器按压填充 | 同 tint × alpha **深 0.26 / 浅 0.16** | `indicatorPressedColor()` |
| 阴影 | `GlassShadows.Float`：纯黑 alpha **0.05**，offset (0, 0)，radius 24（按 SourceDensity 3 创作 ≈ **8 dp**），dispersion 0.5 | miuix-material `GlassShadow.kt` |
| 描边 | `GlassEdgeStrokes` 主题默认 Middle：带宽 **0.8 dp**，bevel 1.2 dp，底色白 alpha 0.1（浅/深同），再叠双向边缘光（主光白 alpha 0.5 浅 / 0.4 深） | miuix-material `EdgeStroke.kt` |

### 1.5 主题表面色（miuix-ui `theme/Colors.kt` 的 `lightColorScheme` / `darkColorScheme`）

| 角色 | 浅色 | 深色 |
|---|---|---|
| primary | `#3482FF` | `#277AF7` |
| background | `#FFFFFF` | `#242424` |
| surface | `#F7F7F7` | `#000000` |
| surfaceContainer | `#FFFFFF` | `#242424` |
| surfaceContainerHigh | `#F0F0F0` | `#292929` |
| surfaceContainerHighest | `#E8E8E8` | `#2D2D2D` |

### 1.6 动效弹簧（miuix-glass `GlassMotion.kt`；Folme 记法 ζ/response，stiffness = (2π/response)²，出处 `anim/MiuixEasing.kt` 的 `folmeSpring`）

| 用途 | ζ | response | 换算 stiffness |
|---|---|---|---|
| 指示器前缘 | 0.7 | 0.4 s | ≈ 247 |
| 指示器后缘（移动时拉伸胶囊） | 0.75 | 0.5 s | ≈ 158 |
| 拖动跟随 | 1.0 | 0.15 s | ≈ 1755 |
| 指示器按压填充 进入 / 退出 | 1.0 / 0.95 | 0.2 s / 0.35 s | ≈ 987 / ≈ 322 |
| 内容 tint 与按压 alpha | tween 150 ms，CubicBezier(0.33, 0, 0.67, 1) | — | — |
| 栏显隐 | 1.0 | 0.3 s | ≈ 439；隐藏缩到 0.6 并自模糊 18 dp，重现延迟 100 ms |
| 通用按压 pressDown / pressUp | 0.99 | 0.15 s / 0.3 s | ≈ 1755 / ≈ 439 |

### 1.7 基础（非玻璃）浮动栏与贴底栏，供对照（miuix-ui `basic/NavigationBar.kt`、`basic/FloatingToolbar.kt`）

- `FloatingNavigationBar`（实色浮动栏）：最小高 52 dp；圆角默认 `FloatingToolbarDefaults.CornerRadius = 50 dp`（全药丸）；左右外边距 36 dp；内水平 padding 12 dp；项间距 12 dp；图标 28 dp、图标 padding 10 dp；阴影 `Shadow(radius 10 dp, 黑, alpha 0.2)`；底边距逻辑：系统底 ≤16 dp → 24 dp，≥32 dp → 系统值，其间 12 + 系统值。示例里给它加模糊时用 `blurRadius 25` + 混色 `surfaceContainer @ 0.6`（`example/AppContent.kt`）。
- `NavigationBar`（贴底栏）：项高 64 dp；图标 26 dp；标签 12 sp；未选中内容 alpha 0.4；按压 alpha 选中 0.5 / 未选中 0.6。
- 库里**没有**的参数（不许估的）：玻璃栏的「内容底部避让」数值（组件不管内容避让）；系统 App 内部 miuix 的原版数值（闭源，未知）。

## 2. 参数对照表（Miuix 玻璃栏 vs 现胶囊 v2.2.4）

现胶囊基线出自 `flclash-params.md` 与 v2/v2.2.4 构建笔记（采样玻璃实现）。

| 项 | Miuix 玻璃栏 | 现胶囊（FlClash 系） | 差异点评 |
|---|---|---|---|
| 栏高 | 54 dp | 62 dp | 小米栏矮 8 dp，更轻 |
| 左右边距 | 24 dp（示例） | 21 dp | 接近 |
| 底部边距 | 手势条小时 20 dp | max(21 dp, 安全区) | 接近 |
| 圆角 | 全胶囊 + squircle 平滑 1 | 全药丸 + superellipse 近似 | 同族，观感差不大 |
| 图标 / 标签 | 25 dp / 11 dp | 28 dp / 10 sp（微信原生） | 模块不重绘图标，此项只作参考 |
| 背景模糊 | 半径 20 dp + 三层混色（SoftLight/HardLight 等） | 采样 + CPU box blur（半分辨率 3 趟）+ 饱和 ×1.15 + 单层 tint（深 `#404040`@40% / 浅 `#F9F9F9`@45%） | 小米靠混色层塑质感，没有「一层百分比染色」这种粗粒度参数；现管线可近似混色公式，数值不可直接移植 |
| 指示器 | 高 48 dp，宽 = 格宽 + 10 dp 外延，填充仅 tint × 6%（浅）/ 12%（深） | lens 高 54 dp，宽 = 格宽，填充一层实色 platter（深 `#404040`） | **差异最大的一项**：小米的指示器轻得多、还溢出格外 |
| 指示器动效 | 前后缘双弹簧 + 可拖拽跟随 | 无弹簧，`setTo` 即时跟随 | 现模块这块是空白，参数现成可抄 |
| 阴影 | 单层，黑 5%，≈8 dp，无偏移 | 两层：0.08/24 dp/(0,8) + 0.04/3 dp/(0,1)，深色 ×3 | 小米阴影淡得多 |
| 描边 | 0.8 dp 白 10% + 双向边缘光 | 半透明白色边光（单向近似） | 小米多了方向性边缘光 |
| 内容避让 | 库内无此参数 | 64 dp（v2.2.4 定版） | 不动 |

## 3. HyperOS 系统毛玻璃的可用性

### 3.1 小米系统 App（日历/时钟）的浮动元素是什么机制

- 系统 App 用小米**内部** miuix 框架 + 系统「高级材质」（设置里的 Advanced Textures）：开启后通知栏、控制中心、音量面板、最近任务及部分自带 App 的背景模糊由**系统合成层（SurfaceFlinger 的 blur region 机制）**统一提供，并按机型档位门控（门控属性见公开教程中用到的 `persist.sys.advanced_visual_release`、`persist.sys.background_blur_supported`；低档机型直接没有此功能）。出处：Appuals 的 Advanced Textures 说明、公开的 HyperOS 高级材质开启教程。
- 对照：开源 compose-miuix-ui 的玻璃实现是**应用内自采样**（`miuix-blur` 把下层内容录进 layer 再用 RenderEffect/运行时 shader 模糊），架构与现模块的采样玻璃同族——即「小米味」的开源复刻本身也不靠系统模糊，靠的是材质参数与 shader。这说明参数路线（§2）就是开源生态的主流解法。

### 3.2 微信进程内的普通 View 能不能用上系统模糊

**路 1：`BackgroundBlurDrawable`（内部 API，最值得先验）**
- AOSP 内部类 `com.android.internal.graphics.drawable.BackgroundBlurDrawable`（源码见 android.googlesource 的 android-31 prebuilts），经窗口的 `ViewRootImpl.createBackgroundBlurDrawable()` 创建；它把一块圆角模糊区域登记给 SurfaceFlinger，合成器**实时**模糊同窗口内该区域背后的内容，自带 `setBlurRadius / setColor / setCornerRadius` 与混色。这正是 SystemUI 给通知卡片用的同款机制。
- 模块先例：Sukrara 研究记录（Android 17 + LSPosed）中，模块在 SystemUI 进程里用 `ViewRootImpl.createBackgroundBlurDrawable` 给锁屏挂件做实时模糊 + 染色，跨窗模糊被关时回退实色卡；capthnds 的液态玻璃项目用 LSPosed 伴侣把同一个 drawable 挂到 QS 磁贴/启动器表面。**两个先例都在 SystemUI/启动器语境，普通三方 App 进程（微信）内未见公开验证。**
- 已知坑：隐藏 API 反射（HyperOS 4 的隐藏 API 限制策略未实测）；模糊总开关被系统关掉时无效果（省电模式、`disable_window_blurs` 开发者覆盖、小米的背景模糊支持门控）；该 drawable 的工作方式是在窗口里「戳洞」登记区域，挂载层级要与现 `CapsuleDock` 的包裹结构重新适配，不是换个背景那么简单。

**路 2：公开窗口模糊 API（给悬浮窗路线用）**
- `WindowManager.LayoutParams.FLAG_BLUR_BEHIND` + `setBlurBehindRadius`、`Window.setBackgroundBlurRadius` 是 Android 12 起的**公开 API**（AOSP 文档《Window blurs》），由合成器跨窗模糊。
- HyperOS 实测先例：React Native 的 blurBehindRadius PR 在 Redmi Note 14（MIUI/HyperOS，Android 16）上验证三方窗口 blur-behind 生效，`dumpsys window` 可见 `BLUR_BEHIND` 与半径。说明 HyperOS 没有把这条公开路封死（至少该机型/版本）。
- HyperOS 4 特有：LSPosed 模块 HyperGlow 的更新日志提到接入「HyperOS 4 / API 37 的 SurfaceView 模糊区域」实现系统级实时模糊（锁屏歌词卡语境；OS3 及更早回退为静态壁纸预模糊）。存在这条接缝，但语境是 SystemUI，微信进程可用性未知。

**没路的部分**
- 小米内部 miuix 框架与系统 App 的高级材质接入点不对三方开放，没有「调用小米日历同款控件」这回事。
- blur-behind 糊的是**整个窗口背后**，没法只糊微信窗口里的底栏一带；窗内局部模糊只有路 1。

## 4. 两条路线（+一条中间路线）的可行性与代价

**路线 A：现架构内换参数（低风险）**
- 做什么：栏高 62→54、指示器改外延 + 轻填充、阴影换 Float、描边换双向边缘光、材质 tint 换成 puredThinGlass 三层混色的等效近似（现 CPU 管线里按 SoftLight/HardLight/Luminosity 公式逐层算）、lens 加前后缘双弹簧（参数 §1.6 现成）。
- 代价：一版的量，全部在现有 `CapsuleDock` 绘制与采样管线内；不动包裹/gate/设置通道。
- 拿不到：实时模糊——采样延迟与切页闪帧的老毛病仍在（v2.1 已缓解到她可接受）；混色是近似，shader 级折射/边缘光复刻不了。

**路线 A+：现架构内把采样玻璃换成 `BackgroundBlurDrawable`（中风险，收益最大）**
- 做什么：`CapsuleDock` 的栏面背景换成反射创建的 BackgroundBlurDrawable（半径、染色、圆角都由它管），图标仍是微信原生（在同窗口下层，会被合成器实时糊在栏后——正是想要的效果），采样管线整套退休。
- 代价：先做一个**探针版**只验一个点——HyperOS 4 的微信进程里能不能创建并让它生效（含模糊总开关状态、微信窗口层级适配）；探针过了，改造量约一版；探针不过，沉没成本只有探针。
- 风险：隐藏 API 在 HyperOS 4 上被拦/行为差异；模糊被系统关时的回退（回退到现采样玻璃即可，管线先别删）。

**路线 B：悬浮窗 + 系统 blur-behind（高代价，不推荐现在动）**
- 做什么：胶囊搬进独立窗口用公开 API 吃合成器模糊，原生底栏隐藏，图标/标签/红点/角标全部自绘并与微信状态同步。
- 代价：等于重做一遍状态同步（v3 讨论时已否决过一次的形态）；还要处理窗口权限（Activity 子窗随生命周期、或模块自身悬浮窗权限需她授权）、小程序面板 gate 逻辑重接、点击穿透与命中区对齐。收益（实时模糊）A+ 若成立则同样能拿到，不必付这个代价。

## 5. 真机采样：本轮跳过（按约定注明）

- 计划用虚拟屏打开小米日历/时钟采样其浮动元素；执行时 mikaop 守护进程经 root 通道 `su 2000` 路线多次拉起无响应（`daemon.log` 无新记录、ping 无回），按任务约定**不硬闯**，采样跳过。
- 全程未动她主屏；岛只短暂亮过采样步骤文字、收尾已收；未打开任何虚拟屏、未启动 adbd、mode 保持 virtual 缺省。
- 影响：§1 参数全部来自开源库源码，**没有** HyperOS 系统 App 的真机像素值（圆角半径、表面色实测）与之对照；若后续要校准「像不像」，需在虚拟屏通道恢复后补一轮采样，或等她方便时在主屏截一张日历/时钟图给我方采样。

## 6. 许可证

- compose-miuix-ui/miuix：Apache-2.0。本报告抄录的是尺寸、色值、弹簧等事实性设计数值，注明出处即可。
- 背景模糊的 AOSP 内部类属平台内部实现，反射调用不涉及代码复制。

## 7. 推荐（一句话）

先做 A+ 探针验 `BackgroundBlurDrawable` 在微信进程的可用性：可用就按 Miuix 参数在现架构里落地合成器实时玻璃，不可用就退回路线 A 纯换参数——B 悬浮窗路线代价与收益不成比例，先不动。

## 8. 质感差异分析：咱们的「系统玻璃」 vs 小米日历官方底栏（2026-12-08 午后）

小柠檬的观感原话：咱们的很透明，官方的是「那种不会形容的效果」。本节只做分析、不动代码。证据是她给的两张截图（浅色微信会话页 `11890_2_iyse.jpg`、小米日历 `11891_3_9xc5.jpg`，同为 940×2047、同机同档截取——系统材质风格均为「柔光玻璃」，见 8.4）的像素采样，对照 v2.4 的落地实现值（见 v2.4/BUILD-NOTES.md 参数对照表）。小米日历底栏的内部材质管线没有公开文档，其成因归因按采样数据与已知实现（Miuix 参数表 + 本模块实现）推断，推断处已注明。

### 8.1 像素采样对比（浅色、白页背景）

| 量 | 咱们胶囊（微信） | 官方底栏（日历） |
|---|---|---|
| 页面背景 | #FFFFFF | #FCFCFC |
| 胶囊压在白页上的表面色 | **#F1F1F1～#FFFFFF**（与页面的亮度差 ΔL≈0～14，几乎隐形） | **#EBEBEB**（ΔL≈17，明确一道灰阶） |
| 胶囊外围 | 无外层结构，药丸直接浮在页面上 | 药丸外还有一层更大的浅灰圆角容器 **#ECECEE～#F4F5F8**，形成「托盘+药丸」双层 |
| 内容透出强度（胶囊后内容带的亮度标准差，越小压得越狠） | **std≈46.0** | **std≈15.6**（残余对比约为咱们的 1/3） |
| 彩色内容透出 | 头像透过胶囊后仍可读出深青 #384950、绿 #70AC88，最大饱和度跨度 85——颜色基本原样透出 | 底栏后的文字只剩极淡的影子，近乎单色灰 |
| 选中指示器 | 黑 6%（0x0F000000），压白页 ≈#F0F0F0，几乎看不见 | **#D8D9D9** 的实灰药丸，与栏体 #EBEBEB 拉开明确一阶 |
| 与页面的区分靠什么 | 只剩 5%/8dp 的淡阴影 + 顶部高光，白色背景上边界感很弱 | 亮度阶（灰）+ 外层托盘 + 指示器实灰，三重区分 |

一句话概括差异：官方的质感 = **一块有亮度阶的乳灰实体**（内容被压成单色淡影、颜色不透）；咱们的 = **一块近乎无色的透明玻璃**（白页上隐形、彩色内容原样透出）。她说的「很透明」在数据上就是这两点：表面没有自己的灰阶、背后的颜色压不住。

### 8.2 成因定位（逐项对到 v2.4 实现）

1. **染色选错了方向**：v2.4 浅色染色是单色 `0x8CFFFFFF`（白、alpha 55%）。白罩白页 = 零亮度差，所以压在会话页白色区域时胶囊「不存在」；官方的乳灰来自 Miuix 浅色三层混色的净效果里带灰阶的成分（SoftLight/HardLight 混合 + PlusDarker #05000000 的微暗层），不是单纯的白罩层——普通 alpha 合成的白色永远调不出「比背景暗一阶的乳白」。
2. **只糊不压**：咱们的模糊半径 59px（≈20dp）与 Miuix 参数表一致，但 `BackgroundBlurDrawable` 只做高斯模糊 + 单色染色，**没有饱和度、亮度/对比度调整**。模糊只打散形状、不动颜色，所以头像的青与绿穿过 20dp 模糊依然鲜艳（饱和度跨度 85）。官方观感里内容呈单色淡影，靠的是材质栈里的去饱和 + 对比压缩（混合模式 SoftLight/HardLight 本身就压对比），这正是采样数据里 std 46.0 vs 15.6 的来源。
3. **指示器太淡**：Miuix 参数表给的浅色指示器填充就是 tint×6%——照抄的结果是在白底上 ≈#F0F0F0、肉眼几乎无存在感；日历的 #D8D9D9 说明官方应用层实际用的填充比参数表的基础值「实」得多（或另有叠加），参数表的 6% 不能当官方成品的真实观感（此条为推断：参数来自开源复刻库，未必等于小米内部应用的最终调校）。
4. **缺外层托盘**：日历底栏是「大托盘 + 内药丸」双层结构，托盘的浅灰先把栏区和页面分开；咱们只有单层药丸 + 极淡阴影（黑 5%/8dp，浅色下基本看不见），分量感先天少一层。
5. **顶部高光帮了倒忙**：咱们保留的顶部 sheen 高光渐变强化了「清玻璃」的通透读感，与官方「柔光」的哑光乳质方向相反。

### 8.3 `BackgroundBlurDrawable` 的能力边界

这个 drawable 的公开（反射）接口只有三样：`setBlurRadius`、`setColor`（单色 alpha 罩）、`setCornerRadius`。小米「高级材质/柔光玻璃」是一个多参数着色器栈（据系统设置与第三方参数模块的公开信息，其可调项包括模糊、饱和度、亮度、折射、反射、方向光、内部混色多层叠加等）。因此：**模糊与圆角是合成器同款、染色只能单色近似、去饱和/压对比/多层混色/折射光效这个 drawable 原理上给不了**——不是参数没调对，是接口里没有这些旋钮。

### 8.4 系统「材质风格」（柔光玻璃 / 轻透磨砂）的影响

- 设置路径：设置 → 显示与亮度 → 高级材质（须开）→ 材质风格。两档切换的是**使用系统材质体系的表面**（控制中心、通知、锁屏及接入该体系的系统应用）的着色器参数组：柔光玻璃 = 新材质（感知环境色、自适应通透度、带光效）；另一档（她机上写作「轻透磨砂」，小米社区口径为「清透磨砂」）= 保留的旧磨砂风，官方描述偏「清爽通透」。
- **关键事实：她的两张对比截图是在同一档（柔光玻璃）下截的**——设置是常量，画面却不同，所以截图里的质感差异**不可能由材质风格造成**，差异在应用各自的材质实现：日历走自家 Miuix 材质栈，咱们走 AOSP 的 `BackgroundBlurDrawable` + 单色染色，两条管线。
- 材质风格管不管得到咱们胶囊：没有公开证据表明该开关会改写第三方应用内 `BackgroundBlurDrawable` 的成像参数（它登记的是 AOSP 背景模糊，合成器按半径+颜色执行）；该开关的调参对象是小米材质体系的表面。咱们胶囊的观感由模块自己的 setColor/setBlurRadius 决定，不随该开关变（此条为基于实现路径的判断，未做切档实测——本轮按约定未碰手机）。
- **单列结论：切系统材质风格不能让咱们胶囊靠近官方。** 理由：①两张图同档所截，差距与该开关无关；②开关调的是系统材质表面的参数，够不到微信进程里这个 drawable 的成像；③另一档按命名与官方描述是更「通透」的方向，与她想要的更「实、更乳」相反。她若想亲眼确认，零成本切过去看一眼控制中心即可，但别指望它解决微信胶囊的问题。

### 8.5 可达性分档（要贴近官方观感，能动什么）

**能直接调、效果明确的：**
- **染色换灰阶**：浅色染色从纯白 55% 改为带灰的乳白并提高不透明度（目标：压白页采样落在 #EBEBEB 一带）——胶囊立刻「有实体」。代价：透出感同步变弱，但这正是官方的方向。
- **指示器加实**：浅色填充从黑 6% 提到 15～20% 量级（目标 ≈#D8D9D9 的读感）。代价：偏离 Miuix 参数表的基础值（但 8.2-3 说明官方成品本就不止 6%）。
- **补外层托盘**：药丸外加一层更大、更淡的圆角容器（≈#ECECEE 观感），纯图层活，无材质难点。代价：栏区总高度/占位变大，clearance 要跟着再算。
- **阴影在浅色下略加强、高光 sheen 减弱或去掉**：把「清玻璃」往「哑光乳」推。代价小。

**只能近似的：**
- **压内容透出**：在系统模糊层之上，由 CapsuleDock 再自绘一层乳白半透层（模糊 drawable + 自绘 veil 叠加），把内容残余对比往 std≈15 那档压。能压到接近，但 veil 越厚越接近一块实色板，「实时玻璃还在不在」靠残存的模糊变化体现——是程度之争，没有一条线能同时满分。
- **模糊半径加大**（20dp → 28～32dp）：形状糊得更彻底，配合 veil 更像官方。代价：背后内容更不可读（官方本就如此，算对齐）；合成器开销略增，可忽略。

**原理上达不到的（用 BackgroundBlurDrawable 这条管线）：**
- **去饱和**：背后的红绿颜色会被原样透出（只能靠厚 veil 盖，不能像官方那样把颜色「抽掉」成单色影）。
- **混合模式压对比、折射/方向光**：接口里没有。
- 备注一条替代管线：模块自带的「实时玻璃」（采样管线）因为位图在自己手里，反而**能**做饱和度矩阵 + 提亮 + 强模糊，单看「去饱和乳白」这一项比系统 drawable 更接近官方；代价是它不是逐帧实时（按采样节奏刷新），且要退回采样实现的功耗与维护成本。若她最在意的是「像官方」而不是「逐帧实时」，这条值得列入选项——鱼与熊掌，须她定。

**总括**：官方观感的大头（灰阶实体感、指示器、外层托盘、内容压制）靠染色改灰 + 自绘 veil + 图层补强能贴到八九成；剩下的去饱和与混色光效是管线级差距，`BackgroundBlurDrawable` 内无解，换采样管线可补去饱和一项、但丢逐帧实时。是否动手、动哪几项，等小柠檬定。

> **更正（2026-12-08 13:34，小柠檬真机观感定案）**：本章 8.1/8.5 中「官方底栏带外层托盘（#ECECEE）」的采样结论**作废**——她亲眼对照小米日历实机：官方底栏周围什么都没有，胶囊本体就是一颗透明玻璃药丸。v2.4.2 据此加的外层托盘已在 v2.4.3 整层删除；此后凡涉及官方形态，以她的真机观感为准，不再引用托盘结论。
