import argparse
import hashlib
import io
import zipfile
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description="只在新建的临时模拟器上运行小鱼笔记回归测试")
parser.add_argument("--api", type=int, choices=(33, 36), default=36)
parser.add_argument("--port", type=int, default=5588)
parser.add_argument("--migrate-from", type=Path, help="用公开的岛笺 v0.2.0 和本地小鱼笔记预览包做 ZIP 共存迁移")
parser.add_argument("--from-linux", action="store_true", help="校验 Linux StoreTest 修改标题后的合成备份")
args = parser.parse_args()
if args.from_linux and args.migrate_from:
    parser.error("请一次选择一种迁移测试")
if not (5554 <= args.port <= 5682 and args.port % 2 == 0):
    parser.error("请选择空闲的模拟器偶数端口")
sdk = Path(os.environ["ANDROID_HOME"])
adb = str(sdk / "platform-tools/adb")
serial = f"emulator-{args.port}"
avd = "XiaoyuTest" + uuid.uuid4().hex[:12]
package = "dev.xiaoyu.notes.debug"
preview = Path("app/build/outputs/apk/preview/app-preview.apk")
debug = Path("app/build/outputs/apk/debug/app-debug.apk")
tests = Path("app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")


def command(*cmd, timeout=90):
    return subprocess.check_output(cmd, text=True, stderr=subprocess.STDOUT, timeout=timeout).strip()


def device(*cmd, timeout=90):
    return command(adb, "-s", serial, *cmd, timeout=timeout)


def wait_for(check, seconds):
    stop = time.monotonic() + seconds
    while time.monotonic() < stop:
        try:
            value = check()
            if value:
                return value
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired, ET.ParseError):
            pass
        time.sleep(1)
    raise TimeoutError("设备或界面未在规定时间内出现")


def launcher(target=package):
    print(device("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c",
                 "android.intent.category.LAUNCHER", "-n", f"{target}/dev.islan.notes.MainActivity"))


def node(label):
    xml = device("exec-out", "uiautomator", "dump", "/dev/tty", timeout=10)
    if "<hierarchy" not in xml:
        return None
    tree = ET.fromstring(xml[xml.index("<hierarchy"):xml.index("</hierarchy>") + len("</hierarchy>")])
    for element in tree.iter("node"):
        if element.get("package") == package and label in (element.get("content-desc"), element.get("text")):
            return element.get("bounds")


def tap(label):
    box = wait_for(lambda: node(label), 25)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", box))
    device("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))


def install(path):
    output = device("install", "-r", "-t", str(path))
    if "Success" not in output:
        raise RuntimeError(output)


def verify():
    device("shell", "cmd", "connectivity", "airplane-mode", "enable")
    device("shell", "svc", "wifi", "disable")
    if device("shell", "cmd", "connectivity", "airplane-mode") != "enabled":
        raise RuntimeError("未进入飞行模式")
    if args.migrate_from:
        from preview_migration import verify_migration
        verify_migration(device, install, launcher, wait_for, args.migrate_from, preview)
        return
    install(debug)
    install(tests)
    if args.from_linux:
        source = Path("../linux/build/linux-edited.zip").read_bytes()
        cmd = [adb, "-s", serial]
        device("shell", "run-as", package, "mkdir", "-p", "files")
        subprocess.run(cmd + ["shell", "-T", "run-as", package, "tee", "files/linux.zip"],
                       input=source, stdout=subprocess.DEVNULL, check=True)
        if device("shell", "run-as", package, "sha256sum", "files/linux.zip").split()[0] != hashlib.sha256(source).hexdigest():
            raise RuntimeError("传输校验失败")
        result = device("shell", "am", "instrument", "-w", "-e", "class", "dev.islan.notes.data.InteropTest",
                        "-e", "interop", "linux", package + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=120)
        print(result)
        if "OK (1 test)" not in result:
            raise RuntimeError("Android 导入桌面标题失败")
        output = subprocess.check_output(cmd + ["exec-out", "run-as", package, "cat", "files/roundtrip.zip"])
        def entries(data):
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                return {name: archive.read(name) for name in archive.namelist()}
        if entries(output) != entries(source):
            raise RuntimeError("重新导出的快照或媒体不一致")
        print("OK Linux → Android 快照和附件逐字节一致")
        return
    result = device("shell", "am", "instrument", "-w", package + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=600)
    print(result, flush=True)
    if not re.search(r"OK \([1-9]\d* tests?\)", result):
        raise RuntimeError("设备断言失败")
    launcher()
    tap("新建笔记")
    tap("标题")
    device("shell", "input", "text", "XiaoyuRestart")
    tap("正文")
    device("shell", "input", "text", "Offline1234")
    wait_for(lambda: node("已保存"), 20)
    device("shell", "am", "force-stop", package)
    launcher()
    wait_for(lambda: node("Offline1234"), 20)
    install(debug)
    launcher()
    wait_for(lambda: node("XiaoyuRestart"), 20)
    wait_for(lambda: node("Offline1234"), 20)
    print("OK 已保存后强制停止、启动器重开、同签覆盖安装和再次读取")


if args.migrate_from:
    if not args.migrate_from.is_file() or not preview.is_file():
        raise SystemExit("请检查旧版路径并先构建 :app:assemblePreview")
elif not debug.is_file() or not tests.is_file():
    raise SystemExit("请先执行 ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest")
if serial in command(adb, "devices"):
    raise SystemExit("端口已被使用，未操作现有设备")
Path(".local").mkdir(exist_ok=True)
with tempfile.TemporaryDirectory(dir=Path(".local").resolve()) as home:
    env = dict(os.environ, ANDROID_AVD_HOME=home)
    subprocess.run([sdk / "cmdline-tools/latest/bin/avdmanager", "create", "avd", "-n", avd, "-k",
                    f"system-images;android-{args.api};google_apis;x86_64", "-d", "pixel_6"],
                   text=True, input="no\n", env=env, check=True)
    with Path(f".local/emulator-{args.port}.log").open("w") as log:
        process = subprocess.Popen([sdk / "emulator/emulator", "@" + avd, "-port", str(args.port), "-no-window",
                                    "-no-audio", "-no-snapshot", "-no-boot-anim", "-gpu", "swiftshader_indirect",
                                    "-cores", "3", "-memory", "3072"], env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            wait_for(lambda: avd in device("emu", "avd", "name", timeout=5).splitlines(), 80)
            wait_for(lambda: device("shell", "getprop", "sys.boot_completed", timeout=5) == "1", 180)
            if avd not in device("emu", "avd", "name").splitlines():
                raise RuntimeError("模拟器身份不符，停止运行")
            print("API", args.api, avd, serial, flush=True)
            verify()
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=40)
            wait_for(lambda: serial not in command(adb, "devices"), 15)
