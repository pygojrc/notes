from zipfile import ZipFile
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

sdk = Path(os.environ["ANDROID_HOME"])
analyzer = sdk / "cmdline-tools/latest/bin/apkanalyzer"
aapt = sdk / "build-tools/36.0.0/aapt2"
build = Path("app/build")
android = "{http://schemas.android.com/apk/res/android}"
domains = {"root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref"}


def check(ok, description):
    if not ok:
        raise SystemExit(description)


def run(*args):
    return subprocess.check_output(args, text=True)


def check_manifest(root, expected, source):
    check(root.get("package") == expected, f"{source} package mismatch")
    allowed = {expected + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
    allowed.update("android.permission." + name for name in (
        "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "USE_BIOMETRIC", "USE_FINGERPRINT", "RECORD_AUDIO"
    ))
    requested = {e.get(android + "name") for e in root if e.tag.startswith("uses-permission")}
    check(requested <= allowed, f"{source} unexpected permissions {requested - allowed}")
    app = root.find("application")
    for attr in ("allowBackup", "fullBackupContent", "usesCleartextTraffic"):
        check(app.get(android + attr) == "false", f"{source} unsafe {attr}")
    for attr in ("icon", "roundIcon", "label"):
        check(app.get(android + attr), f"{source} missing {attr}")
    for element in app:
        if element.tag == "provider":
            authorities = element.get(android + "authorities", "").split(";")
            check(all(value.startswith(expected + ".") for value in authorities), f"{source} wrong provider authority")
        if element.tag in {"activity", "activity-alias", "receiver", "provider", "service"}:
            name = element.get(android + "name")
            public = name == "dev.islan.notes.MainActivity" and element.tag == "activity"
            check(element.get(android + "exported") == str(public).lower(), f"{source} exported mismatch {name}")
    check(app.find(f"activity[@{android}name='dev.islan.notes.MainActivity']") is not None, "missing launcher")
    print(source, "OK", sorted(requested))
    return app.get(android + "dataExtractionRules")


def check_rules(root):
    for policy in ("cloud-backup", "device-transfer"):
        section = root.find(policy)
        excluded = {e.get("domain") for e in section.findall("exclude") if e.get("path") == "."}
        check(domains == excluded and section.find("include") is None, f"incomplete {policy} exclusion")


def verify():
    merged = build / "intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
    check(check_manifest(ET.parse(merged).getroot(), "dev.xiaoyu.notes", "merged release") == "@xml/extraction_rules",
          "missing extraction rules")
    for variant, name, filename in [
        ("debug", "dev.xiaoyu.notes.debug", "app-debug.apk"),
        ("preview", "dev.xiaoyu.notes.preview", "app-preview.apk"),
        ("release", "dev.xiaoyu.notes", "app-release-unsigned.apk"),
    ]:
        apk = build / "outputs/apk" / variant / filename
        root = ET.fromstring(run(analyzer, "manifest", "print", apk))
        reference = check_manifest(root, name, filename)
        check(reference and reference.startswith("@ref/"), "invalid extraction reference")
        resources = run(aapt, "dump", "resources", apk)
        key = re.escape(reference.split("/")[-1])
        match = re.search(r"resource " + key + r" xml/extraction_rules[^\n]*\n\s*\(\) \(file\) (\S+)", resources)
        check(match, f"{filename} could not resolve extraction rules")
        check_rules(ET.fromstring(run(analyzer, "resources", "xml", "--file", match.group(1), apk)))
        print(filename, "cloud and device extraction exclusions OK")


def verify_fixture():
    fixture = Path("../shared/fixtures/android-v2.zip").read_bytes()
    with ZipFile(build / "outputs/apk/androidTest/debug/app-debug-androidTest.apk") as archive:
        check(archive.read("assets/android-v2.zip") == fixture, "wrong interop test fixture")
    for apk in (build / "outputs/apk").glob("*/*.apk"):
        with ZipFile(apk) as archive:
            check("assets/android-v2.zip" not in archive.namelist(), "test archive in app")
    print("cross-platform fixture restricted to instrumentation APK")


if __name__ == "__main__":
    verify()
    verify_fixture()
