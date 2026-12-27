import hashlib
import json
from pathlib import Path
import re
import tempfile
import uuid
import xml.etree.ElementTree as ET
import zipfile

LEGACY = "dev.islan.notes.preview"
CURRENT = "dev.xiaoyu.notes.preview"
PUBLIC_SHA256 = "ba11aa88b7a65a4d00c12a9b5c49d4fbab5bf72dbed1261e65791d5a0b6c99c1"
DOWNLOAD = "/sdcard/Download"
TITLE = "去海边看鱼"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def fixture(path):
    def encode(data):
        return json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode()

    def uid(n):
        return str(uuid.UUID(int=n))

    def block(n, text="", kind="TEXT", blob=None, marks=None):
        return dict(id=uid(n), kind=kind, text=text, marks=marks or [], checked=kind == "CHECK", hash=blob)

    def doc(*blocks):
        return dict(version=1, blocks=list(blocks))

    def note(n, title, body, trash=False):
        return dict(id=uid(n), title=title, document=body, folderId=uid(1), color=3, pinned=not trash,
                    archived=False, createdAt=now-5000, updatedAt=now, deletedAt=now if trash else None, reminderAt=None)

    now = 1735689600000
    png = Path("app/src/main/res/mipmap-mdpi/ic_launcher.png").read_bytes()
    small = Path("docs/migration.png").read_bytes()
    key = digest(png)
    if len(small) > 500 or digest(small) >= key:
        raise ValueError("旧包兼容样本必须先导出小图")
    body = doc(block(10, "带上小鱼图鉴", marks=[dict(style="BOLD", start=0, end=2)]),
               block(11, "检查背包", "CHECK"), block(12, kind="IMAGE", blob=key),
               block(15, kind="IMAGE", blob=digest(small)))
    data = encode(dict(notes=[note(2, TITLE, body), note(3, "回收站示例", doc(block(13, "保留原文")), True)],
                       folders=[dict(id=uid(1), name="海边")],
                       history=[dict(id=uid(4), noteId=uid(2), title="海边", document=doc(block(14, "早起")),
                                     savedAt=now-1000)],
                       blobs=[dict(hash=digest(b), size=len(b), mime="image/png") for b in (small, png)]))
    manifest = encode(dict(format="islan-notes", version=1, snapshotSha256=digest(data)))
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("manifest.json", manifest)
        archive.writestr("snapshot.json", data)
        archive.writestr("blobs/" + digest(small), small)
        archive.writestr("blobs/" + key, png)


def contents(path):
    with zipfile.ZipFile(path) as archive:
        if len(archive.namelist()) != 4:
            raise ValueError("备份条目数量变化")
        data = {entry: archive.read(entry) for entry in archive.namelist()}
    snapshot = data["snapshot.json"]
    if json.loads(data["manifest.json"]) != dict(format="islan-notes", version=1, snapshotSha256=digest(snapshot)):
        raise ValueError("旧备份格式或快照摘要改变")
    for item in json.loads(snapshot)["blobs"]:
        image = data["blobs/" + item["hash"]]
        if item["size"] != len(image) or digest(image) != item["hash"]:
            raise ValueError("附件不完整")
    print(path.name, "snapshot", digest(snapshot))
    return data


def verify_migration(device, install, launcher, wait_for, legacy, preview):
    def version(package, code):
        details = device("shell", "dumpsys", "package", package)
        name = {2: "0.2.0", 4: "0.3.1"}[code]
        if f"versionName={name}" not in details or f"versionCode={code} " not in details:
            raise RuntimeError("预览包版本或包名不符")
        print(package, f"versionCode={code} versionName={name}")
        return details

    def ui():
        xml = device("exec-out", "uiautomator", "dump", "/dev/tty", timeout=20)
        if "<hierarchy" not in xml or "</hierarchy>" not in xml:
            return []
        return list(ET.fromstring(xml[xml.index("<hierarchy"):xml.index("</hierarchy>") + 12]).iter("node"))

    def find(package, label, prefix=False, resource=False):
        def match():
            for element in ui():
                if not element.get("package", "").endswith(package):
                    continue
                if resource:
                    if element.get("resource-id", "").endswith(":id/" + label):
                        return element.get("bounds")
                    continue
                for field in ("text", "content-desc"):
                    value = element.get(field, "").casefold()
                    if value == label.casefold() or prefix and value.startswith(label.casefold()):
                        return element.get("bounds")

        try:
            return wait_for(match, 50)
        except TimeoutError as error:
            print([(e.get("package"), e.get("text"), e.get("content-desc")) for e in ui()
                   if e.get("text") or e.get("content-desc")][:28])
            raise RuntimeError(f"未找到 {package} {label}") from error

    def tap(package, label, **options):
        box = find(package, label, **options)
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", box))
        device("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
        print("点击", label)

    def restore(package, name):
        tap(package, "设置")
        tap(package, "恢复备份")
        tap(".documentsui", name, prefix=True)
        tap(package, "替换并恢复")
        find(package, TITLE)

    def export(package, prefix, output):
        def files():
            return {f for f in device("shell", "ls", "-1", DOWNLOAD).splitlines()
                    if f.startswith(prefix) and f.endswith(".zip")}

        before = files()
        tap(package, "设置")
        tap(package, "完整备份")
        tap(".documentsui", "Save")
        find(package, TITLE)
        name, = wait_for(lambda: files() - before, 15)
        remote = f"{DOWNLOAD}/{name}"
        device("pull", remote, str(output))
        remote_digest = device("shell", "sha256sum", remote).split()[0]
        if digest(output.read_bytes()) != remote_digest:
            raise RuntimeError("设备文件与本机副本不符")
        print(name, output.stat().st_size, remote_digest)
        return contents(output)

    if digest(legacy.read_bytes()) != PUBLIC_SHA256:
        raise ValueError("需要 v0.2.0 公开预览 APK")
    print("v0.3.1 preview SHA-256", digest(preview.read_bytes()))
    with tempfile.TemporaryDirectory(dir=".local", prefix="xymigrate-") as directory:
        work = Path(directory)
        sample = work / "XyTest.zip"
        fixture(sample)
        original = contents(sample)
        install(legacy)
        version(LEGACY, 2)
        device("push", str(sample), f"{DOWNLOAD}/{sample.name}")
        device("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
               "-d", f"file://{DOWNLOAD}/{sample.name}")
        launcher(LEGACY)
        restore(LEGACY, "XyTest")
        actual = export(LEGACY, "岛笺备份-", work / "old.zip")
        if actual != original:
            raise RuntimeError("旧包导出内容与测试数据不一致")
        device("shell", "am", "force-stop", LEGACY)
        install(preview)
        version(LEGACY, 2)
        version(CURRENT, 4)
        launcher(CURRENT)
        restore(CURRENT, "岛笺备份-")
        device("shell", "am", "force-stop", CURRENT)
        launcher(CURRENT)
        find(CURRENT, TITLE)
        if export(CURRENT, "小鱼笔记备份-", work / "new.zip") != actual:
            raise RuntimeError("新包迁移后数据不一致")
        print("OK 两笔记含回收站、一目录、一历史、两图片、富文本、勾选项及清单逐项字节相同")
        tap(CURRENT, "新建笔记")
        tap(CURRENT, "录音")
        tap(CURRENT, "开始录音")
        tap(".permissioncontroller", "permission_deny_button", resource=True)
        find(CURRENT, "未授权麦克风", prefix=True)
        if "android.permission.RECORD_AUDIO: granted=false" not in version(CURRENT, 4):
            raise RuntimeError("未验证麦克风拒绝状态")
        widgets = device("shell", "dumpsys", "appwidget")
        for package in (LEGACY, CURRENT):
            if package + "/dev.islan.notes.device.NoteWidget" not in widgets:
                raise RuntimeError("未找到小组件 " + package)
        print("OK 系统录音授权弹窗、拒绝反馈及两包小组件独立注册")
        device("shell", "am", "force-stop", CURRENT)
        launcher(LEGACY)
        find(LEGACY, TITLE)
        if export(LEGACY, "岛笺备份-", work / "old-again.zip") != actual:
            raise RuntimeError("旧包数据发生变化")
        print("OK 旧包重启，重新导出全部条目完全一致")
