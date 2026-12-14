"""Check the installed entry points and resources of a release APK with Android build-tools."""
import argparse
import subprocess
import zipfile
from pathlib import Path
import re

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path)
parser.add_argument("--tools", required=True, type=Path)
args = parser.parse_args()


def run(command, *opts):
    return subprocess.check_output([args.tools / command, *opts], text=True)


run("apksigner", "verify", args.apk)
run("zipalign", "-c", "-P", "16", "4", args.apk)
badging = run("aapt", "dump", "badging", args.apk)
if "launchable-activity: name='org.moqui.mobile.PhoneHomeActivity'" not in badging:
    raise SystemExit("Native launcher missing")
manifest = run("aapt", "dump", "xmltree", args.apk, "AndroidManifest.xml")
for item in ["org.moqui.simdialer.SimInCallService", "android.telecom.InCallService",
             "android.permission.BIND_INCALL_SERVICE", "android.intent.action.DIAL",
             "android.permission.READ_CONTACTS", "android.permission.CALL_PHONE",
             "org.moqui.mobile.DeviceMessageListener", "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
             "android.service.notification.NotificationListenerService", "com.google.android.apps.messaging",
             "org.moqui.mobile.MainActivity"]:
    if f'"{item}"' not in manifest:
        raise SystemExit(f"Missing Android component or permission: {item}")
resources = run("aapt2", "dump", "resources", args.apk)
with zipfile.ZipFile(args.apk) as apk:
    files = set(apk.namelist())
    for path in re.findall(r"\(file\) (res/\S+)", resources):
        if path not in files:
            raise SystemExit(f"Missing Android resource: {path}")
    if "lib/arm64-v8a/libmoqui_mobile.so" not in files:
        raise SystemExit("Missing ARM64 client")
if "mipmap/ic_launcher_foreground" not in resources or "drawable/phone_velvet" not in resources:
    raise SystemExit("Missing adaptive icon")
print(badging.splitlines()[0])
print("Signature, alignment, native launcher, phone service and resources passed")
