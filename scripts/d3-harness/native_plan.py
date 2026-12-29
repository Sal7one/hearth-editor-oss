"""Run the native planner (d3_smoke plan) on the full toolbox request, flat and grouped."""
import copy, json, sys
sys.path.insert(0, sys.argv[0].rsplit("/", 1)[0])
import probe

import os
FULL = json.load(open(os.path.dirname(os.path.abspath(__file__)) + "/" + os.environ.get("PLAN_REQUEST", "full-request.json")))
CASES = probe.CASES + [
    ("crop to a square and rotate left", {"crop", "rotate"}),
    ("brighter, more contrast, and sharper", {"brightness", "contrast", "sharpen"}),
    ("black and white please, nothing else", {"black_white"}),
    ("blur it a bit and make it darker", {"blur", "brightness"}),
    ("make it warmer and add some film grain", {"warmth", "grain"}),
    ("fix the colours automatically", {"auto"}),
    ("turn it into an outline drawing", {"cmd.filter.stylize.findEdges"}),
    ("flip it like a mirror", {"flip"}),
    ("make it brighter, warmer, sharpen it and add grain", {"brightness", "warmth", "sharpen", "grain"}),
    ("crop to a square, make it black and white and add more contrast", {"crop", "black_white", "contrast"}),
    ("rotate it to the left, then flip it and blur it a little", {"rotate", "flip", "blur"}),
    ("increase the saturation and lift the shadows", {"saturation", "shadows"}),
    ("make it look like a watercolour painting", {"style"}),
    ("turn it into a pencil sketch", {"style"}),
    ("make it a charcoal drawing and crop it to a square", {"style", "crop"}),
    ("give it a neon glow look and make it brighter", {"style", "brightness"}),
]

def family(tool):
    if tool.startswith("cmd.filter.blur."): return "blur"
    if tool.startswith("cmd.filter.sharpen."): return "sharpen"
    if tool.startswith("cmd.image.auto"): return "auto"
    return tool

def request(instruction, grouped, extra=None):
    r = copy.deepcopy(FULL)
    r["instruction"] = instruction
    if not grouped:
        r.pop("groups", None)
        for t in r["tools"]: t.pop("group", None)
    for t in r["tools"]:
        i = t["id"]
        if i == "blur" or i.startswith("cmd.filter.blur."): t["family"] = "blur"
        elif i == "sharpen" or i.startswith("cmd.filter.sharpen."): t["family"] = "sharpen"
        elif i in ("brightness", "exposure"): t["family"] = "brightness"
        elif i.startswith("cmd.image.auto") or i == "cmd.image.adjustments.equalize":
            t["family"] = "auto"; t["standalone"] = True
    if extra: r.update(extra)
    return r

def evaluate(grouped, image=None, extra=None, confident_only=True):
    exact = passes = ms = 0
    for instruction, wanted in CASES:
        d = probe.run("plan", request(instruction, grouped, extra), image)
        if "error" in d:
            print("ERROR", instruction[:40], d["error"][:200]); continue
        steps = d["steps"]
        chosen = [s for s in steps if s.get("confident", True)] if confident_only else steps
        got = {family(s["tool"]) for s in chosen}
        optional = [family(s["tool"]) for s in steps if not s.get("confident", True)]
        ok = got == wanted; exact += ok; passes += d["passes"]; ms += d["elapsedMs"]
        print(("OK  " if ok else "MISS"), instruction[:44].ljust(44), "|", ",".join(family(s["tool"]) for s in chosen).ljust(34),
              ("| also " + ",".join(optional) if optional else ""), "| %d passes %.0f ms" % (d["passes"], d["elapsedMs"]))
    print("%s: exact %d/%d, mean passes %.1f, mean %.0f ms" % ("grouped" if grouped else "flat", exact, len(CASES), passes / len(CASES), ms / len(CASES)))

if __name__ == "__main__":
    mode = sys.argv[1]
    image = sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] != "-" else None
    evaluate(mode == "grouped", image)
