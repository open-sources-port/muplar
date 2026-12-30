"""Recover a runtime artifact without executing code from the original run."""
import json
import os
from pathlib import Path
import re
import subprocess

from runtimes import MODULES, digest, runtime_tag


def source_sha(run, repo, branch, component):
    workflow = "native" if component in MODULES else component
    if (run["head_repository"]["full_name"] != repo or run["head_branch"] != branch
            or run["event"] != "workflow_dispatch" or run["status"] != "completed"
            or run["path"] != f".github/workflows/build-{workflow}-runtime.yml"
            or not re.fullmatch(r"[0-9a-f]{40}", run["head_sha"])):
        raise ValueError("Expected a completed manual runtime build from the default branch")
    return run["head_sha"]


def verify(dist, component, tag, archive):
    files = {archive, archive + ".sha256"}
    if component in MODULES:
        files.add(component + ".lock.json")
    if ({p.name for p in dist.iterdir()} != files
            or any(p.is_symlink() or not p.is_file() for p in dist.iterdir())):
        raise ValueError("Unexpected runtime artifact contents")
    checksum = digest(dist / archive)
    if (dist / (archive + ".sha256")).read_text().split() != [checksum, archive]:
        raise ValueError("Runtime checksum or archive name mismatch")
    if component in MODULES:
        entry = json.loads((dist / (component + ".lock.json")).read_text())
        if entry != {component: dict(tag=tag, asset=archive, sha256=checksum)}:
            raise ValueError("Native runtime lockfile mismatch")


def main():
    run_id = os.environ["BUILD_RUN"]
    if not re.fullmatch(r"[1-9][0-9]*", run_id):
        raise ValueError("Enter a numeric GitHub Actions run ID")
    repo = os.environ["GITHUB_REPOSITORY"]
    component = os.environ["COMPONENT"]
    tag = runtime_tag(component, os.environ["VERSION"])
    run = json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/actions/runs/{run_id}"]))
    sha = source_sha(run, repo, os.environ["DEFAULT_BRANCH"], component)
    arch = "arm64-x86_64" if component == "wine" else "arm64"
    archive = f"muplar-{component}-runtime-macos-{arch}.tar.gz"
    artifact = {"wine": "muplar-wine-runtime", "jdk": "muplar-jdk-runtime-macos-arm64"}.get(component, tag)
    dist = Path("dist")
    dist.mkdir()
    print(f"Recovering {artifact} at {sha} as {tag}", flush=True)
    subprocess.run(["gh", "run", "download", run_id, "--repo", repo,
                    "--name", artifact, "--dir", str(dist)], check=True)
    verify(dist, component, tag, archive)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(f"tag={tag}\nsha={sha}\narchive={archive}", file=output)


if __name__ == "__main__":
    main()
