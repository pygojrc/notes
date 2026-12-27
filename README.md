# 小鱼笔记

<img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="小鱼笔记图标" width="88">

适用于 Android 10 及以上和 Linux x86-64 的本地笔记。同一篇笔记可以包含文字、待办、图片、可编辑的涂鸦和多段录音。也可以单独创建思维笔记，在大纲和导图间切换。支持飞行模式，无需账户。界面与代码独立设计，不依赖 MIUI 私有组件。

## Linux 0.1.3

[Debian / Ubuntu](https://github.com/pygojrc/notes/releases/download/linux-v0.1.3/xiaoyu-notes_0.1.3-1_amd64.deb) · [Manjaro / Arch](https://github.com/pygojrc/notes/releases/download/linux-v0.1.3/xiaoyu-notes-0.1.3-1-x86_64.pkg.tar.zst) · [便携版](https://github.com/pygojrc/notes/releases/download/linux-v0.1.3/xiaoyu-notes-0.1.3-linux-x86_64.tar.xz) · [PKGBUILD 与 SHA256SUMS](https://github.com/pygojrc/notes/releases/tag/linux-v0.1.3)

涂鸦工具增加图标、七种颜色和实时笔样。相同颜色和粗细下也能看出铅笔、钢笔、荧光笔和柔边画笔的区别。[笔触对照与实测](docs/LINUX_013.md)

需桌面版 Java 17 或更高版本。请先阅读[安装、操作、构建与迁移](docs/LINUX.md)及[测试记录](docs/LINUX_VALIDATION.md)。两端共用同一套 Kotlin 核心，可通过本地 ZIP 互换笔记。备份是明文，恢复会替换整个目标库，请先分别备份。两端不会自动同步。

## Android 0.3.1

<p>
  <img src="docs/screens/mixed.png" alt="清单、波形和手绘帐篷混排" width="24%">
  <img src="docs/screens/ink.png" alt="点阵画布与四种笔触" width="24%">
  <img src="docs/screens/map.png" alt="海岛漫游的思维导图" width="24%">
  <img src="docs/screens/outline.png" alt="同一篇思维笔记的大纲" width="24%">
</p>

截图来自更名前的 Android 16 模拟器 0.3.0 预览构建。文案与音频为合成测试样本，涂鸦通过画布操作生成。

## 安装小鱼笔记

[下载 Android 预览版 APK](https://github.com/pygojrc/notes/releases/download/v0.3.1/xiaoyu-notes-v0.3.1-preview.apk) · [v0.3.1 发布说明](https://github.com/pygojrc/notes/releases/tag/v0.3.1) · [迁移与实测记录](docs/PATCH_031.md)

版本为 0.3.1（版本码 4），最低支持 Android 10，安装包大小为 4,402,867 字节。预览包使用本机已有的调试签名。其他电脑或 CI 单独构建的 APK 可能使用不同证书，无法保证可以相互覆盖。下载后可核对 SHA-256。

```text
0aae9d3d908efaa5e6114d49f3410ffd25a05f04f1cc5221462b7526279afd88
```

### 从小鱼笔记 0.3.0 更新

保留现有应用。先到「设置 → 完整备份」另存 ZIP，再安装此页 APK，按 Android 的提示更新。公开版使用相同包名与调试签名。自行构建的版本可能签名不同，遇到冲突请保留原应用。旧版下载仍可用，系统通常拒绝直接降级。

### 从岛笺迁移

小鱼笔记 `dev.xiaoyu.notes.preview` 和[岛笺 0.2.0](https://github.com/pygojrc/notes/releases/tag/v0.2.0) `dev.islan.notes.preview` 可以同时安装。**不需要卸载岛笺。** 两款应用各自保存数据，安装后不会自动读取旧笔记。

1. 在岛笺里等到「已保存」，打开「设置 → 完整备份」，把 ZIP 存到可信的本地目录。保留旧应用和这份备份。
2. 安装小鱼笔记。如果小鱼笔记里已经有内容，请先另存一份完整备份。**恢复会整体替换小鱼笔记的内容。**
3. 在小鱼笔记打开「设置 → 恢复备份」，选中岛笺导出的 ZIP，核对数量，再点「替换并恢复」。
4. 核对笔记、文件夹、图片、历史和回收站。另行设置应用锁和权限。以后两边的改动互不影响，不会同步。

备份 ZIP 是明文文件，请妥善保管。新功能产生的 v2 格式无法导回岛笺 0.2.0。

**如果岛笺中有图片且备份恢复失败**，请保留原版及原始数据。Android 13 上复现过旧版首个附件压缩错误。见[旧版图片备份排查](docs/XIAOYU_RELEASE.md#旧版图片备份排查)，其中有经过测试的重新导出办法。小鱼笔记已修复相同写入问题。

## 新的编辑方式

- 在编辑页点画笔，选择铅笔、钢笔、荧光笔或柔边画笔，调节颜色与粗细。使用橡皮、撤销或重做修改笔迹。点「完成」插入预览。点预览或「继续涂鸦」重新打开笔迹。
- 点波形图标打开底部录音栏，点「开始录音」才会请求麦克风权限。可暂停、继续、试听和插入。点波形可定位，点播放键可暂停或继续。失去音频焦点或离开前台会停止采集，需要手动继续。拒绝权限后仍可使用其余功能。录音仅存本机，无转写。
- 点首页右下角加号，在标题和时间下方选「创建思维笔记」，再编辑中心主题。已有正文或附件时不会显示切换按钮，避免覆盖内容。进入导图后，用底栏增加子级或同级。切换「大纲」可拖动行尾手柄，使用缩进、减少缩进和折叠。导图可平移、缩放、长按拖排。点「导出」单独保存 PNG 或 Markdown，包含已折叠的节点。超大画布可改用 Markdown。
- 底部工具栏在窄屏上可左右滑动。涂鸦和录音的未完成草稿留在设备本地，返回对应工具可以找回。备份前请先完成插入并等到「已保存」。

## 记录与整理

- 点右下角加号，直接写标题或正文。底栏可以新增清单项、从本地插图、分段、加粗、倾斜、加下划线、撤销或重做。选中文字后切换格式，点图片可以放大查看。
- 顶栏显示保存进度。出现「未保存」时保留编辑页，检查剩余空间或内容长度，再点「重试」。等待「已保存」再结束进程。正在保存时强杀或断电可能丢失最后一段未提交的输入。
- 重新打开已有笔记并首次修改内容会保留一份旧版本。点顶栏历史图标可恢复，当前内容也会进入历史。撤销和重做只在当前编辑会话内保留。
- 首页可切换卡片与列表。搜索当前范围的标题或正文，支持中文任意片段。搜索框右侧的漏斗可组合筛选收藏、未分类、标签和内容类型。排序支持最近使用、最近修改、最近创建和标题。点「笔记选项」管理收藏与标签。长按卡片进入多选，批量移动、添加标签、置顶、涂色或归档。
- 左上角打开文件夹、归档和回收站。点文件夹旁的加号可新建子目录。删除文件夹时直接子目录移到顶层，其中的笔记移出分类并保留。回收站不会定期清空，恢复会保留原来的归档状态。确认永久删除后，相关历史也会移除。
- 编辑时点铃铛设置本地提醒。打开系统通知权限后才能收到通知，省电策略可能造成延迟。桌面小组件可以直接打开应用或新建笔记。两者均采用固定文案。
- 右上角「设置」支持跟随系统、浅色、深色和应用锁。启用应用锁后，应用退到后台再打开需要生物识别或设备凭据。更改锁屏设置前请保留可用的系统验证方式。

## 备份和恢复

「设置 → 完整备份」会将笔记、文件夹、归档、回收站、历史、图片、笔迹原稿、预览和录音打包到**未加密的 ZIP**。例如可以选择本机「下载」目录。写完后应用会回读校验。若提示失败，保留原有备份，另选文件名或目录重试。

「设置 → 恢复备份」先校验文件，再展示计数。**确认后会整体替换本机内容**，需要保留的内容应先另存完整备份。只恢复来源可信的文件。应用锁、权限、外观等设备设置不随文件迁移。

「导出 Markdown」用于阅读和迁出，包含当前笔记、归档、相关图片、涂鸦预览和音频。解压后保持图片和音频目录相对位置。若要导回小鱼笔记，使用完整备份。单篇和整库都有容量边界，详见[文件格式与上限](docs/FORMAT.md)。整库超过备份上限时会报错，建议在达到上限前定期备份。

## 离线与隐私边界

应用数据存放在私有目录。应用锁保护界面，存储依赖 Android 沙箱和设备保护，没有额外的数据库口令。应用不申请网络或广泛存储权限，无广告、统计、云同步、远程配置或联网 AI。已禁用自动备份，设置云备份和设备传输排除规则。

选择文件时请求本机内容并限制系统提供者。不同厂商可能使用其他提供者，此时可先将文件放入系统「下载」目录。应用无法约束输入法、系统选择器、系统迁移工具、文件管理器及用户后续对导出文件的操作。构建机首次下载依赖和 CI 上传报告需要网络。

## 从源码构建 Android

使用 JDK 17 或 21、Android SDK Platform 36、Build Tools 35.0.0 和 36.0.0、Platform Tools、最新版 Command-line Tools、Python 3，设置好 `ANDROID_HOME`。Gradle Wrapper 随仓库提供。在项目根目录执行以下命令。

```sh
cd android
./gradlew :app:assemblePreview
```

输出为 `app/build/outputs/apk/preview/app-preview.apk`。如需复查全部构建与离线权限，请依次运行以下命令。已缓存依赖时可在 `./gradlew` 后添加 `--offline`。

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:lintRelease \
  :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:assemblePreview
python3 tools/check_offline.py
```

设备回归还需支持虚拟化的主机、Android Emulator 及 API 33、36 的 `google_apis;x86_64` 系统镜像。脚本为每次测试创建独立 AVD，校验身份后切到飞行模式，运行 instrumentation，再经启动器输入、强停、重开和同签覆盖安装。端口占用时会退出，不会选择已连接的手机。

```sh
python3 tools/emulator_test.py --api 33 --port 5588
python3 tools/emulator_test.py --api 36 --port 5590
```

在两台全新模拟器上复测从旧预览包到新预览包的完整迁移。先执行上方预览版构建，并把 [0.2.0 公开 APK](https://github.com/pygojrc/notes/releases/download/v0.2.0/islan-notes-v0.2.0-preview.apk) 放到指定位置。脚本核对旧包摘要后自建合成样本，经系统文件选择器操作，不需要用户笔记。

```sh
python3 tools/emulator_test.py --api 33 --port 5592 --migrate-from .local/islan-notes-v0.2.0-preview.apk
python3 tools/emulator_test.py --api 36 --port 5594 --migrate-from .local/islan-notes-v0.2.0-preview.apk
```

## 工程入口

[架构与数据契约](docs/ARCHITECTURE.md) · [验收断言](docs/ACCEPTANCE.md) · [0.3 契约](docs/ISLAN_03.md) · [实测结果与限制](docs/PATCH_031.md) · [工作记录](.agents/status/) · [文档索引](.agents/docs/meta.md) · [许可证](LICENSE)

离线 OCR 尚未实现。

文档 versionCode 4 · 更新 2026-12-27 07:08:27 +08:00 · Git 核验基线 ee1d23c · 关联 Android 0.3.1
