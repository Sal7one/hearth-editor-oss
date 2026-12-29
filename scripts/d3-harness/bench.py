"""Run the 17 planner cases in one resident session (d3_smoke plans), on the Mac or on the phone.
usage: bench.py host|phone <image|-> [key=value ...]   (extra plan request fields, JSON values)"""
import json, os, subprocess, sys, tempfile
HERE = os.path.dirname(os.path.abspath(sys.argv[0]))
sys.path.insert(0, HERE)
import native_plan as np_

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
M = REPO + "/research/oss/models/d3-edge-e59a4bd76e00c243e08f01182f55fd1893142d95"
PHONE = "/data/local/tmp/hearth-d3"

def run(where, image, extra, cases=None):
    cases = cases or np_.CASES
    tmp = tempfile.mkdtemp(prefix="bench-")
    names = []
    for i, (instruction, _) in enumerate(cases):
        name = "case%02d.json" % i
        json.dump(np_.request(instruction, False, extra), open(os.path.join(tmp, name), "w"))
        names.append(name)
    if where == "host":
        pass
        args = [REPO + "/build/d3-host/d3_smoke", M + "/vllm-d3-edge-Q8_0.gguf", M + "/mmproj-vllm-d3-edge-Q8_0.gguf",
                "plans", image or "-"] + [os.path.join(tmp, n) for n in names]
        out = subprocess.run(args, capture_output=True, text=True)
    else:
        env = dict(os.environ)  # set ANDROID_SERIAL to pick the phone
        subprocess.run(["adb", "shell", "rm -rf %s/cases && mkdir -p %s/cases" % (PHONE, PHONE)], env=env, check=True)
        subprocess.run(["adb", "push"] + [os.path.join(tmp, n) for n in names] + [PHONE + "/cases/"], env=env, check=True, capture_output=True)
        remote_image = "-"
        if image:
            subprocess.run(["adb", "push", image, PHONE + "/bench-image"], env=env, check=True, capture_output=True)
            remote_image = "bench-image"
        cmd = "cd %s && ./d3_smoke vllm-d3-edge-Q8_0.gguf mmproj-vllm-d3-edge-Q8_0.gguf plans %s %s" % (
            PHONE, remote_image, " ".join("cases/" + n for n in names))
        out = subprocess.run(["adb", "shell", cmd], env=env, capture_output=True, text=True)
    lines = [json.loads(l) for l in out.stdout.splitlines() if l.startswith("{")]
    if len(lines) != len(cases):
        print("ERROR", (out.stderr or out.stdout)[-600:]); sys.exit(1)
    return lines

def report(lines, cases=None, verbose=True):
    cases = cases or np_.CASES
    exact = passes = tokens = ms = 0
    for (instruction, wanted), d in zip(cases, lines):
        steps = d["steps"]
        got = {np_.family(s["tool"]) for s in steps if s.get("confident", True)}
        optional = [np_.family(s["tool"]) for s in steps if not s.get("confident", True)]
        ok = got == wanted; exact += ok; passes += d["passes"]; tokens += d.get("tokens", 0); ms += d["elapsedMs"]
        if verbose:
            print(("OK  " if ok else "MISS"), instruction[:44].ljust(44), "|", ",".join(sorted(got)).ljust(30),
                  ("| also " + ",".join(optional)).ljust(34) if optional else "".ljust(34),
                  "| %d passes %5d tok %6.0f ms" % (d["passes"], d.get("tokens", 0), d["elapsedMs"]))
    n = len(cases)
    print("exact %d/%d | mean passes %.1f | mean tokens %.0f | mean %.0f ms | first-request image encode %.0f ms" % (
        exact, n, passes / n, tokens / n, ms / n, lines[0]["imageEncodeMs"]))

if __name__ == "__main__":
    where = sys.argv[1]
    image = None if sys.argv[2] == "-" else sys.argv[2]
    extra = {k: json.loads(v) for k, v in (a.split("=", 1) for a in sys.argv[3:])}
    lines = run(where, image, extra or None)
    json.dump(lines, open(os.path.join(tempfile.gettempdir(), "bench-last-%s.json" % where), "w"))
    report(lines)
