"""Select Xcode per CI job, without changing the machine's active developer directory."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import uuid


def version(text):
    return tuple(int(part) for part in text.split(".")[:2])


def simulator(devices, family, sdk):
    candidates = []
    preferred = {"iPhone": "iPhone 16", "iPad": "iPad Pro 11-inch (M4)"}
    for runtime, rows in devices.items():
        match = re.fullmatch(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-(\d+)-(\d+)(?:-\d+)?", runtime)
        if not match:
            continue
        os_version = tuple(map(int, match.groups()))
        if not (18, 4) <= os_version <= version(sdk):
            continue
        for row in rows:
            name = row.get("name", "")
            if not row.get("isAvailable") or not name.startswith(family):
                continue
            if family == "iPad" and "mini" in name.lower():
                continue
            udid = str(uuid.UUID(row["udid"])).upper()
            candidates.append((os_version, name == preferred[family], name, udid))
    if not candidates:
        raise RuntimeError(f"No available {family} simulator for iOS 18.4 through {sdk}")
    os_version, _, name, udid = max(candidates)
    return udid, f"{name} on iOS {os_version[0]}.{os_version[1]}"


def build_number(project):
    numbers = re.findall(r"""^\s*CURRENT_PROJECT_VERSION:\s*['"]?(\d+)['"]?\s*$""", project, re.M)
    if len(numbers) != 1:
        raise ValueError("Expected one numeric build in ios/project.yml")
    return numbers[0]


def run(*args):
    return subprocess.check_output(args, text=True, timeout=120).strip()


def prepare(target):
    if sys.platform != "darwin":
        raise RuntimeError("Xcode needs a macOS host. Use the iOS GitHub Actions workflow.")
    # Prefer the toolchain used by the last device build. On newer images use
    # the selected Xcode only after checking the SDK and available runtimes.
    preferred = Path("/Applications/Xcode_16.4.app/Contents/Developer")
    developer = preferred if preferred.is_dir() else Path(run("xcode-select", "-p"))
    os.environ["DEVELOPER_DIR"] = str(developer)
    xcode = run("xcodebuild", "-version")
    sdk = run("xcrun", "--sdk", "iphoneos", "--show-sdk-version")
    if version(sdk) < (18, 5):
        raise RuntimeError(f"iPhoneOS {sdk} is older than the validated SDK 18.5")
    project = Path(__file__).resolve().parents[1] / "project.yml"
    number = build_number(project.read_text(encoding="utf-8"))
    fields = {"DEVELOPER_DIR": str(developer), "CATTV_BUILD": number}
    details = [xcode.replace("\n", " "), f"iPhoneOS SDK {sdk}", f"CatTV {number}"]
    if target != "device":
        sim_sdk = run("xcrun", "--sdk", "iphonesimulator", "--show-sdk-version")
        devices = json.loads(run("xcrun", "simctl", "list", "devices", "available", "-j"))
        fields["CATTV_SIMULATOR_ID"], label = simulator(devices["devices"], target, sim_sdk)
        details.append(label)
    print(" / ".join(details), flush=True)
    if "GITHUB_ENV" in os.environ:
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as stream:
            for key, value in fields.items():
                print(f"{key}={value}", file=stream)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as stream:
            print(" / ".join(details), file=stream)
    return number


def build_local(number):
    """Build a device package on a Mac without CI or signing credentials."""
    if not shutil.which("xcodegen"):
        raise RuntimeError("XcodeGen is required on this Mac. No tools were installed.")
    ios = Path(__file__).resolve().parents[1]
    root = ios.parent
    output = ios / "build" / "unsigned"
    output.mkdir(parents=True, exist_ok=True)
    ipa = output / f"CatTV-iOS-Build{number}-unsigned.ipa"

    def execute(*args, cwd=root):
        print("Running", *args, flush=True)
        subprocess.run(args, cwd=cwd, check=True)

    execute("swift", "test", cwd=ios)
    execute("bash", "ios/scripts/prepare-engines.sh")
    execute("swift", "ios/scripts/prepare-app-icon.swift")
    execute("swift", "ios/scripts/generate-test-video.swift")
    execute("xcodegen", "generate", cwd=ios)
    execute("xcodebuild", "-project", "ios/CatTV.xcodeproj", "-scheme", "CatTV",
            "-configuration", "Release", "-sdk", "iphoneos", "-destination", "generic/platform=iOS",
            "-derivedDataPath", "ios/build/device", "CODE_SIGNING_ALLOWED=NO", "build")
    with tempfile.TemporaryDirectory(dir=output) as temp:
        tmp = Path(temp)
        payload = tmp / "Payload"
        payload.mkdir()
        app = ios / "build/device/Build/Products/Release-iphoneos/CatTV.app"
        execute("/usr/bin/ditto", app, payload / app.name)
        package = tmp / ipa.name
        execute("/usr/bin/ditto", "-c", "-k", "--keepParent", payload, package)
        report = tmp / "CatTV-package-report.json"
        execute(sys.executable, "ios/scripts/verify-ipa.py", package, "--expected-build", number,
                "--output", report)
        package.replace(ipa)
        report.replace(ipa.with_suffix(".json"))
    print(f"Verified device archive at {ipa}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("target", choices=["device", "iPhone", "iPad"])
    parser.add_argument("--build", action="store_true", help="Run core tests, resolve dependencies and build an unsigned device IPA on this Mac")
    args = parser.parse_args()
    if args.build and args.target != "device":
        parser.error("--build requires the device target")
    try:
        build = prepare(args.target)
        if args.build:
            build_local(build)
    except (RuntimeError, ValueError, OSError, subprocess.SubprocessError) as error:
        sys.exit(f"Xcode — {error}")
