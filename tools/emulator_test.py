import argparse
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description="只在新建的临时模拟器上运行岛笺回归测试")
parser.add_argument("--api", type=int, choices=(33, 36), default=36)
parser.add_argument("--port", type=int, default=5588)
parser.add_argument("--upgrade-from", type=Path, help="在隔离模拟器上用 0.2.0 预览包检测 0.3.0 覆盖与数据保留")
parser.add_argument("--expect-mismatch", action="store_true", help="预期旧签名不同，且被拒绝后旧版仍可读")
args = parser.parse_args()
if args.expect_mismatch and args.upgrade_from is None:
    parser.error("--expect-mismatch 需要 --upgrade-from")
if not (5554 <= args.port <= 5682 and args.port % 2 == 0):
    parser.error("请选择空闲的模拟器偶数端口")
sdk = Path(os.environ["ANDROID_HOME"])
adb = str(sdk / "platform-tools/adb")
serial = f"emulator-{args.port}"
avd = "IslanTest" + uuid.uuid4().hex[:12]
package = "dev.islan.notes.preview" if args.upgrade_from else "dev.islan.notes.debug"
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


def launcher():
    print(device("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c",
                 "android.intent.category.LAUNCHER", "-n", f"{package}/dev.islan.notes.MainActivity"))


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


def verify_preview_version(expected):
    details = device("shell", "dumpsys", "package", package)
    if f"versionName=0.{expected}.0" not in details or f"versionCode={expected} " not in details:
        raise RuntimeError("预览包版本或包名不符")
    print(package, f"versionCode={expected} versionName=0.{expected}.0", flush=True)


def verify_upgrade():
    result = subprocess.run([adb, "-s", serial, "install", "-r", "-t", preview], text=True,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=120)
    if args.expect_mismatch:
        if not result.returncode or "INSTALL_FAILED_UPDATE_INCOMPATIBLE" not in result.stdout:
            raise RuntimeError("没有得到预期的签名不匹配错误 " + result.stdout)
        print("INSTALL_FAILED_UPDATE_INCOMPATIBLE，验证旧版本仍在")
        verify_preview_version(2)
    else:
        if result.returncode or "Success" not in result.stdout:
            raise RuntimeError(result.stdout)
        verify_preview_version(3)


def verify():
    device("shell", "cmd", "connectivity", "airplane-mode", "enable")
    device("shell", "svc", "wifi", "disable")
    if device("shell", "cmd", "connectivity", "airplane-mode") != "enabled":
        raise RuntimeError("未进入飞行模式")
    if args.upgrade_from:
        install(args.upgrade_from)
        verify_preview_version(2)
    else:
        install(debug)
        install(tests)
        result = device("shell", "am", "instrument", "-w", package + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=600)
        print(result, flush=True)
        if not re.search(r"OK \([1-9]\d* tests?\)", result):
            raise RuntimeError("设备断言失败")
    launcher()
    tap("新建笔记")
    tap("标题")
    device("shell", "input", "text", "IslanRestart")
    tap("正文")
    device("shell", "input", "text", "Offline1234")
    wait_for(lambda: node("已保存"), 20)
    device("shell", "am", "force-stop", package)
    launcher()
    wait_for(lambda: node("Offline1234"), 20)
    if args.upgrade_from:
        verify_upgrade()
        device("shell", "am", "force-stop", package)
    else:
        install(debug)
    launcher()
    wait_for(lambda: node("IslanRestart"), 20)
    wait_for(lambda: node("Offline1234"), 20)
    if args.expect_mismatch:
        print("OK 公开旧版拒绝覆盖，旧版本和已保存正文均可重新打开，禁止发布不兼容包")
    else:
        print("OK 已保存后强制停止、启动器重开、同签覆盖安装和再次读取")


if args.upgrade_from:
    if not args.upgrade_from.is_file() or not preview.is_file():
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
