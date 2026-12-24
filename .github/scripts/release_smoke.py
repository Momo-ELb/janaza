#!/usr/bin/env python3
"""Ouvre l'APK de release sur l'émulateur et suit un parcours court, comme une famille.

Les tests E2E tournent sur la version debug. R8 peut casser autre chose : navigation, lecture du JSON, injection.
Ce contrôle touche les vrais textes de l'écran (en anglais, la langue de l'émulateur) et échoue au premier plantage.

Usage : python3 .github/scripts/release_smoke.py app-release.apk
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "be.janaza.app"
WAIT_SECONDS = 30


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, encoding="utf-8", errors="replace", timeout=120)
    if check and result.returncode != 0:
        sys.exit(f"adb {' '.join(args)} : {result.stderr or result.stdout}")
    return result.stdout


def screen():
    """Textes affichés et leur position. L'ancien relevé est effacé : un échec ne doit pas montrer l'écran d'avant."""
    adb("shell", "rm", "-f", "/sdcard/ui.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml", check=False))
    except ET.ParseError:
        return []
    nodes = []
    for node in root.iter("node"):
        text = node.get("text") or node.get("content-desc")
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        if text:
            nodes.append((text, (left + right) // 2, (top + bottom) // 2))
    return nodes


def crash():
    return adb("logcat", "-d", "-b", "crash", check=False).strip()


def wait_for(text):
    end = time.time() + WAIT_SECONDS
    seen = []
    while time.time() < end:
        seen = screen()
        for label, x, y in seen:
            if text in label:
                print(f"vu : {text}")
                return x, y
        if PACKAGE in crash():
            break
        time.sleep(1)
    print(crash())
    sys.exit(f"« {text} » absent. À l'écran : {[label for label, _, _ in seen]}")


def tap(text):
    x, y = wait_for(text)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1)


def main():
    adb("install", "-r", sys.argv[1])
    adb("logcat", "-b", "crash", "-c", check=False)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")

    wait_for("Where did the death occur?")
    tap("At home")
    tap("Brussels")
    tap("In Belgium")
    wait_for("Call a doctor to certify the death")
    tap("See how to do it")
    wait_for("Doctor on duty, 1733")
    tap("This is done")
    tap("Back")
    wait_for("Look for insurance or a funeral fund")
    tap("Documents")
    wait_for("To find at home")
    tap("Contacts")
    wait_for("Emergency services")

    # Fermer puis rouvrir : les réponses doivent avoir été gardées.
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("Look for insurance or a funeral fund")

    if PACKAGE in crash():
        print(crash())
        sys.exit("L'app a planté pendant le parcours")
    print("Release : parcours complet, aucun plantage")


if __name__ == "__main__":
    main()
