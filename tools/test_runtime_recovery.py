import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import recover_runtime as recovery


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.run_info = dict(head_repository={"full_name": "example/repo"}, head_branch="main",
                             event="workflow_dispatch", status="completed", conclusion="failure",
                             path=".github/workflows/build-wine-runtime.yml", head_sha="b" * 40)

    def test_untrusted_or_wrong_source(self):
        for change in [dict(head_branch="other"), dict(event="pull_request"), dict(status="in_progress"),
                       dict(head_repository={"full_name": "fork/repo"}), dict(path="another.yml")]:
            with self.subTest(change=change), self.assertRaises(ValueError):
                recovery.source_sha({**self.run_info, **change}, "example/repo", "main", "wine")

    def test_recover_completed_build_even_if_publish_failed(self):
        for component in ["wine", "jdk", "angle", "elfuse", "wayland"]:
            with self.subTest(component=component), tempfile.TemporaryDirectory() as tmp:
                original = Path.cwd()
                try:
                    os.chdir(tmp)
                    self.recover(component)
                finally:
                    os.chdir(original)

    def recover(self, component):
        workflow = "native" if component in recovery.MODULES else component
        self.run_info["path"] = f".github/workflows/build-{workflow}-runtime.yml"
        tag = recovery.runtime_tag(component, "1.1.0")
        arch = "arm64-x86_64" if component == "wine" else "arm64"
        archive = f"muplar-{component}-runtime-macos-{arch}.tar.gz"
        dist = Path("dist")

        def download(args, check):
            artifact = {"wine": "muplar-wine-runtime", "jdk": "muplar-jdk-runtime-macos-arm64"}.get(component, tag)
            self.assertEqual(args, ["gh", "run", "download", "52655492323", "--repo", "example/repo",
                                    "--name", artifact, "--dir", "dist"])
            (dist / archive).write_bytes(b"runtime")
            digest = recovery.digest(dist / archive)
            (dist / (archive + ".sha256")).write_text(f"{digest}  {archive}\n")
            if component in recovery.MODULES:
                entry = {component: dict(tag=tag, asset=archive, sha256=digest)}
                (dist / (component + ".lock.json")).write_text(json.dumps(entry))

        with patch.dict(os.environ, BUILD_RUN="52655492323", GITHUB_REPOSITORY="example/repo",
                        COMPONENT=component, VERSION="1.1.0", DEFAULT_BRANCH="main", GITHUB_OUTPUT="out"), \
                patch("subprocess.check_output", return_value=json.dumps(self.run_info)), \
                patch("subprocess.run", side_effect=download):
            recovery.main()
        self.assertEqual(Path("out").read_text(), f"tag={tag}\nsha={'b' * 40}\narchive={archive}\n")
        (dist / archive).write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "checksum"):
            recovery.verify(dist, component, tag, archive)
        (dist / "extra").touch()
        with self.assertRaisesRegex(ValueError, "Unexpected"):
            recovery.verify(dist, component, tag, archive)
