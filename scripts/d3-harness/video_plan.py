"""Try the video toolbox against the real model on the Mac: d3_smoke plans over a set of requests."""
import json, os, subprocess, sys, tempfile
HERE = os.path.dirname(os.path.abspath(sys.argv[0]))
REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
M = REPO + "/research/oss/models/d3-edge-e59a4bd76e00c243e08f01182f55fd1893142d95"
CLIPS = ["beach.mp4", "city.mp4", "sunset.mp4"]

def targets(every="it names no particular clip, so the edit applies to the whole video", only_clips=False):
    t = {} if only_clips else {"all": every}
    names = ["first", "second", "third", "fourth", "fifth", "sixth"]
    for i, name in enumerate(CLIPS):
        last = i == len(CLIPS) - 1 and i > 0
        middle = len(CLIPS) == 3 and i == 1
        t["clip%d" % (i + 1)] = "the %s%s clip%s (%s)" % (names[i], " and last" if last else "", ", in the middle" if middle else "", name)
    return t

SPAN = {"black_white", "brightness", "contrast", "saturation", "warmth", "faded", "blur", "sharpen", "grain", "invert", "mirror", "upside_down", "pixelate", "outline", "volume", "mute"}
def tool(id, description, target=None, parameter=None, family=None):
    t = {"id": id, "description": description}
    if id in SPAN: t["span"] = "also"
    if id in ("cut_part", "as_is"): t["span"] = "only"
    if id in ("trim_start", "trim_end") and parameter: parameter = dict(parameter, unit="seconds")
    if id in ("trim_start", "trim_end", "remove"): t["span"] = "never"
    if target: t["target"] = target
    if parameter: t["parameter"] = parameter
    if family: t["family"] = family
    return t

WHICH = "Which clip does the request name?"
def score(q, levels): return {"type": "score", "question": q, "criteria": levels}
def choice(q, options): return {"type": "choice", "question": q, "criteria": options}

def tools():
    clip = {"question": WHICH, "criteria": targets()}
    one = {"question": "Which clip does the request name?", "criteria": targets(only_clips=True)}
    cuts = {"question": "Which cut between clips?", "criteria": dict([("all", "every cut between clips")] + [("cut%d" % (i + 1), "only the cut between the %s and %s clips" % (a, b)) for i, (a, b) in enumerate([("first", "second"), ("second", "third")])])}
    return [
        tool("remove", "Remove a clip from the video and close the gap", one),
        tool("trim_start", "Cut time off the beginning of a clip", clip, score("How much should be cut off the beginning?", ["about a quarter of a second", "about half a second", "about one second", "about two seconds", "about three seconds"])),
        tool("trim_end", "Cut time off the end of a clip", clip, score("How much should be cut off the end?", ["about a quarter of a second", "about half a second", "about one second", "about two seconds", "about three seconds"])),
        tool("speed_up", "Speed a clip up so it plays faster", clip, score("How fast should it play?", ["slightly faster", "one and a half times as fast", "double speed", "four times as fast"]), family="speed"),
        tool("slow_motion", "Slow a clip down, slow motion", clip, score("How slow should it play?", ["slightly slower", "half speed", "a quarter of normal speed"]), family="speed"),
        tool("reverse", "Play a clip backwards", clip),
        tool("black_white", "Make the picture black and white", clip),
        tool("brightness", "Make the picture brighter or darker", clip, score("How should the brightness change?", ["much darker", "darker", "slightly darker", "slightly brighter", "brighter", "much brighter"])),
        tool("contrast", "Give the picture more or less contrast", clip, score("How should the contrast change?", ["much less contrast", "less contrast", "slightly less contrast", "slightly more contrast", "more contrast", "much more contrast"])),
        tool("saturation", "Make the colours more vivid or more muted", clip, score("How should the colour strength change?", ["much less saturated", "less saturated", "slightly less saturated", "slightly more saturated", "more saturated", "much more saturated"])),
        tool("warmth", "Make the picture warmer (more orange) or cooler (more blue)", clip, score("How should the colour temperature change?", ["much cooler", "cooler", "slightly cooler", "slightly warmer", "warmer", "much warmer"])),
        tool("faded", "Give the picture a faded vintage film look", clip, score("How strong should the faded look be?", ["a slight fade", "a clear fade", "a strong fade"])),
        tool("blur", "Blur the picture", clip, score("How strong should the blur be?", ["a very soft blur", "a light blur", "a clear blur", "a heavy blur"])),
        tool("sharpen", "Sharpen the picture", clip, score("How much sharper should it be?", ["slightly sharper", "sharper", "much sharper"])),
        tool("grain", "Add film grain to the picture", clip, score("How much grain should be added?", ["a little grain", "clear grain", "heavy grain"])),
        tool("invert", "Invert the colours, like a film negative", clip),
        tool("mirror", "Mirror the picture left to right", clip),
        tool("upside_down", "Turn the picture upside down", clip),
        tool("pixelate", "Pixelate the picture into large blocks", clip),
        tool("outline", "Turn the picture into an outline drawing of its edges", clip),
        tool("volume", "Make a clip's sound louder or quieter", clip, score("How should the volume change?", ["much quieter", "quieter", "slightly quieter", "slightly louder", "louder", "much louder"])),
        tool("mute", "Silence a clip's sound completely", clip),
        tool("transition", "Join two clips with a transition effect at the cut between them", cuts, choice("Which transition?", {"cross_dissolve": "a cross dissolve, the standard transition", "dip_to_black": "a dip to black between the clips", "dip_to_white": "a flash to white between the clips", "push": "the next clip pushes the old one out", "slide": "the next clip slides in over the old one", "cross_zoom": "a fast zoom into the next clip", "linear_wipe": "a wipe across the picture"})),
        dict(tool("title", "Add a title: words written over the video", None, choice("Where should the title appear?", {"bottom": "at the bottom, like a caption", "middle": "in the middle of the picture", "top": "at the top"})), text=True, span="also"),
        tool("cut_part", "Cut this part out of the video and close the gap"),
        tool("as_is", "Leave this part as it is, in its original colour"),
        tool("fade_in", "Fade in at the start of the video"),
        tool("fade_out", "Fade out at the end of the video"),
    ]

CASES = [
    ("make everything black and white and add a fade in and a fade out", {"black_white", "fade_in", "fade_out"}),
    ("slow the second clip down to half speed", {"slow_motion"}),
    ("remove the first clip", {"remove"}),
    ("add cross dissolves between all the clips", {"transition"}),
    ("mute the city clip and make the last clip louder", {"mute", "volume"}),
    ("trim a second off the start of every clip", {"trim_start"}),
    ("make it look like an old film: faded, grainy, slightly warm", {"faded", "grain", "warmth"}),
    ("speed everything up to double speed and remove the sound", {"speed_up", "mute"}),
    ("reverse the last clip", {"reverse"}),
    ("make the colours pop, add transitions between the clips, and fade out at the end", {"saturation", "transition", "fade_out"}),
    ("it is fine as it is", set()),
    ("cut the last two seconds of the sunset clip and fade out", {"trim_end", "fade_out"}),
    ("brighten the beach clip a little and blur the city clip heavily", {"brightness", "blur"}),
    ("اجعل الفيديو بالأبيض والأسود وأضف انتقالات بين المقاطع", {"black_white", "transition"}),
    ("trim half a second off the start of every clip, add cross dissolves between the clips, make everything black and white, fade in and out, and mute the sound", {"trim_start", "transition", "black_white", "fade_in", "fade_out", "mute"}),
    ("Make the first clip slow motion. Reverse the second clip. Speed up the last clip, then add a fade out", {"slow_motion", "reverse", "speed_up", "fade_out"}),
    ("remove the city clip, warm up the colours a bit, sharpen everything and make it louder", {"remove", "warmth", "sharpen", "volume"}),
    ("把视频变成黑白，然后加上淡出", {"black_white", "fade_out"}),
    ("make it black and white", {"black_white"}),
    ("mirror the first clip and turn the last clip upside down", {"mirror", "upside_down"}),
    ('add the title "Summer 2026" at the top', {"title"}),
    ('add a caption saying “Black and White Days” at the bottom and fade in', {"title", "fade_in"}),
    ("put the text 'Hello, world and friends' in the middle for the first 3 seconds", {"title"}),
    ("add a title", set()),
]

def run(extra=None, verbose=True, cases=None):
    cases = cases or CASES
    tmp = tempfile.mkdtemp(prefix="video-")
    paths = []
    state = {"editor": "video", "clips": ["%d. %s, 4 seconds" % (i + 1, n) for i, n in enumerate(CLIPS)], "length": "12 seconds"}
    for i, (instruction, _) in enumerate(cases):
        r = {"instruction": instruction, "state": state, "maxSteps": 8, "tools": tools()}
        if extra: r.update(extra)
        path = os.path.join(tmp, "v%02d.json" % i)
        json.dump(r, open(path, "w")); paths.append(path)
    out = subprocess.run([REPO + "/build/d3-host/d3_smoke", M + "/vllm-d3-edge-Q8_0.gguf", M + "/mmproj-vllm-d3-edge-Q8_0.gguf", "plans", "-"] + paths, capture_output=True, text=True)
    lines = [json.loads(l) for l in out.stdout.splitlines() if l.startswith("{")]
    if len(lines) != len(cases):
        print("ERROR", (out.stderr or out.stdout)[-800:]); sys.exit(1)
    exact = tokens = passes = 0
    for (instruction, wanted), d in zip(cases, lines):
        on = [s for s in d["steps"] if s.get("confident", True)]
        off = [s for s in d["steps"] if not s.get("confident", True)]
        def show(s):
            t = s.get("target", {}).get("choice", "")
            p = s.get("parameter", {})
            v = p.get("choice", ("%.1f" % p["score"]) if "score" in p else "")
            return s["tool"] + ("@" + t if t else "") + ("=" + v if v else "")
        ok = {s["tool"] for s in on} == wanted
        exact += ok; tokens += d["tokens"]; passes += d["passes"]
        if verbose:
            print(("OK  " if ok else "MISS"), instruction[:60])
            print("       on: " + ", ".join(show(s) for s in on) + ("   | off: " + ", ".join(show(s) for s in off) if off else "") + "   [%d passes, %d tok, %.0f ms]" % (d["passes"], d["tokens"], d["elapsedMs"]))
    print("exact tool sets %d/%d | mean passes %.1f | mean tokens %.0f (%.1f s on the S22 at 350 tok/s)" % (exact, len(cases), passes / len(cases), tokens / len(cases), tokens / len(cases) / 350))
    return lines

if __name__ == "__main__":
    extra = {k: json.loads(v) for k, v in (a.split("=", 1) for a in sys.argv[1:])}
    run(extra or None)
