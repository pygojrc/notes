# 小鱼笔记 Linux 0.1.3

[笔触与工具图标](LINUX_013.md) ·
[涂鸦操作与验收记录](LINUX_012.md)

[下载页面](https://github.com/pygojrc/notes/releases/tag/linux-v0.1.3) · [Android 0.3.1](PATCH_031.md) · [备份格式](FORMAT.md) · [合成样本](../shared/fixtures/README.md)

## 安装

支持目标为 x86-64、glibc 和 Java 17 及以上的桌面运行环境。使用图形版 JRE、常规中文字体、可用的 X11 或 XWayland。需要录音时请检查系统声音权限。通知使用 notify-send。首次安装系统依赖、构建或下载需要网络。笔记功能在本机运行，不连接服务，不需要登录。

把安装文件和 SHA256SUMS 放入同一目录。只下载部分文件时运行 `sha256sum --ignore-missing -c SHA256SUMS`，确认目标文件为 OK。

- Kubuntu、Ubuntu、Debian 可运行 `sudo apt install ./xiaoyu-notes_0.1.3-1_amd64.deb`，从应用菜单启动。卸载使用 `sudo apt remove xiaoyu-notes`。
- Manjaro、Arch 可运行 `sudo pacman -U ./xiaoyu-notes-0.1.3-1-x86_64.pkg.tar.zst`。保留系统包验证策略，系统拒绝本地包时可使用下一种方式或便携版。卸载使用 `sudo pacman -R xiaoyu-notes`。
- 独立构建 Arch 包时，将同一版本的 PKGBUILD 和便携压缩包放在空目录。检查脚本后用普通用户运行 `makepkg -si`。脚本会核对压缩包的 SHA-256。
- 便携版需本机已安装 Java。在空目录运行 `tar -xf xiaoyu-notes-0.1.3-linux-x86_64.tar.xz`，再运行 `./xiaoyu-notes-0.1.3/xiaoyu-notes`。数据位置与系统安装版相同。

程序包不含签名私钥或 Android 安装包。校验和用于核对文件完整性，并非独立签名。卸载软件保留用户数据。多份安装共享一个数据目录，同时只允许一个写入进程。

## KDE、缩放和中文输入

在应用菜单的办公分类中打开「小鱼笔记」。启动器依次检查 JAVA_HOME、PATH 和系统 JVM，跳过低于 17 或缺少 X11 图形库的版本。重复启动会请求现有窗口恢复，是否切换焦点由窗口管理器决定。升级前请保存并退出旧窗口。

布局自动参考 KDE 屏幕和 XWayland 的坐标尺寸。若桌面已放大 X11 窗口，则不再重复放大。无法读取屏幕信息时参考 Xft.dpi 和 JVM 的原生比例。更改显示器配置后可重新聚焦或重启程序。未更改系统设置。

Fcitx5 用户应从安装的菜单入口或便携包中的 xiaoyu-notes 启动，使用桌面原有的输入法切换键。使用 Fcitx XIM 环境且本地 Fcitx5 服务可用时，启动器使用 Python 3 和 PyGObject 连接当前桌面会话。仅本应用文本焦点内的输入事件和光标矩形交给系统输入法，未提交拼音由候选面板呈现。笔记内容不会发送给外部服务。第三方输入法自身行为由其配置决定。其他环境沿用 Java 原有输入方式。

## 使用

- 左栏切换文件夹、未分类、收藏、归档、标签和回收站。进入目录后再建文件夹即可创建下级。拖动分栏边界调整宽度。左下切换深色。
- 中栏支持字面子串搜索。Ctrl+F 定位搜索框，Ctrl+N 新建，Ctrl+S 保存，Ctrl+B 打开备份入口。编辑停止约 340 毫秒后自动保存。未保存或失败时保留编辑内容，请先重试。突然退出可能丢失尚未提交的输入。
- 在右栏选中文字可切换粗体、斜体和下划线。可以添加段落、清单，选择或拖入本地图片。工具栏较窄时可横向滚动。涂鸦点完成后保存，再点预览继续编辑。未点完成的涂鸦不会写入笔记。
- 录音需主动点击开始。窗口失焦暂停，可继续或插入，播放条点波形定位。临时录音留在本地草稿目录，插入后才会进入备份。无麦克风时其余功能可独立使用。
- 在空白正文选择「创建思维笔记」。大纲和导图共用同一树，点节点后编辑，使用同级、子级、缩进、提升与上下移动整理顺序。PNG 导出包含折叠节点，长标题缩略显示。完整文字保留在 Markdown 和备份中。
- 「更多」可置顶、归档、移入回收站或设置 10 分钟后提醒。提醒需要应用处于运行状态和系统通知服务，通知只显示通用提示。删除回收站中的笔记会同时删除关联历史，操作不可撤销。

## 跨端迁移与存储

**先为目标端做完整备份。恢复会替换整个笔记库，不能合并。** 在来源端选择「完整备份」，将明文 ZIP 复制到目标设备的本地目录。Android 从设置恢复，Linux 从左下「备份与恢复」打开 ZIP。核对笔记、历史、目录、附件数量后再确认。迁移后检查内容并妥善保留旧备份。Markdown ZIP 仅用于阅读与二次编辑。设备主题、分栏宽度、锁屏设置、未提交草稿不参与迁移。

桌面应用使用 XDG_DATA_HOME 下的 xiaoyu-notes，默认位于 ~/.local/share/xiaoyu-notes。数据库 notes.db 使用 SQLite WAL 和 FULL 同步，保存各模型的规范 JSON。blobs 保存按 SHA-256 寻址的不可变附件。进程独占数据目录，文件按当前账户权限隔离，无数据库加密或桌面应用锁。系统输入法、文件选择器、通知及用户选择的挂载点受各自的系统设置约束。请使用本机磁盘。

恢复按公共 Archive 规则解包到独立 staging。Skia 负责实际解码 PNG、JPEG 和 WebP，保存原始字节。校验笔迹、WAV 和文档引用后，先持久化恢复日志，再发布附件，最后用单次 SQLite 事务替换全部记录。失败或重新打开时，以已提交快照及历史的引用集合清理日志中的孤立文件。未列入日志的文件不因恢复失败被删除。

## 独立构建和复验

在仓库根目录使用 JDK 21、Python 3、GNU tar、xz、dpkg-deb 和常规 Linux 构建工具。两个工程各自提供 Gradle Wrapper，均引用同一个 shared/core。Linux 不加载 Android 插件。已缓存依赖后可在 Gradle 命令中使用 --offline。

```sh
cd linux
unset ANDROID_HOME ANDROID_SDK_ROOT
./gradlew clean :core:test :test installDist
./packaging/build.sh
./packaging/verify.sh
```

打包结果位于 linux/build/release。StoreTest 会额外生成 linux/build/linux-edited.zip。重新打开一个配置了 Android SDK 的终端，在仓库根目录执行下列命令，只使用全新临时模拟器。

```sh
cd android
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/emulator_test.py --api 36 --port 5594 --from-linux
```

[实际测试及局限](LINUX_011.md)
