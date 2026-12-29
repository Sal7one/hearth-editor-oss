"""Small adb helper for driving the test phone: list what is on screen, tap by text, take a screenshot.

Usage: python3 scripts/phone-ui.py show | tap <regex> [n] | shot <file.png> | swipe x1 y1 x2 y2 [ms] | text <words> | key <keycode>
Set ANDROID_SERIAL when more than one phone is attached. Taps are refused while another app is on screen."""
import re, subprocess, sys, xml.etree.ElementTree as ET
# Another session shares this phone. Only ever touch Hearth's own windows and the system
# dialogs Hearth itself opens; anything else on screen is left alone.
OURS = ("com.sal7one.heartheditor", "com.google.android.permissioncontroller", "com.android.permissioncontroller",
        "com.google.android.providers.media.module", "com.android.providers.media.module", "com.google.android.photopicker", "com.google.android.documentsui", "com.android.documentsui")

def adb(*args, text=True):
    return subprocess.run(["adb", *args], capture_output=True, text=text)

def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/hearth-ui.xml")
    xml = adb("exec-out", "cat", "/sdcard/hearth-ui.xml").stdout
    out = []
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return out
    for node in root.iter("node"):
        a = node.attrib
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", a.get("bounds", ""))
        if not m: continue
        x1, y1, x2, y2 = map(int, m.groups())
        label = a.get("text") or a.get("content-desc") or ""
        out.append({"label": label, "id": a.get("resource-id", ""), "bounds": (x1, y1, x2, y2),
                    "clickable": a.get("clickable") == "true", "enabled": a.get("enabled") == "true",
                    "checked": a.get("checked") == "true", "pkg": a.get("package", "")})
    return out

def show():
    nodes = dump()
    print("packages:", sorted({n["pkg"] for n in nodes if n["pkg"]}))
    for n in nodes:
        if n["label"] or n["id"]:
            x1, y1, x2, y2 = n["bounds"]
            flags = ("C" if n["clickable"] else "-") + ("E" if n["enabled"] else "-") + ("X" if n["checked"] else "-")
            print("%s %4d,%4d %4dx%-4d %-40s %s" % (flags, x1, y1, x2 - x1, y2 - y1, n["label"][:40].replace("\n", " "), n["id"][-40:]))

def tap(pattern, index=0):
    nodes = dump()
    foreign = sorted({n["pkg"] for n in nodes if n["pkg"] and n["pkg"] not in OURS and n["pkg"] != "com.android.systemui"})
    if foreign:
        print("NOT OURS on screen, no tap:", foreign); return False
    matches = [n for n in nodes if re.search(pattern, n["label"]) or re.search(pattern, n["id"])]
    if len(matches) <= index:
        print("no match for", pattern); return False
    x1, y1, x2, y2 = matches[index]["bounds"]
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    print("tapped", matches[index]["label"] or matches[index]["id"], "at", (x1 + x2) // 2, (y1 + y2) // 2)
    return True

def ours():
    foreign = sorted({n["pkg"] for n in dump() if n["pkg"] and n["pkg"] not in OURS and n["pkg"] != "com.android.systemui"})
    if foreign: print("NOT OURS on screen, no input:", foreign)
    return not foreign

def swipe(x1, y1, x2, y2, ms="300"):
    if ours(): adb("shell", "input", "swipe", x1, y1, x2, y2, ms); print("swiped")

def text(value):
    if ours(): adb("shell", "input", "text", value.replace(" ", "%s")); print("typed", value)

def key(code):
    if ours(): adb("shell", "input", "keyevent", code); print("key", code)

def shot(path):
    data = adb("exec-out", "screencap", "-p", text=False).stdout
    open(path, "wb").write(data)
    print("saved", path, len(data), "bytes")

if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "show": show()
    elif cmd == "tap": tap(sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 0)
    elif cmd == "shot": shot(sys.argv[2])
    elif cmd == "swipe": swipe(*sys.argv[2:])
    elif cmd == "text": text(sys.argv[2])
    elif cmd == "key": key(sys.argv[2])
