"""Changes to the selected bundle, live contract or tested archive must stop the installation gate."""
import gzip
from hashlib import sha256
from io import BytesIO
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile
from importlib.util import module_from_spec, spec_from_file_location

spec = spec_from_file_location("verified_install", Path(__file__).parents[1] / "verify_installed.py")
guard = module_from_spec(spec)
spec.loader.exec_module(guard)


class InstalledTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.package = self.root / "p2.zip"
        self.receipt = {"status": "passed", "version": "1.4.0.test", "product_tests_passed": 1,
                        "runtime_tests_passed": 1, "dependency_bundles": []}
        self.index = self.root / "configuration/org.eclipse.equinox.simpleconfigurator/bundles.info"
        self.index.parent.mkdir(parents=True)
        (self.root / "configuration/config.ini").write_text("eclipse.p2.profile=DefaultProfile")
        self.profile = self.root / "p2/org.eclipse.equinox.p2.engine/profileRegistry/DefaultProfile.profile"
        self.profile.mkdir(parents=True)
        self.setup_package(guard.REQUIRED_CLASSES)

    def setup_package(self, classes):
        rows = []
        units = []
        entries = []
        version = self.receipt["version"]
        with ZipFile(self.package, "w") as archive:
            for name in guard.BUNDLES:
                path = f"plugins/{name}_{version}.jar"
                jar = self.root / path
                jar.parent.mkdir(exist_ok=True)
                contents = BytesIO()
                with ZipFile(contents, "w") as bundle:
                    if name.endswith(".core"):
                        for clazz in classes:
                            bundle.writestr("com/codepilot1c/core/" + clazz + ".class", b"fixture")
                jar.write_bytes(contents.getvalue())
                archive.write(jar, path)
                entries.append({"path": path, "sha256": sha256(jar.read_bytes()).hexdigest()})
                rows.append(f"{name},{version},{path},4,false")
            self.index.write_text("\n".join(rows) + "\n")
        units = [f'<unit id="{name}" version="{version}"/>' for name in (*guard.BUNDLES, guard.FEATURE)]
        (self.profile / "1.profile.gz").write_bytes(gzip.compress(
            ("<profile><units>" + "".join(units) + "</units></profile>").encode()))
        self.receipt.update(bundles=entries, archive_sha256=sha256(self.package.read_bytes()).hexdigest())

    def test_exact_package_and_install(self):
        guard.verify_package(self.package, self.receipt)
        self.assertEqual(len(guard.verify_installation(self.root, self.receipt)["bundles"]), 2)

    def test_old_class_set_fails_even_with_consistent_version_and_hash(self):
        self.setup_package(guard.REQUIRED_CLASSES - {"edt/validation/CommonModuleFlags"})
        with self.assertRaisesRegex(ValueError, "CommonModuleFlags"):
            guard.verify_package(self.package, self.receipt)

    def test_old_bundle_selection_rejected_even_when_expected_file_exists(self):
        self.index.write_text(self.index.read_text().replace("1.4.0.test", "1.4.0.previous", 1))
        with self.assertRaisesRegex(ValueError, "active bundle"):
            guard.verify_installation(self.root, self.receipt)

    def test_shadow_install_with_same_version(self):
        (self.root / self.receipt["bundles"][0]["path"]).write_bytes(b"untested")
        with self.assertRaisesRegex(ValueError, "bytes differ"):
            guard.verify_installation(self.root, self.receipt)

    def test_newest_profile_takes_precedence(self):
        (self.profile / "10.profile.gz").write_bytes(gzip.compress(b"<profile><units/></profile>"))
        with self.assertRaisesRegex(ValueError, "profile version"):
            guard.verify_installation(self.root, self.receipt)

    def test_changed_archive_refused(self):
        self.package.write_bytes(b"other")
        with self.assertRaisesRegex(ValueError, "archive hash"):
            guard.verify_package(self.package, self.receipt)

    def test_missing_operation_or_option_stops_qualification(self):
        props = {"action": {"enum": ["start", "refresh"]}, "async": {"type": "boolean"},
                 "properties": {"description": "commonModuleType"}}
        live = {k: {"entry": v, "contract": {"inputSchema": {"type": "object", "properties": props}}}
                for k, v in guard.OPERATIONS.items()}
        self.assertEqual(set(guard.verify_contracts(live)), set(guard.OPERATIONS))
        for name in live:
            with self.subTest(operation=name), self.assertRaises(ValueError):
                guard.verify_contracts({k: v for k, v in live.items() if k != name})
        del props["async"]
        with self.assertRaisesRegex(ValueError, "YAxUnit"):
            guard.verify_contracts(live)
