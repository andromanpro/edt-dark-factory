"""Run additional EDT suites in independent JVMs. Native SWT is opt-in."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
DEVELOPMENT = "com.codepilot1c.core.edt.development."
VIEWS = "com.codepilot1c.ui.views."
ISOLATED = {DEVELOPMENT + "SourceReceiptDefaultMetricsEnabledTest",
            DEVELOPMENT + "SourceReceiptDefaultMetricsFailureTest",
            VIEWS + "ChatProfilePreferencePersistenceTest"}
SWT = {VIEWS + "BrowserChatPanelToolCallTest", VIEWS + "ChatProfileSelectorKeyboardBindingTest"}


def suites():
    enabled = set((ROOT / "agent-bridge/test-suite.txt").read_text(encoding="utf-8").splitlines())
    declared = set()
    for package in ("core", "ui"):
        base = ROOT / f"bundles/com.codepilot1c.{package}.tests/src"
        for path in base.rglob("*.java"):
            if re.search(r"@(?:org[.]junit[.])?Test\b", path.read_text(encoding="utf-8-sig")):
                declared.add(".".join(path.relative_to(base).with_suffix("").parts))
    rest = declared - enabled
    missing = (ISOLATED | SWT) - rest
    if missing or not (rest - ISOLATED - SWT):
        raise ValueError(f"Check supplemental class partition, missing {sorted(missing)}")
    yield "shared", sorted(rest - ISOLATED - SWT)
    for name in sorted(ISOLATED):
        yield name.split(".")[-1], [name]
    yield "swt", sorted(SWT)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build", required=True, type=Path)
    parser.add_argument("--java-home", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--native-swt", action="store_true")
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    results = []
    build = args.build.resolve(strict=True)
    metadata = json.loads((build / "build.json").read_bytes())
    expected = {p: sha256(Path(p).read_bytes()).hexdigest() for p in metadata["artifacts"]}
    for kind, classes in suites():
        if kind == "swt" and not args.native_swt:
            continue
        manifest = output / (kind + ".json")
        manifest.write_text(json.dumps({"classes": classes}, indent=2), encoding="utf-8")
        cmd = [sys.executable, "-B", str(ROOT / "tools/test-agent-bridge.py"), "--build", str(build),
               "--java-home", str(args.java_home.resolve(strict=True)), "--supplemental-manifest", str(manifest)]
        if kind == "swt":
            cmd.append("--native-swt")
        log = output / (kind + ".log")
        with log.open("wb") as stream:
            subprocess.run(cmd, check=True, stdout=stream, stderr=subprocess.STDOUT, cwd=ROOT, timeout=1200)
        result = json.loads(log.read_text(encoding="utf-8").splitlines()[-1])
        receipt = json.loads(Path(result["report"]).read_bytes())
        if (receipt["artifact_hashes"] != expected or receipt["test_classes"] != classes
                or receipt["status"] != "passed" or receipt["tests_failed"] or receipt["tests_passed"] < 1):
            raise RuntimeError(f"Invalid evidence for {kind}")
        results.append({"group": kind, "class_count": len(classes), "report": result["report"],
                        "tests_passed": receipt["tests_passed"], "tests_skipped": receipt["tests_skipped"]})
        print(json.dumps(results[-1]), flush=True)
    final = {"status": "passed", "artifact_hashes": expected, "groups": results,
             "not_run": [] if args.native_swt else sorted(SWT)}
    (output / "result.json").write_text(json.dumps(final, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
