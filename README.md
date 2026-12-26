# 岛笺

适用于 Android 10 及以上的本地笔记。用一张卡片记下想法，把待办、段落和图片放在一起。应用可在飞行模式下使用，无需账户。界面与代码独立设计，不依赖 MIUI 私有组件。

<p>
  <img src="docs/screens/cards.png" alt="浅色卡片和文件夹筛选" width="31%">
  <img src="docs/screens/editor.png" alt="富文本段落和可勾选清单" width="31%">
  <img src="docs/screens/list-dark.png" alt="深色列表和已更新的清单进度" width="31%">
</p>

上图为 Android 16 模拟器上的预览版实拍，示例内容均为测试数据。

## 试用 0.2.0

在 [GitHub Actions](https://github.com/pygojrc/notes/actions/workflows/android.yml) 打开最近一次通过的代码构建，下载 `islan-notes-apks-<提交号>`。解压后选择 **`preview/app-preview.apk`**，这是开启代码及资源压缩的可安装测试版。`debug` 用于开发，`androidTest` 包需配合相应的 debug 主包。

三个变体拥有各自的数据目录。预览版使用调试签名，临时 CI 环境的签名可能随构建变化。换包、换签名或卸载前，务必先完整备份并妥善保管文件。正式版未配置发布签名。

## 记录与整理

- 点「写笔记」，直接写标题或正文。底栏可以新增清单项、从本地插图、分段、加粗、倾斜、加下划线、撤销或重做。选中文字后切换格式，点图片可以放大查看。
- 顶栏显示保存进度。出现「未保存」时保留编辑页，检查剩余空间或内容长度，再点「重试」。等待「已保存」再结束进程。正在保存时强杀或断电可能丢失最后一段未提交的输入。
- 重新打开已有笔记并首次修改内容会保留一份旧版本。点顶栏历史图标可恢复，当前内容也会进入历史。撤销和重做只在当前编辑会话内保留。
- 首页可切换卡片与列表。搜索当前范围的标题或正文，支持中文任意片段。搜索框右边可按最近修改、最近创建或标题排序。长按卡片进入多选，用「批量管理」统一置顶、涂色或归档。
- 左上角打开文件夹、归档和回收站。删除文件夹会保留其中的笔记。回收站不会定期清空，恢复会保留原来的归档状态。确认永久删除后，相关历史也会移除。
- 编辑时点铃铛设置本地提醒。打开系统通知权限后才能收到通知，省电策略可能造成延迟。桌面小组件可以直接打开应用或新建笔记。两者均采用固定文案。
- 右上角「设置」支持跟随系统、浅色、深色和应用锁。启用应用锁后，应用退到后台再打开需要生物识别或设备凭据。更改锁屏设置前请保留可用的系统验证方式。

## 备份和恢复

「设置 → 完整备份」会将笔记、文件夹、归档、回收站、历史和图片打包到**未加密的 ZIP**。例如可以选择本机「下载」目录。写完后应用会回读校验。若提示失败，保留原有备份，另选文件名或目录重试。

「设置 → 恢复备份」先校验文件，再展示计数。**确认后会整体替换本机内容**，需要保留的内容应先另存完整备份。只恢复来源可信的文件。应用锁、权限、外观等设备设置不随文件迁移。

「导出 Markdown」用于阅读和迁出，包含当前笔记、归档及相关图片。解压后保持图片目录相对位置。若要导回岛笺，使用完整备份。单篇和整库都有容量边界，详见[文件格式与上限](docs/FORMAT.md)。整库超过备份上限时会报错，建议在达到上限前定期备份。

## 离线与隐私边界

应用数据存放在私有目录。应用锁保护界面，存储依赖 Android 沙箱和设备保护，没有额外的数据库口令。应用不申请网络或广泛存储权限，无广告、统计、云同步、远程配置或联网 AI。已禁用自动备份，设置云备份和设备传输排除规则。

选择文件时请求本机内容并限制系统提供者。不同厂商可能使用其他提供者，此时可先将文件放入系统「下载」目录。应用无法约束输入法、系统选择器、系统迁移工具、文件管理器及用户后续对导出文件的操作。构建机首次下载依赖和 CI 上传测试包需要网络。

## 从源码构建

使用 JDK 21、Android SDK Platform 36、Build Tools 35.0.0 和 36.0.0、Platform Tools、最新版 Command-line Tools、Python 3，设置好 `ANDROID_HOME`。Gradle Wrapper 随仓库提供。在项目根目录执行以下命令。

```sh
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

## 工程入口

[架构与数据契约](docs/ARCHITECTURE.md) · [验收断言](docs/ACCEPTANCE.md) · [实测结果与限制](docs/VERIFICATION.md) · [工作记录](.agents/status/) · [文档索引](.agents/docs/meta.md) · [许可证](LICENSE)

绘画、录音和离线 OCR 留待后续版本评估。

文档 versionCode 1 · 更新 2026-12-27 04:32:30 +08:00 · Git 核验基线 aadc928 · 关联 Android 0.2.0
