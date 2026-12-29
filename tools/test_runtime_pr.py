"""Exercise Git operations locally, with GitHub CLI responses simulated."""
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import runtime_pr as pr

SHA = "1" * 64
TAG = "angle-runtime-1.0.0"
ASSET = "muplar-angle-runtime-macos-arm64.tar.gz"


def release(tag, asset):
    return json.dumps({"draft": False, "tag_name": tag, "assets": [
        {"name": asset, "state": "uploaded", "digest": "sha256:" + SHA},
        {"name": asset + ".sha256", "state": "uploaded"},
    ]})


class ReleaseTests(unittest.TestCase):
    def test_all_publishers(self):
        for name in ("wine", "jdk", "angle", "elfuse", "wayland"):
            arch = "arm64-x86_64" if name == "wine" else "arm64"
            asset = f"muplar-{name}-runtime-macos-{arch}.tar.gz"
            tag = "jdk-runtime-25-1.0.0" if name == "jdk" else f"{name}-runtime-1.0.0"
            with self.subTest(name=name), patch.object(pr, "run", side_effect=[
                    release(tag, asset), f"{SHA}  {asset}"]):
                self.assertEqual(pr.release_entry(name, tag), dict(tag=tag, asset=asset, sha256=SHA))

    def test_jdk_pr_tag_selection(self):
        for value, expected in [("1.0.0", "jdk-runtime-25-1.0.0"),
                                ("25-1.0.0", "jdk-runtime-25-1.0.0"),
                                ("jdk-runtime-25-1.0.0", "jdk-runtime-25-1.0.0"),
                                ("jdk-runtime-1.0.0", "jdk-runtime-1.0.0")]:
            with self.subTest(value=value), patch.object(pr, "release_entry", side_effect=LookupError) as lookup:
                with self.assertRaises(LookupError):
                    pr.propose("jdk", value, "main")
                lookup.assert_called_once_with("jdk", expected)

    def test_original_jdk_asset_name(self):
        tag = "jdk-runtime-1.0.0"
        asset = "muplar-jdk-runtime-macos-arm64-x86_64.tar.gz"
        with patch.object(pr, "run", side_effect=[release(tag, asset), f"{SHA}  {asset}"]):
            self.assertEqual(pr.release_entry("jdk", tag)["asset"], asset)

    def test_reject_bad_release(self):
        for metadata, checksum in [
                (release(TAG, ASSET), f"{'2' * 64}  {ASSET}"),
                (release(TAG, ASSET), f"{SHA}  unrelated.tar.gz"),
                (release(TAG, "other.tar.gz"), f"{SHA}  {ASSET}"),
                (release("other", ASSET), f"{SHA}  {ASSET}")]:
            with patch.object(pr, "run", side_effect=[metadata, checksum]):
                with self.assertRaises(ValueError):
                    pr.release_entry("angle", TAG)

    def test_reject_changed_tag(self):
        data = {"schemaVersion": 1, "runtimes": {"angle": {"tag": TAG, "sha256": SHA}}}
        with self.assertRaises(ValueError):
            pr.updated_lock(json.dumps(data), "angle", {"tag": TAG, "sha256": "2" * 64})


class PullRequestTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        lock = Path(pr.__file__).resolve().parents[1] / pr.LOCK
        self.original = json.loads(lock.read_text())
        self.original["runtimes"]["angle"] = None
        os.chdir(temp.name)
        self.git("init", "-q", "--bare", "remote.git")
        self.git("init", "-q", "-b", "main", "repo")
        os.chdir("repo")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "user.name", "Test")
        self.git("config", "commit.gpgsign", "false")
        self.git("remote", "add", "origin", "../remote.git")
        Path(pr.LOCK).write_text(json.dumps(self.original, indent=2) + "\n")
        self.git("add", pr.LOCK)
        self.git("commit", "-qm", "base")
        self.git("push", "-q", "origin", "main")
        self.created = 0
        self.branch = "runtime-pins/" + TAG
        env = patch.dict(os.environ, GITHUB_SERVER_URL="https://github.com",
                         GITHUB_REPOSITORY="example/repo", GITHUB_OUTPUT="outputs",
                         GITHUB_STEP_SUMMARY="summary")
        env.start()
        self.addCleanup(env.stop)

    @staticmethod
    def git(*args):
        return pr.run("git", *args)

    def propose(self):
        real = pr.run

        def fake(*args):
            if args[0] == "git":
                return real(*args)
            if args[:2] == ("gh", "api"):
                return release(TAG, ASSET)
            if args[:3] == ("gh", "release", "download"):
                return f"{SHA}  {ASSET}"
            if args[:3] == ("gh", "pr", "create"):
                self.created += 1
            elif args[:3] != ("gh", "pr", "list"):
                self.fail(f"Unexpected command {args}")
            return "https://github.com/example/repo/pull/1" if self.created else ""

        with patch.object(pr, "run", side_effect=fake):
            pr.propose("angle", "1.0.0", "main")

    def test_publish_retry_and_merged_noop(self):
        self.propose()
        expected = self.original.copy()
        expected["runtimes"] = dict(self.original["runtimes"], angle=dict(tag=TAG, asset=ASSET, sha256=SHA))
        self.assertEqual(json.loads(self.git("show", f"origin/{self.branch}:{pr.LOCK}")), expected)
        self.assertEqual(json.loads(self.git("show", f"origin/main:{pr.LOCK}")), self.original)
        self.assertEqual(Path("outputs").read_text(), f"branch={self.branch}\n")
        self.git("reset", "--hard", "origin/main")
        self.propose()
        self.assertEqual(self.created, 1)
        self.git("merge", "--ff-only", f"origin/{self.branch}")
        Path("outputs").write_text("")
        self.propose()
        self.assertEqual(Path("outputs").read_text(), "")

    def test_retry_after_pr_creation_failure(self):
        self.propose()
        self.git("reset", "--hard", "origin/main")
        self.created = 0
        self.propose()
        self.assertEqual(self.created, 1)

    def test_reject_unrelated_branch_changes(self):
        self.propose()
        Path("other").write_text("unexpected")
        self.git("add", "other")
        self.git("commit", "-qm", "other")
        self.git("push", "-q", "origin", f"HEAD:{self.branch}")
        self.git("reset", "--hard", "origin/main")
        with self.assertRaisesRegex(ValueError, "Unexpected changes"):
            self.propose()


if __name__ == "__main__":
    unittest.main()
