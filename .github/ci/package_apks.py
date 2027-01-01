"""Validate both Android outputs and stage only public APKs and their receipts."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

# The workflow runs Python in isolated mode, without the script directory.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from native_apk import inspect_native


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def field(key, pattern):
    value = os.environ[key]
    require(re.fullmatch(pattern, value), f"Invalid {key}")
    return value


def inspect_apk(tools, apk, role):
    tablet = role == "input"
    package = "com.llme.app.testing" if tablet else "com.llme.app"
    label = "LLME Test" if tablet else "LLME"
    require(apk.is_file() and not apk.is_symlink(), f"Missing {role} APK")
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    info = subprocess.check_output([tools / "aapt2", "dump", "badging", apk], text=True)
    match = re.search(r"^package: name='([^']+)' versionCode='([1-9][0-9]*)' "
                      r"versionName='([A-Za-z0-9][A-Za-z0-9.+-]*)'", info, re.M)
    require(match and match[1] == package, f"Unexpected {role} package or version")
    lines = {line.strip() for line in info.splitlines()}
    for locale in ("", "-hi"):
        require(f"application-label{locale}:'{label}'" in lines,
                f"Wrong {role} label for {locale or 'default'}")
    require(("application-debuggable" in lines) == (not tablet),
            f"Unexpected {role} debug flag")

    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        require(len(set(names)) == len(names) and archive.testzip() is None, "Bad APK ZIP")
        try:
            libs = inspect_native(archive)
        except ValueError as error:
            raise SystemExit(f"{role} APK: {error}") from error
        print(f"{role} APK: {len(libs)} ARM64 libraries passed ZIP, LOAD, RELRO and link checks")
        if tablet:
            require(not any(re.fullmatch(r"META-INF/([^/]+\.(SF|RSA|DSA|EC)|SIG-[^/]+)",
                                         name, re.I) for name in names), "JAR signature found")
            with apk.open("rb") as stream:
                stream.seek(archive.start_dir - 16)
                require(stream.read(16) != b"APK Sig Block 42", "APK signing block found")
            require(not Path(str(apk) + ".idsig").exists(), "Detached signature found")

    # Check the debug signature. An unsigned build must have no signature
    # material above and must also fail verification with the same tool.
    result = subprocess.run([tools / "apksigner", "verify", apk], capture_output=True, text=True)
    if tablet:
        require(result.returncode == 1 and "DOES NOT VERIFY" in (result.stdout + result.stderr),
                "Expected an unsigned tablet input")
    else:
        require(result.returncode == 0, "Debug signature verification failed")
    return dict(package=package, versionCode=int(match[2]), versionName=match[3]), libs


def main():
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    mode = field("MODE", "normal|cold")
    run = field("GITHUB_RUN_ID", "[1-9][0-9]*")
    attempt = field("GITHUB_RUN_ATTEMPT", "[1-9][0-9]*")
    sha = field("GITHUB_SHA", "[0-9a-f]{40}")
    head = field("SOURCE_SHA", "[0-9a-f]{40}")
    days = min(int(field("GITHUB_RETENTION_DAYS", "[1-9][0-9]*")),
               int(field("ARTIFACT_DAYS", "7|30")))
    base = Path("android/app/build/outputs/apk")
    files = {"ci": base / "debug/app-debug.apk", "input": base / "tablet/app-tablet-unsigned.apk"}
    checked = {role: inspect_apk(tools, apk, role) for role, apk in files.items()}
    require(checked["ci"][1] == checked["input"][1], "Different native libraries")

    root = Path(os.environ["RUNNER_TEMP"]) / "llme-apks"
    root.mkdir()
    outputs = [f"days={days}"]
    for role, apk in files.items():
        info, _ = checked[role]
        name = (f"LLME-{info['versionName']}-c{info['versionCode']}-{role}-{mode}"
                f"-arm64-r{run}-a{attempt}")
        folder = root / role
        folder.mkdir()
        path = folder / f"{name}.apk"
        shutil.copyfile(apk, path)
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        checksum = f"{digest}  {path.name}"
        (folder / f"{path.name}.sha256").write_text(checksum + "\n")
        receipt = dict(**info, role=role, mode=mode, abi="arm64-v8a", runId=run, attempt=attempt,
                       sourceSha=head, testedSha=sha, apk=path.name, sha256=digest)
        (folder / "build-info.json").write_text(json.dumps(receipt, indent=2) + "\n")
        print(info["package"], "unsigned" if role == "input" else "debug")
        print(checksum)
        outputs.append(f"{role}={name}")
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(*outputs, sep="\n", file=output)


if __name__ == "__main__":
    main()
