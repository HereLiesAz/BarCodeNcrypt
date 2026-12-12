#!/usr/bin/env python3
"""Checks the permissions in the merged release manifest against an allow-list.

The app has no network code, so INTERNET must never appear. Beyond that the list is closed: every
permission has to be named here, with the reason it is allowed, so a library cannot add one unseen.

    python3 scripts/check-manifest-permissions.py path/to/AndroidManifest.xml

Exit 0 when every <uses-permission> is allowed and every required one is present.
"""
import re
import sys

PACKAGE = "com.hereliesaz.barcodencrypt"

# permission -> why it is allowed (also documented in docs/play.md and docs/android.md)
ALLOWED = {
    "android.permission.CAMERA": "reads a barcode, at the moment of scanning",
    "android.permission.SYSTEM_ALERT_WINDOW": "draws decoded text over other apps (Display over other apps), opt-in",
    "android.permission.POST_NOTIFICATIONS": "posts the notification source's own notification, opt-in",
}

REQUIRED = set(ALLOWED)


def permissions(manifest_text):
    return re.findall(r'<uses-permission[^>]*?android:name="([^"]+)"', manifest_text)


def check(manifest_text):
    """Returns a list of problems; empty when the manifest is fine."""
    found = permissions(manifest_text)
    problems = []
    for name in found:
        if name == "android.permission.INTERNET":
            problems.append("INTERNET must not be in the merged manifest")
        elif name in ALLOWED:
            continue
        elif name.startswith(PACKAGE + "."):
            # The app's own signature permission that AndroidX adds for non-exported receivers.
            continue
        else:
            problems.append(f"{name} is not on the allow-list (scripts/check-manifest-permissions.py)")
    for name in sorted(REQUIRED - set(found)):
        problems.append(f"{name} is expected in the merged manifest")
    return problems


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    with open(argv[1], encoding="utf-8") as handle:
        text = handle.read()
    for name in permissions(text):
        print("uses-permission", name)
    problems = check(text)
    for problem in problems:
        print("ERROR:", problem)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
