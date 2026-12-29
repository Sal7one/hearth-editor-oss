"""Probe how D3 answers different formulations of 'which edits does this request need'."""
import json, subprocess, sys, tempfile, os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
M = ROOT + "/research/oss/models/d3-edge-e59a4bd76e00c243e08f01182f55fd1893142d95"
SMOKE = ROOT + "/build/d3-host/d3_smoke"

TOOLS = {
    "brightness": "Make the photo brighter or darker",
    "contrast": "Give the photo more or less contrast",
    "black_white": "Make the whole photo black and white",
    "saturation": "Make the colours more vivid or more muted",
    "blur": "Blur the whole photo",
    "sharpen": "Sharpen the photo",
    "crop": "Crop the photo so that only part of it is kept",
    "rotate": "Rotate the whole photo",
}
CASES = [
    ("make it black and white and a bit brighter, then keep only the left half", {"black_white", "brightness", "crop"}),
    ("make it black and white", {"black_white"}),
    ("sharpen it a little and add more contrast", {"sharpen", "contrast"}),
    ("rotate it to the right", {"rotate"}),
    ("it looks fine, don't change anything", set()),
    ("make the colours pop", {"saturation"}),
    ("blur the photo heavily", {"blur"}),
    ("the photo is too dark", {"brightness"}),
    ("اجعلها بالأبيض والأسود وقص النصف الأيسر", {"black_white", "crop"}),
]

def run(mode, request, image=None):
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
        json.dump(request, f)
        path = f.name
    try:
        args = [SMOKE, M + "/vllm-d3-edge-Q8_0.gguf", M + "/mmproj-vllm-d3-edge-Q8_0.gguf", mode, path]
        if image: args.append(image)
        out = subprocess.run(args, capture_output=True, text=True)
        lines = [l for l in out.stdout.splitlines() if l.startswith("{")]
        if not lines:
            return {"error": (out.stderr or out.stdout).strip()[-300:]}
        return json.loads(lines[-1])
    finally:
        os.unlink(path)

def noul_per_tool(instruction, question, image=None):
    request = {"state": {"editor": "photo", "request": instruction},
               "questions": {tid: {"type": "noul", "instructions": question.format(edit=desc)} for tid, desc in TOOLS.items()}}
    d = run("answer", request, image)
    if "error" in d: return d
    return {tid: d["answers"][tid]["noul"] for tid in TOOLS}, d["elapsedMs"]

if __name__ == "__main__":
    variant = sys.argv[1] if len(sys.argv) > 1 else "noul"
    image = sys.argv[2] if len(sys.argv) > 2 else None
    questions = {
        "noul": "Does the request ask for this edit: {edit}?",
        "noul2": "Should this edit be applied to carry out the request? Edit: {edit}",
    }
    if variant in questions:
        total = correct = 0
        for instruction, wanted in CASES:
            result = noul_per_tool(instruction, questions[variant], image)
            if isinstance(result, dict):
                print("ERROR", result); continue
            scores, ms = result
            picked = {t for t, p in scores.items() if p >= 0.5}
            ok = picked == wanted
            total += 1; correct += ok
            print(("OK  " if ok else "MISS"), instruction[:58].ljust(58), "| picked", sorted(picked), "| wanted", sorted(wanted), "| %.0f ms" % ms)
            print("      " + " ".join("%s=%.2f" % (t, p) for t, p in sorted(scores.items(), key=lambda kv: -kv[1])))
        print("exact matches: %d/%d" % (correct, total))

def ask(state, questions, image=None):
    d = run("answer", {"state": state, "questions": questions}, image)
    if "error" in d: raise RuntimeError(d["error"])
    return d["answers"]

def plan_split(instruction, image=None, max_steps=4, next_q=None, any_q=None, more_q=None, verbose=False):
    """Pick with a choice that has no stop option; decide stopping with a separate yes/no."""
    next_q = next_q or "Which of these edits does the request ask for that is not planned yet?"
    any_q = any_q or "Does the request ask for any change to the photo?"
    more_q = more_q or "Does the request ask for another edit that is not planned yet?"
    planned, remaining, trace = [], dict(TOOLS), []
    while len(planned) < max_steps and remaining:
        state = {"editor": "photo", "request": instruction}
        if planned: state["planned"] = [TOOLS[t] for t in planned]
        gate = ask(state, {"more": {"type": "noul", "instructions": more_q if planned else any_q}}, image)["more"]["noul"]
        trace.append("more=%.2f" % gate)
        if gate < 0.5: break
        if len(remaining) == 1:
            tool = next(iter(remaining))
        else:
            answer = ask(state, {"next": {"type": "choice", "instructions": next_q, "criteria": remaining}}, image)["next"]
            tool = answer["choice"]
            trace.append("%s=%.2f" % (tool, answer["probabilities"][tool]))
        planned.append(tool); remaining.pop(tool)
    return planned, trace

if __name__ == "__main__" and len(sys.argv) > 1 and sys.argv[1] == "split":
    image = sys.argv[2] if len(sys.argv) > 2 else None
    correct = 0
    for instruction, wanted in CASES:
        planned, trace = plan_split(instruction, image)
        ok = set(planned) == wanted; correct += ok
        print(("OK  " if ok else "MISS"), instruction[:58].ljust(58), "| planned", planned, "| wanted", sorted(wanted))
        print("      " + " ".join(trace))
    print("exact matches: %d/%d" % (correct, len(CASES)))
