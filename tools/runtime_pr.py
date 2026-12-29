"""Open a review-only PR for a published runtime using the GitHub CLI."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess

from runtimes import FILES, runtime_tag, valid_tag

LOCK = "runtimes.lock.json"


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def release_entry(name, tag):
    arch = "arm64-x86_64" if name == "wine" else "arm64"
    asset = f"muplar-{name}-runtime-macos-{arch}.tar.gz"
    release = json.loads(run("gh", "api", f"repos/{{owner}}/{{repo}}/releases/tags/{tag}"))
    if release["draft"] or release["tag_name"] != tag:
        raise ValueError(f"Expected a published release for {tag}")
    assets = {a["name"]: a for a in release["assets"] if a["state"] == "uploaded"}
    # JDK 1.0.0 was ARM64-only despite its original dual-architecture filename.
    if tag == "jdk-runtime-1.0.0" and asset not in assets:
        asset = "muplar-jdk-runtime-macos-arm64-x86_64.tar.gz"
    if asset not in assets or asset + ".sha256" not in assets:
        raise ValueError(f"Missing archive or checksum for {tag}")
    checksum = run("gh", "release", "download", tag, "--pattern", asset + ".sha256", "--output", "-")
    parts = checksum.split()
    if (len(parts) != 2 or parts[1] != asset or not re.fullmatch("[0-9a-f]{64}", parts[0])
            or assets[asset].get("digest") != "sha256:" + parts[0]):
        raise ValueError(f"Published checksum does not match the GitHub digest for {asset}")
    return dict(tag=tag, asset=asset, sha256=parts[0])


def updated_lock(original, name, entry):
    data = json.loads(original)
    if data["schemaVersion"] != 1 or name not in data["runtimes"]:
        raise ValueError("Unsupported runtime lockfile")
    current = data["runtimes"][name]
    if current == entry:
        return original
    if current and current["tag"] == entry["tag"]:
        raise ValueError("A published tag changed. Publish a new version instead.")
    data["runtimes"][name] = entry
    return json.dumps(data, indent=2) + "\n"


def propose(name, version, base):
    # The JDK publisher passes the exact tag, including its Java major.
    if name == "jdk" and valid_tag(name, version):
        tag = version
    else:
        tag = runtime_tag(name, version)
    entry = release_entry(name, tag)
    original = Path(LOCK).read_text()
    updated = updated_lock(original, name, entry)
    if updated == original:
        print(f"{tag} is already pinned on {base}.")
        return

    branch = f"runtime-pins/{tag}"
    remote = f"refs/remotes/origin/{branch}"
    title = f"Pin {tag}"
    if run("git", "branch", "--remotes", "--list", f"origin/{branch}"):
        # A previous attempt may have pushed before PR creation failed.
        ancestor = run("git", "merge-base", "HEAD", remote)
        before = run("git", "show", f"{ancestor}:{LOCK}") + "\n"
        if (run("git", "diff", "--name-only", ancestor, remote) != LOCK
                or run("git", "show", f"{remote}:{LOCK}") != updated_lock(before, name, entry).strip()):
            raise ValueError(f"Unexpected changes on {branch}. Review the existing branch.")
    else:
        Path(LOCK).write_text(updated)
        run("git", "add", "--", LOCK)
        run("git", "-c", "user.name=github-actions[bot]", "-c",
            "user.email=41898282+github-actions[bot]@users.noreply.github.com",
            "commit", "-m", title, "--", LOCK)
        run("git", "push", "origin", f"HEAD:refs/heads/{branch}")

    url = run("gh", "pr", "list", "--base", base, "--head", branch, "--state", "open",
              "--json", "url,isCrossRepository", "--jq", ".[] | select(.isCrossRepository == false) | .url")
    if not url:
        release = f"{os.environ['GITHUB_SERVER_URL']}/{os.environ['GITHUB_REPOSITORY']}/releases/tag/{tag}"
        body = (f"Use [{tag}]({release}) for {name}.\n\n"
                f"Archive: `{entry['asset']}`\n\nSHA-256: `{entry['sha256']}`\n\n"
                "Review the dependency change and CI results before merging.")
        url = run("gh", "pr", "create", "--base", base, "--head", branch,
                  "--title", title, "--body", body)
    print(url)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(f"Review [{tag}]({url}) and merge manually after CI passes.", file=summary)
    with open(os.environ["GITHUB_OUTPUT"], "a") as outputs:
        print(f"branch={branch}", file=outputs)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("component", choices=FILES)
    parser.add_argument("version")
    parser.add_argument("base")
    args = parser.parse_args()
    propose(args.component, args.version, args.base)
