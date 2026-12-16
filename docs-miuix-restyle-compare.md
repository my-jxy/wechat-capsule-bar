# TgBar Miuix 玻璃浮动栏视觉改版 — 参数对照表

基线：v0.24.1（1ac0766）+ docs-miuix-params.md（80a1063）。
分支：xiaohao/tgbar-miuix。只改视觉，不动注入锚点、不动模糊机制
（现行系统跨窗口模糊保留，未切换 BackgroundBlurDrawable 进程内方案——
注：现行实现本就经 ViewRootImpl 创建该 drawable，本轮未动其创建/配置路径）。

重要背景：v2.4 起大部分 Miuix 参数已落地（栏高/指示器/弹簧/阴影/描边），
v0.24.0 又冻结了小柠檬日常调校的默认值。本轮只补真正缺的项，
不回滚已调校定版的数值——逐项如下。

## 本轮改动

| 项 | 旧值 | 新值 | 代码位置 |
|---|---|---|---|
| 栏体材质混色（浅） | 单层 flat tint（用户调校默认 #FFFFFF×80%） | 在 tint 之上叠 puredThinGlass 三层：#05000000 DARKEN（表内 PlusDarker，Android 无此模式取最近似）/ #99FFFFFF SOFT_LIGHT / #66FFFFFF HARD_LIGHT | TgBarProbeModule.java `BLEND_LIGHT` + GlassDockDrawable.draw() blend veil |
| 栏体材质混色（深） | 单层 flat tint（#333333×65%） | 三层：#1A000000 DARKEN / #66565656 LUMINOSITY / #993F3F3F OVERLAY | 同上 `BLEND_DARK` |
| 混色隔离 | 无 | 玻璃面（模糊 drawable/回退面 + 混色层）画进 saveLayer，混合模式只作用于栏面，不污染胶囊外页面像素；API<29 跳过混色层回退旧观感 | GlassDockDrawable.draw() |
| 无 backdrop 回退面色 | 浅 #F9F9F9 / 深 #2E2E2E | Miuix surfaceContainer：浅 #FFFFFF / 深 #242424（§1.2/§1.5） | `SURFACE_LIGHT` / `SURFACE_DARK` |

## 核对后已对齐、无需改动（v2.4 已落地）

| 项 | Miuix 值 | 现值 | 位置 |
|---|---|---|---|
| 栏高 | 54dp | 54dp（可调，默认 54.0） | BAR_HEIGHT_DP / DEF_BAR_HEIGHT_DP_X10 |
| 左右边距 | 24dp（示例） | 24dp | EDGE_MARGIN_DP |
| 底部边距 | inset≤16→20dp 等分段规则 | 同规则，默认 20dp | miuixBottomTargetPx / DEF_BOTTOM_DP_X10 |
| 指示器高 | 48dp（上下内缩 3dp） | 48dp | LENS_HEIGHT_DP |
| 指示器水平外延 | 每侧 5dp | 5dp，且两端 clamp 留 7dp 缝不顶框（小柠檬要求，保留） | LENS_OVERHANG_DP / LENS_END_GAP_DP / spanFor |
| 背景模糊半径 | 20dp | 20dp（可调） | SYS_BLUR_DP / DEF_BLUR_DP_X10 |
| 阴影 | Float：黑 5%、≈8dp、无偏移 | 同（浅色系统玻璃 9%/10dp 为真机观感修正，保留） | GlassDockDrawable.draw() shadow |
| 描边 | 0.8dp 白 10% + 双向边缘光（主光白 50%浅/40%深） | 0.8dp 两遍近似，系统玻璃下按真机观感压到耳语级（5% / 19%·15% / 4%），保留 | GlassDockDrawable.draw() edge |
| 指示器弹簧 | 前缘 ζ0.7/0.4s(k≈247)、后缘 ζ0.75/0.5s(k≈158)、拖动 ζ1.0/0.15s(k≈1755) | 逐项相同 | SPRING_* |
| 指示器填充 | tint×浅6%/深12% | 已按官方真机采样改实：浅 #DCDCDC×67% / 深 #525252×67%（§8 结论，保留不回滚） | DEF_LENS_* |

## 有意不改（注明理由）

| 项 | Miuix 值 | 现值 | 理由 |
|---|---|---|---|
| 内容水平内边距 | 8dp | 4dp | 改 8dp 后指示器外延 5dp 使两端只剩 3dp 缝，违反「到两端留缝」既有要求（现 clamp 保证 7dp）；如要 8dp 需同步收窄指示器，属形态决策，待小柠檬定 |
| 图标 25dp / 标签 11dp | 25 / 11 | 微信原生 | 模块不重绘图标标签（参数表 §2 已注明只作参考） |
| 按压 alpha 0.6 / 指示器按压填充 浅16%/深26% | — | 无 | 需新增触摸监听挂到微信原生 tab 上，有干扰注入/点击的风险，超出「只改视觉参数」；如要做建议单独一轮真机验证 |
| squircle 连续角（Smoothing=1） | 全胶囊 squircle | 全胶囊圆角（半径=半高） | 模糊 drawable 圆角与自绘路径需同步换 superellipse，观感差小、回归面大，本轮不动 |
| shader 材质内参（§1.3 折射/边缘光/光向） | — | 无 | 需运行时 shader 管线，现架构给不了（参数表 §8.3 已定性） |
| 栏显隐弹簧/自模糊 18dp、tint tween 150ms | §1.6 | 现有显隐逻辑 | 动显隐属行为层，非纯视觉参数，本轮不动 |

## 验收提示（主号真机比对时看）

- 浅色：混色层应让栏面带灰阶乳感、压住背后彩色内容；若过灰/过闷，
  先调 BLEND_LIGHT 第 2/3 层 alpha，不要动用户 tint 默认值。
- 深色：Luminosity+Overlay 两层可能让栏面发灰发雾；若过雾，降第 3 层 alpha。
- saveLayer 每帧多一层离屏合成，注意滑动帧率；如掉帧可只在 sysDrawable
  存在时开层（回退面是静态渐变，混色收益小）。
- 本机无 Android SDK，未本地编译；javac 语法仅靠人工核对（BlendMode 为
  API 29+ 类，minSdk 26 设备靠 SDK_INT 守卫跳过，但类引用本身在
  API<29 上仅当执行到该分支才解析——守卫保证不执行）。

## 第二轮（小柠檬目检：指示器两端曲线与外框不平行）

根因：横向内缩 7dp ≠ 上下内缩 3dp，圆角中心错位。改均匀内缩同心：

| 项 | 旧值 | 新值 | 位置 |
|---|---|---|---|
| 指示器两端横向内缩 | 7dp | **3dp**（=上下内缩，指示器半径 24dp = 栏半高 27dp − 3dp，与外框同心平行） | LENS_END_GAP_DP / spanFor clamp |
| 指示器水平外延 | 5dp/侧 | **8dp/侧**（药丸更宽；两端仍被 clamp 收在 3dp 内缩） | LENS_OVERHANG_DP |
| tab 图标 | 微信原生 | 每 tab 最大 ImageView scale 1.15（纯变换，不动布局/命中；角标不缩放）**试版，风险：位图可能发糊、与标签/角标视觉拥挤，验收决定去留** | scaleTabIcons() |

> 更正：图标 scale 1.15 已按小柠檬决定撤掉（她觉得微信图标比挞控还大），第二轮只留指示器均匀 3dp 同心内缩 + 外延 8dp。

## 第三轮（指示器两端横向缝实测 7dp，未达 3dp）

根因：第二轮只改了 LENS_END_GAP_DP 常量，span 仍以 tab 网格为原点、
lens 视图只覆盖网格；两端 span 左边缘落在 lens 坐标负区（网格原点外 1dp），
被视图边界裁剪/原点取整吃掉，同心内缩没画出来，实测横向缝仍 7dp、
45° 缝约 0.3dp（圆心横向错位 4dp 的几何结果）。

改法：lens 视图改为覆盖整个 pill 矩形，span 以 pill 为原点绘制
（网格原点偏移 BAR_PADDING_DP 显式加上），两端 clamp 的 3dp 内缩
字面落画：横向=纵向=3dp，半径差恒 3dp，圆心重合。

## 第四轮（像素级定版）

cell 单位换算在真机上始终对不上（日志 inset +0.0341，公式应为负），
不再绕：端格静止时指示器外侧边直接钉 pillEdge ∓ 3dp*density 像素线，
动画中到达该线后 squash；圆角半径显式 = pillHeightPx/2 − 3dp*density；
新增 lensDiag 日志（cw/density/pillW/spanPx/gapPx/insetCells/target）。

## 第五轮（钉线改 lens 局部坐标 -1dp）

真机证实 lens 原点在 grid（pill 内缩 BAR_PADDING=4dp），第四轮钉 +3dp
落到 pill 上成 7dp。改钉 lens 局部坐标 -1dp（左）/ lensW+1dp（右）；
lens 改 LAYER_TYPE_NONE 防负坐标被硬件层裁剪（dock 本就 clipChildren=false）。
lensDiag 日志走 log()：tgbar-capsule.log（微信 externalFilesDir/TgBarProbe/ 与 filesDir/TgBarProbe/ 双写）+ logcat。

## 第六轮（pin 触发条件修正）

第五轮 pin 条件与 inset 比较，inset 为负时阈值越过末格、永不触发。
改按目标格判定（indTargetL<0.5 钉左、indTargetR>n-0.5 钉右）；
lensDiag 改走 indLog 并打全 cw/density/inset/oh/lensLeft/lensW/spanPx/pin 触发；
snap 日志加 cw/density/oh/inset 查 inset 符号之谜。

## 第七轮（pin 公式修正）

前六轮缝宽不动的真根因在构建：安装包缺 META-INF/xposed 三件套，
Vector 一直跑内存缓存旧代码（主号已补齐重装 v29 并确认新日志）。
第六轮实测 lensDiag 证实 lens 原点即 pill 左缘，未钉 spanL 本就是 3dp，
pin 多减了 BAR_PADDING 把左缘钉到框外 1dp。改 pinL=GAP*density（+8.7px），
pinR=lensW-pinL；判定与日志保留。后续构建务必确认 APK 含 META-INF/xposed 三文件。

## 第八轮（找回柔光玻璃，几何不动）

对照 v0.24.1 原版：玻璃感来自系统跨窗口模糊 drawable 直绘窗口画布
+ lens 硬件层。第一轮把栏面包进 saveLayer 离屏层做混色，模糊 drawable
在离屏层里失去背景采样，柔光变平；第五轮 lens 去硬件层雪上加霜。
改：去掉 saveLayer 直绘（回原版路径）、lens 恢复 LAYER_TYPE_HARDWARE、
三层混色 alpha 减半保通透（深浅两套保留）。pin/inset/半径/外延未动。

## 第九轮（仿参考图柔光质感，几何不动）

- 外框亮边：描边 0.8→1dp；sys 风格顶部高光 alpha 深 0x26→0x66（40%）、
  浅 0x30→0x59，底部回光 0x0A→0x14，基础带 0x0D→0x14，纵向渐变向两侧/底部渐隐。
- 栏体光泽 sheen：sys 弱化系数 0.35→0.8，顶部镜面光回来。
- 指示器柔光：填充下两层外扩半透明壳（alpha 0x26/0x14，光晕在 3dp 缝内渐隐）、
  上沿 1px 级白色高光描边（0x59）；填充纵向渐变沿用。
- 模糊机制不切换；深浅两套都有亮边（浅色白高光略弱）。

## 第十轮（整栏强高斯模糊）

小柠檬纠正：要整个胶囊底强模糊、底下文字不可辨，不是只选中块。
模糊默认 20→50dp，调参上限 45→80dp，生效半径下限 40dp
（防已存的 20dp 调参把强模糊顶掉）。依据：20dp 下聊天列表文字仍可辨，
50dp 约 2.5 倍半径，文字化成色块但保留背景色彩透光；验收以文字密集页截图为准，
太糊可往 40 档回调、还可辨往 60 档加（下限内调参即时生效）。
亮边/体积光/光晕与几何全保留，模糊机制不切换。

## 第十一轮（模糊顶到 80dp + 覆盖浓度）

50dp 实测文字仍隐约可辨。默认半径 80dp（上限档）、下限 60dp；
覆盖 alpha 深 65%→75%（0xBF）、浅 80%→85%（217），压背景对比，
目标文字轮廓化开但背景色彩仍透光、不成实心灰块。
注：已存调参的 tint alpha 若存在会覆盖新默认，验收时留意。

## 第十二轮（覆盖 alpha 兜底，进程内真模糊评估）

系统模糊半径已到 SurfaceFlinger 上限（145px 与 232px 截图无差别）。
进程内真模糊评估：旧 sampled glass（PixelCopy+CPU box blur）已在 v2.4.2
被移除，现代码无采样管线；盲重建捕获管线有闪烁/图标鬼影/性能风险，
且本号无真机验证条件，故本轮走兜底：覆盖 alpha 深 90%（0xE6）、浅 92%（235），
argbTint 加 alpha 下限防旧调参顶掉，配合 80dp 系统模糊压文字透光，
保留约 10% 背景色彩微透。若仍可辨，下一步再立项重建采样管线并真机验证。

## 第十三轮（收尾：去指示器外圈）

小柠檬验收第十二轮模糊（「就这样吧」），只去掉选中态外层那圈：
移除第九轮光晕壳与上沿高光描边，指示器只留填充（纵向微渐变保留）。
其余全不动。
