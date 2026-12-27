# Linux 0.1.0 双端验收

2026-12-27 · Kubuntu x86-64 · 合成数据 · [使用与构建](LINUX.md)

## 构建与回归

- 从 Android v0.3.1 的 a6b494c 分出工作树。首次目录迁移 1fd38a0 核验 78 项 JVM 以及 Android 13、16 各 53 项，共 184 项。[迁移 CI](https://github.com/pygojrc/notes/actions/runs/52055848348)。
- 0777704 提取 shared/core。保留 Android Room schema 3、Kotlin 2.2.20、包名、versionCode 4 和签名配置。未发布新 APK。
- [Android CI #20](https://github.com/pygojrc/notes/actions/runs/52058441390) 对应 c67857d。78 项 JVM 含共享 63 项，本地 API 33、36 各 54 项，含跨端恢复。启动器保存、强停重开、模拟器测试签名重装后读取通过。Debug 和 Release lint 各 0 错误、27 警告。合并清单离线和备份规则检查通过。没有在用户手机执行。
- [Linux CI #3](https://github.com/pygojrc/notes/actions/runs/52059467243) 对应 ba7885e。Linux 独立 Gradle 工程，Compose Desktop 1.9.1。取消 Android SDK 环境变量后本地 clean，63 项共享和 14 项桌面测试通过。两端共享测试仅计一次，合计 200 项。

## 数据与桌面

[Android 16 实际导出](../shared/fixtures/README.md)含 12 篇笔记、5 个目录、4 条历史、9 个附件。含历史独占附件、标签、回收站、JPEG、PNG、两种 WebP、WAV、笔迹及思维树。便携与 deb 运行时实际解码并往返，对比解压后快照、清单、全部附件共 11 项。另一路由桌面修改一篇标题后，Android 16 恢复并再次导出，11 项逐字节匹配。测试还覆盖中文短查询、大小写、字面百分号和下划线、甲🐟乙 的 UTF-16 样式偏移。

子进程在发布附件后、数据库提交前 halt(73)。重新打开保留原库，清理未提交附件并成功重试。测试覆盖损坏备份与事务失败。未模拟物理断电或实际磁盘损坏。

隔离 X11 窗口验证 Fcitx5 Rime 中文输入和 SQLite 保存。实点粗体曾丢选区，已补测试并修复。跨进程拖入图片曾被渲染层拦截，已修正。Java Sound 用 ALSA null 和合成 WAV 测试，未录制用户环境。未验证真实声卡、原生 Wayland、GNOME、Manjaro 真机和各桌面通知投递。

安装测试使用独立 dpkg 和 pacman 根目录、宿主机 Java 及库，略过空根的依赖解析。由同版 PKGBUILD 和便携包制作 Arch 测试包。实际安装后执行校验并卸载，未改动宿主机软件。发布任务另行制作 Arch 包并比对启动器和库文件。

## 第 3 次构建的发布候选

下载 Actions 产物 17956410098，核对外层 ZIP SHA-256 为 5bc67cbd5f8ff9b9a5b2f5cb63f0c3bd3bffb1cd258254f439f9cf041bcbf1e6。内部校验和全部一致。使用该便携包实测跨窗口拖入 PNG，COPY 成功，预览出现并显示已保存。strace 观察启动与拖入期间 connect、sendto，没有 IPv4 或 IPv6 目标。此观测仅覆盖上述操作。

KDE Wayland 会话经 XWayland 启动空库，新进程至可见窗口 1016 毫秒，12 秒时 RSS 258100 KiB。单次测量，未清理内核文件缓存。便携包 32778100 字节，解包后表观大小 34613495 字节，deb 32686254 字节。体积不含系统 JRE。去除非目标平台 SQLite 本地库前约 45 MiB。以[发布页](https://github.com/pygojrc/notes/releases/tag/linux-v0.1.0)的 SHA256SUMS 核对下载。
