# Runtime packages on macOS arm64

The application version and dependency versions advance independently.
`runtimes.lock.json` records the release tag, filename and SHA-256 of each
published dependency used by a build. A null entry means there is no approved
package yet. A failed download, digest mismatch or incompatible package stops
configuration.

| Component | With a pin | With a null entry |
| --- | --- | --- |
| Wine + DXMT | Restore the combined Wine prefix | Configuration fails in prebuilt mode |
| JDK | Restore the build JDK | Use the local JDK or JAVA_HOME. CI installs Temurin 21 |
| ANGLE | Restore both dylibs and public headers | Build with GN and Ninja |
| elfuse | Restore libelfuse.a and three generated headers | Build with Make |
| Wayland | Restore the Rust static library | Build with Cargo |

Keep the elfuse and muplar-wayland submodules at their recorded commits.
Muplar still compiles their C and Objective-C sources. The original
`jdk-runtime-21-001` archive lacks Java launchers. Leave JDK unpinned until
a complete release is available.

## Local build

Start with the prerequisites in the README, Android SDK build-tools and a
platform providing android.jar, Python 3, and JDK 21. Set JAVA_HOME or run
`tools/setup-jdk.sh`. From a checkout of the application, run

```bash
git submodule update --init -- third_party/elfuse third_party/muplar-wayland
zsh platform/android-aarch64/compat/launcher3/fetch-official-apk.sh
./tools/build-all-local-only.sh
```

For daily development, use `./tools/build-and-run-instance-manager.sh` to
build the app and test fixtures and then launch the manager. Both wrappers
accept the same options and set their CMake switches on every invocation.

| Options | Effect |
| --- | --- |
| No flags | Incremental build using pinned packages and cached native libraries |
| `--clean` | Recreate application outputs and CMake state while retaining dependencies |
| `--build-angle` | Build ANGLE from the Git index pin and reuse other packages |
| `--from-source` | Select native source targets and use your local JDK |
| `--clean-all --from-source` | Clear build caches and rebuild native dependencies from source |

Both clean modes preserve the Launcher3 input. `--clean-all` also clears
the local Wine prefix under `build/`, downloaded runtime archives, extracted
packages, and the generated elfuse, Wayland and ANGLE build directories.
It leaves Git checkouts and the installed JDK in place. The ANGLE source
script checks out the indexed revision if your checkout differs. Stage an
intentional submodule update first. Source builds of Wine require Wine
and DXMT submodules and the x86_64 toolchain.

The wrappers stage unpinned libraries after a successful default application
build. Explicit source builds do not replace their cached counterparts.
For a quick app-only rebuild and launch with the current CMake configuration,
run `./tools/run-instance-manager.sh`. To launch an existing bundle without
building, pass `--launch-only` to that script.

### Manual CMake configuration

For custom settings, configure and build directly instead of using the wrappers.

```bash
sh tools/configure-build.sh -DMUPLAR_USE_PREBUILT=ON -DMUPLAR_USE_NATIVE_CACHE=ON
cmake --build build --target elfuse_external
cmake --build build
```

ANGLE initializes its own checkout when building from source. The first
uncached build needs the source toolchains for all unpinned libraries.
Archives are cached under `build/runtime-cache` by digest and extracted to
`build/prebuilt`. If an extracted package is damaged, remove only the affected
digest directory and configure again.

Use `-DMUPLAR_BUILD_ANGLE_FROM_SOURCE=ON` to work on ANGLE. Equivalent
overrides are available for ELFUSE, WAYLAND, WINE and JDK. The JDK override
uses your installed tools. Wine source builds need the Wine and DXMT
submodules and their x86_64 toolchain. CMake remembers switches across runs.
Set the override back to OFF to resume using packages. The default for a new
local build tree is `-DMUPLAR_USE_PREBUILT=OFF`, which preserves the original
source workflow.

## CI and releases

CI restores compiled outputs for unpinned native libraries by submodule
revision, build recipe, runner architecture and Xcode/SDK version. It also
uses ccache. A cold CI build stages these libraries after the app builds.
Release builds skip those two caches and use verified archives or build from
source. The archive cache can be shared because the lockfile digest is checked
on every configure.

To reuse an existing clean local source build of the unpinned libraries,
run the following once before configuring again.

```bash
for name in angle elfuse wayland; do
  python3 tools/runtimes.py cache "$name"
done
sh tools/configure-build.sh -DMUPLAR_USE_PREBUILT=ON -DMUPLAR_USE_NATIVE_CACHE=ON
```

Disable the native cache for local dependency edits. If a recipe or submodule
changes, remove the corresponding stale `build/native-cache/<name>` directory
before staging a fresh build.

## Package versions

Enter only `MAJOR.MINOR.PATCH` in each runtime workflow. Use a major bump
for incompatible changes, a minor bump for compatible additions and a patch
bump for fixes or repackaging. For example, a packaging fix moves ANGLE from
`1.0.0` to `1.0.1` without changing the app or other dependencies.
The JDK publisher runs on `ubuntu-latest` and downloads Temurin 25 for
macOS ARM64 (`os=mac`, `architecture=aarch64`). It checks the upstream digest,
packages only `third_party/jdk-bin/macos-aarch64`, then verifies the extracted
archive's Java version, platform, executable permissions and ARM64 Mach-O
headers. The macOS build runs the pinned `java`, `javac` and `jar` launchers.
New archives use `muplar-jdk-runtime-macos-arm64.tar.gz`. The existing
`1.0.0` release retains its original filename.

Enter `1.0.0` to publish `jdk-runtime-25-1.0.0`. The workflow uses
`JDK_MAJOR` in `tools/runtimes.py` for the tag, Temurin download and archive
checks. An explicit `25-1.0.0` produces the same tag. A mismatched major
is rejected before downloading anything.

**Open runtime lockfile PR** uses the same convention for JDK packages.
For the earlier unprefixed release, enter the exact tag `jdk-runtime-1.0.0`.
The resolver still reads
the two original tags, `wine-runtime-001` and `jdk-runtime-21-001`.

## Publishing a library

The first time you use automatic PRs, check **Settings → Actions → General →
Workflow permissions**. GitHub Actions needs permission to create pull requests.
The option is named **Allow GitHub Actions to create and approve pull requests**.
An organization policy may control it. The workflow uses the built-in token
and leaves approval and merging to a maintainer.

1. For ANGLE, elfuse or Wayland, run **Build native macOS runtime**, select
   the component and enter a version such as `1.0.0`. For Wine or JDK, run
   the component's dedicated build workflow with the version. All three
   workflows publish a versioned GitHub pre-release after packaging succeeds.
2. Leave **Open a lockfile PR after publication** checked. Once publication
   succeeds, the workflow compares the uploaded SHA-256 file with GitHub's
   archive digest and opens a PR against the default branch. Only the selected
   entry in `runtimes.lock.json` changes. Uncheck this option to publish alone.
3. Follow the PR link in the workflow summary. CI runs explicitly on the
   proposed branch. If GitHub also shows a pending pull request check, a
   maintainer may need to approve that run. Check the native submodule and
   build recipe match the release, review CI, and merge manually. Builds on
   the default branch use the new pin after merge.

For example, publishing `angle-runtime-1.0.0` proposes a change on
`runtime-pins/angle-runtime-1.0.0`. If the PR step fails or you published
without requesting a PR, run **Open runtime lockfile PR** with the same
component and version. This reuses the existing release and matching open PR.
It stops on unexpected branch changes and skips a pin already on the default
branch. To roll back, revert the pin and any accompanying submodule update.

For a local packaging check after building the source target, run
`python3 tools/runtimes.py package angle --version 1.0.0`.
Check the outputs in `dist/` with `shasum -a 256 -c *.tar.gz.sha256`
from that directory. Run `python3 -B tools/test_runtimes.py` and
`python3 -B tools/test_runtime_pr.py` for offline tests.

Application tags such as `v0.2.0-dev.1`, `v0.2.0-beta.1` and `v0.2.0-rc.1`
create pre-releases. A plain version such as `v0.2.0` creates a regular
release. Publishing workflows fail if the GitHub release already exists.

### Retry a Wine release

The macOS job builds Wine and DXMT and saves the archive and checksum for
30 days. The Ubuntu `publish` job verifies the checksum and creates the
pre-release. If publication fails, check the error and whether GitHub already
created a draft or release. After resolving the issue, choose **Re-run failed
jobs** while the artifact is available. The successful macOS job is reused.
The optional lockfile job runs after publication.

### Recover a stored runtime on GitHub

Use **Publish existing runtime** on the default branch. Enter the original
Actions run ID (the number after `/runs/`), component and package version.
For example, run `52655492323`, `wine`, `1.1.0` targets `wine-runtime-1.1.0`.
Leave the lockfile PR enabled only if GitHub Actions may open PRs.
The source must be a completed manual build on the default branch with an
unexpired artifact. A failed publication is fine. The Ubuntu runner downloads
the artifact, checks the files and SHA-256, and publishes a pre-release at the
source commit. It never rebuilds or replaces existing assets.

If release creation returns HTTP 403 even after you push the correct tag,
a maintainer can publish an empty pre-release on that exact tag in GitHub.
Use this option only if published releases are mutable. Start a new
**Publish existing runtime** run from the updated default branch. It verifies
the tag against the build commit and uploads the files directly from Ubuntu.
It refuses drafts, stable releases, immutable releases and releases that
already have attached assets. Asset uploads still require write access.

Wine and JDK artifact names omit the version, so confirm the original version
in the build log. For JDK, check that the original Java major still matches
`JDK_MAJOR` in `tools/runtimes.py`. Native artifacts must match the requested tag.

Wine publication and recovery use the built-in token unless the repository
secret `RELEASE_TOKEN` is set. If the built-in token cannot publish, use a
token scoped to this repository with release and tag creation access. The
secret is only passed to the publishing step. Lockfile PRs still use the
built-in token.

For a local CLI alternative, download the
`muplar-wine-runtime` artifact and extract the outer ZIP. From the directory
containing the two files, use an authenticated GitHub CLI with release access.
Set `TAG` to the intended runtime tag and `SHA` to the source commit checked
out in that run. Verify any existing tag points to that commit.

```bash
archive=muplar-wine-runtime-macos-arm64-x86_64.tar.gz
shasum -a 256 -c "$archive.sha256" &&
  gh release create "${TAG:?}" "$archive" "$archive.sha256" \
    --repo open-sources-port/muplar --target "${SHA:?}" \
    --title "Muplar $TAG" --prerelease --latest=false
```

For a release already created without assets, use `gh release upload` with
the same tag and both verified files. After manual publication, run **Open
runtime lockfile PR** separately if you want to adopt the version.

### Wine build dependencies

The Wine workflow saves `build/wine-prefix` after Wine installs and before
DXMT modifies it. An exact cache hit skips Wine compilation and still builds
DXMT. A change to Wine's revision, build script, CMake recipe, workflow,
runner architecture, macOS, Xcode, SDK or Homebrew pins invalidates the key.
On a miss, CI restores up to 2 GB of cached Wine compiler output from the
same toolchain. Intel Homebrew's `ccache` wraps Clang and both MinGW targets
during Make. It checks each compilation separately, so a Wine update can reuse
unchanged objects. Configuration, linking, installation and DXMT still run.
The first build with an empty compiler cache populates it. Check **Build Wine**
for the cache hit and miss counts. A prefix hit skips the compiler cache entirely.

Local builds keep their existing behavior by default. To opt in, install
`arch -x86_64 /usr/local/bin/brew install ccache` and set
`MUPLAR_WINE_CCACHE=1` when running a Wine source build. An existing
`build/wine-prefix/bin/wine` still skips compilation.

The Wine workflow pins Intel Homebrew and its formula repository so Rosetta
can install prebuilt packages. Native ARM64 CMake and Ninja use the runner's
Homebrew. When upgrading dependencies or the runner image, update
`WINE_BREW_REV` and `WINE_CORE_REV` together in `build-wine-runtime.yml`.
Check that the selected macOS version has compatible Intel bottles for the
listed packages and their dependencies, including Meson's Python. Changing
either revision refreshes the download cache. The Intel installation step
has a 30-minute limit to catch unexpected source builds.
