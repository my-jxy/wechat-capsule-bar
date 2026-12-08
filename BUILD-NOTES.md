# TgBarProbe v0.24.0 公开发布记录（2026-12-08）

## 2026-12-08 晚间同版修订（版本号不变，仍 0.24.0 / code 25）

- **默认关闭渐变**（作者本人观感定案）：DEF_GRADIENT_ON 1→0，
  方向/强度默认值保留。新 APK MD5 f4d49379cb78966ba6412cd92e7e2652。
- **小窗（自由窗口）修复**：几何跟随窗口尺寸重算；底栏改为按内容行
  居中（小窗里底栏盒子会因底部小横条的 72px 插图变高、内容贴顶，
  按盒子居中会让图标顶出胶囊）；dock 内部密度改为可刷新、统一到
  窗口自身 configuration。根因与自验数据见内部存档 v2.4.11/BUILD-NOTES.md。
- Release 的 APK 资产与说明暂未替换，待确认。

---



小柠檬 16:11 拍板提前发布（原定 12-10 复核）；16:13 改定案：
版本号不编 1.0.0，发布版为 **v0.24.0**（versionName 0.24.0 /
versionCode 25，与内部 0.24 同源、诚实标开发版）。

## 发布构建

- 源码 = v2.4.10 定版，仅做公开化最小编辑：Manifest 版本号、
  设置页关于行版本文案、「小柠檬」字样与内部存档引用注释
  改为中性表述、固化默认值注释改写。功能与默认值零变化。
- 公司电脑 `~/weixin/tgbar-probe-build/release-0.24.0/` 构建
  （工具链 JDK_HOME/ANDROID_SDK 指向 ~/xuniping/mika-build），
  产物 TgBarProbe-v0.24.0.apk，74,352 字节，
  MD5 8f4fec006c4d4325a2d833fc3808e252，签名证书 SHA-256
  ae0f3a0a… 与历版一致。（中途误建的 release-1.0.0 目录只是
  probe 的原样拷贝、从未构建出 1.0.0 APK，已删除。）

## 装机验证（2026-12-08 16:15）

- 施工前 prefs 整表备份至手机 /data/local/tmp/
  tgbar_settings-v0240-backup.xml（MD5 56a3ef12…）。
- adb install -r --no-incremental 成功；dumpsys 核实
  versionCode=25 / versionName=0.24.0。
- 装后 prefs MD5 仍 56a3ef12…，与备份逐字一致——她的值、
  收藏、锁定分毫未动；设置页实机截图复核：几何读数
  54/24/20/48dp、描边/阴影 100%、关于行「版本 v0.24.0」。
- adbd 已停、岛收尾「验完了随便动」、息屏未动。

## GitHub 发布

- 仓库：https://github.com/my-jxy/wechat-capsule-bar（公开，
  PAT 建仓；description 与 topics[lsposed/xposed/wechat/
  android] 已设）。
- 仓内 13 个文件：源码 4 个 Java、AndroidManifest.xml、
  META-INF/xposed 三件、build.sh、tools/libxposed-api-102.jar、
  README.md、LICENSE(MIT, © 2026 my-jxy)、.gitignore。
  自查：无 APK（走 Release 资产）、无 prefs 存档、无截图、
  无 current-values.txt、无 keystore、无 1.0.0 字样。
- Release v0.24.0（标 prerelease，开发版口径）：
  https://github.com/my-jxy/wechat-capsule-bar/releases/tag/v0.24.0
  资产 TgBarProbe-v0.24.0.apk（74,352 字节）已上传核对。

## 遗留

- 12-10 的一次性复核 cron（tgbar-github-release-check）前提
  已被本次提前发布取代，建议主聊天侧删除，免得到期重复问。
