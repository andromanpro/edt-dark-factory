"""Check the exact p2 package, selected installed bundles and live EDT operation contracts."""
import argparse
import gzip
import hashlib
from io import BytesIO
import json
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import url2pathname
import xml.etree.ElementTree as ET
from zipfile import ZipFile

BUNDLES = ("com.codepilot1c.core", "com.codepilot1c.ui")
FEATURE = "com.codepilot1c.feature.feature.group"
REQUIRED_CLASSES = {
    "tools/workspace/WorkspaceCloseProjectTool",
    "tools/workspace/WorkspaceProjectFamilyTool",
    "workspace/WorkspaceProjectFamilyService",
    "edt/validation/CommonModuleFlags",
    "tools/file/BslPostWriteDiagnostics",
}
OPERATIONS = {
    "workspace_close_project": "edt.edit",
    "workspace_switch_project_family": "edt.edit",
    "create_metadata": "edt.edit",
    "run_yaxunit_tests": "edt.edit",
    "edt_infobase_bind": "edt.edit",
    "edt_test_client": "edt.run",
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def verify_package(archive, receipt):
    version = receipt["version"]
    if (receipt.get("status") != "passed" or receipt.get("product_tests_passed", 0) <= 0
            or receipt.get("runtime_tests_passed", 0) <= 0
            or digest(archive.read_bytes()) != receipt["archive_sha256"]):
        raise ValueError("Unqualified package or archive hash mismatch")
    expected = {"plugins/" + name + "_" + version + ".jar" for name in BUNDLES}
    if {b["path"] for b in receipt["bundles"]} != expected or len(receipt["bundles"]) != len(expected):
        raise ValueError("Expected the two qualified core and UI bundles")
    with ZipFile(archive) as site:
        for record in receipt["bundles"] + receipt["dependency_bundles"]:
            path = record["path"]
            if site.namelist().count(path) != 1 or digest(site.read(path)) != record["sha256"]:
                raise ValueError(f"Package entry does not match qualification: {path}")
        with ZipFile(BytesIO(site.read(f"plugins/{BUNDLES[0]}_{version}.jar"))) as core:
            missing = {"com/codepilot1c/core/" + name + ".class" for name in REQUIRED_CLASSES} - set(core.namelist())
            if missing:
                raise ValueError(f"Required classes missing in candidate: {sorted(missing)}")


def verify_contracts(answers):
    for name, entry in OPERATIONS.items():
        tool = answers.get(name, {})
        schema = tool.get("contract", {}).get("inputSchema", {})
        props = schema.get("properties")
        if (tool.get("entry") != entry or schema.get("type") != "object" or not isinstance(props, dict)):
            raise ValueError(f"Invalid or missing live contract: {name}")
        if name == "run_yaxunit_tests" and props.get("async", {}).get("type") != "boolean":
            raise ValueError("Missing asynchronous YAxUnit")
        if name == "edt_infobase_bind" and "refresh" not in props.get("action", {}).get("enum", []):
            raise ValueError("Missing registered database refresh")
        if name == "create_metadata" and "commonModuleType" not in json.dumps(props):
            raise ValueError("Missing common module flags")
        if name == "edt_test_client" and "start" not in props.get("action", {}).get("enum", []):
            raise ValueError("Missing TestClient start")
    return {k: digest(json.dumps(answers[k], sort_keys=True, separators=(",", ":")).encode())
            for k in OPERATIONS}


def verify_installation(edt, receipt):
    # Self-contained distribution used for the Windows qualification stands.
    config = edt / "configuration"
    index = config / "org.eclipse.equinox.simpleconfigurator/bundles.info"
    rows = [s.split(",") for s in index.read_text(encoding="utf-8-sig").splitlines() if s and not s.startswith("#")]
    props = dict(s.split("=", 1) for s in (config / "config.ini").read_text(
        encoding="utf-8-sig").splitlines() if "=" in s and not s.startswith(("#", "!")))
    profile = props["eclipse.p2.profile"]
    registry = edt / "p2/org.eclipse.equinox.p2.engine/profileRegistry" / (profile + ".profile")
    profiles = list(registry.glob("*.profile.gz"))
    if not profiles:
        raise ValueError(f"Missing local p2 profile {profile}")
    current = max(profiles, key=lambda p: int(p.name.split(".")[0]))
    with gzip.open(current) as stream:
        units = ET.parse(stream).findall("./units/unit")
    version = receipt["version"]
    for name in (*BUNDLES, FEATURE):
        if [unit.get("version") for unit in units if unit.get("id") == name] != [version]:
            raise ValueError(f"Unexpected active profile version: {name}")
    actual = {}
    for name in BUNDLES:
        selected = [r for r in rows if r[0] == name]
        if len(selected) != 1 or selected[0][1] != version:
            raise ValueError(f"Unexpected active bundle: {name}")
        path = selected[0][2].removeprefix("reference:")
        if path.startswith("file:"):
            uri = urlsplit(path)
            if uri.netloc:
                raise ValueError("Expected a local bundle")
            binary = Path(url2pathname(uri.path))
        else:
            binary = edt / path
        expected = next(b for b in receipt["bundles"] if b["path"] == f"plugins/{name}_{version}.jar")
        if binary.resolve(strict=True) != (edt / expected["path"]).resolve(strict=True):
            raise ValueError(f"Bundle selected from another installation: {name}")
        actual[name] = digest(binary.read_bytes())
        if actual[name] != expected["sha256"]:
            raise ValueError(f"Installed bundle bytes differ: {name}")
    return {"profile": current.name, "version": version, "bundles": actual, "index_sha256": digest(index.read_bytes())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--archive", required=True, type=Path)
    parser.add_argument("--qualification", required=True, type=Path)
    parser.add_argument("--edt-home", type=Path)
    parser.add_argument("--contracts", type=Path, help="JSON object of the live edt.help responses by operation")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    receipt = json.loads(args.qualification.read_bytes())
    verify_package(args.archive, receipt)
    result = {"archive_sha256": receipt["archive_sha256"], "version": receipt["version"], "checks": ["package"]}
    if args.edt_home:
        result["installation"] = verify_installation(args.edt_home, receipt)
        result["checks"].append("installation")
    if args.contracts:
        if not args.edt_home:
            parser.error("--contracts requires --edt-home")
        result["operations"] = verify_contracts(json.loads(args.contracts.read_bytes()))
        result["checks"].append("contracts")
    result["status"] = "passed"
    with args.output.open("x", encoding="utf-8") as file:
        json.dump(result, file, indent=2)
    print(json.dumps(result))


if __name__ == "__main__":
    main()
