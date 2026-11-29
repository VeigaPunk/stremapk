# F-Droid inclusion assessment: 0.2.1

This is a **reference recipe**, not a submission, listing or endorsement. The project uses F-Droid's published criteria as a packaging standard. A GitHub release and passing metadata lint are not main-repository approval. Evidence and remaining conditions:

| [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) / [Build Metadata Reference](https://f-droid.org/docs/Build_Metadata_Reference/) | Status in this release |
|---|---|
| Free Software Requirement; Metadata `License`: “There can only be one license listed here” | **Met for declaration and identified code grants:** `GPL-2.0-only`; component texts, credits and inventories are in [NOTICE](NOTICE.md) and the APK. **Not established for combined-work compatibility:** individually FLOSS does not make GPLv2 and Apache-2.0 compatible. [Decision and limits](licensing.md). |
| Build Transparency: “from publicly accessible source code” | **Not met for main-repo inclusion:** the app repository and release tag are private. The owner can build from the pinned source archive, including compiling the WASM and JavaScript, but the F-Droid buildserver cannot fetch this app checkout. |
| Dependency Handling: “built from source or provided in a trusted Maven repo” | **Partly met:** Google Maven and Maven Central provide the Android libraries/JNI. The policy says “with specific conditions”; “simply being included … is not enough”. JS and Rust package sources come from npm/crates.io and pinned Git; neither registry is a blanket exemption for precompiled application payloads. The sole shipped WASM is compiled here. A prebuilt npm core and transitive libass package can still be present **in the build inputs**, not shipped as runtime binaries. Main scanner review, JNI source/provenance and provisioning remain. No scan-exclusion waiver claimed. |
| Free Software Requirement: no proprietary trackers; Security & Legal §§1,4 | **Met for disclosed inputs:** no project API key; no proprietary tracking SDK identified. Declare `Tracking` and `NonFreeNet`, including before download. Unmodified core telemetry remains; those labels are not permission to process data. |
| Security & Legal §§3,5; Build & Verification: ID and fork identity | **Met for wiring:** own ID, original project identity, English-only self-names; manual Install or Not now on the Board. Torrentio's manifest is a JSON descriptor, not an additional executable download. **Not established:** worldwide name/art clearance, third-party content rights, or reviewer acceptance of a promoted torrent source. See [branding](branding.md). |
| Free Software Requirement: “All assets need to have valid legal licenses” | **Partly evidenced:** original masters and replacement icons, OFL/glyph and CC notices, adapted Apache player icons. Remaining upstream decorative backgrounds, derivative font provenance and public-use permissions deserve separate review. |
| Quality Control §§1–6: useful, maintained, native enhancements, “at least 3 months” | **Met for native features:** ExoPlayer and streaming server extend the packaged web UI. **Not demonstrated** by this private test release: maintenance duration or qualifying exception, whole-app functionality on physical devices, or discretionary content review. |
| Build & Verification Workflow: automated and manual review | **Not met:** no main-repo submission, scanner clearance, buildserver result or independent signature reproduction. The signed APK and source archive are attached to the owner’s private release, not delivered by F-Droid. |

## Network behavior at the audited pin

See [Privacy and network behavior](privacy.md) for the user-facing disclosures and source-traced recipients, triggers, device storage and permissions. `Tracking` and `NonFreeNet` describe distinct behavior; rebuilding the core from source did not change either.

## Anti-Features for packaging

Use actual [fdroiddata keys](https://gitlab.com/fdroid/fdroiddata/-/blob/master/config/antiFeatures.yml) and [definitions](https://f-droid.org/docs/Anti-Features/). They are disclosures, not copyright or redistribution exceptions.

`Tracking` and `NonFreeNet` are declared in the recipe; see their [reader-facing explanations](privacy.md). Other labels require evidence: an optional hosted addon is not by itself a non-free executable plugin; a trademark without redistribution rights would need clearance, not just a label. Final categorization belongs to F-Droid.

## Build recipe and how to check it

[`fdroid/dev.veigapunk.stremapk.yml`](../fdroid/dev.veigapunk.stremapk.yml) is an enabled-form reference for `v0.2.1`, versionCode 3. It cannot build on F-Droid while the app repository is private. It tracks no updates and requests an unsigned Gradle output. Copy it and **both** [srclibs](../fdroid/srclibs/) into an [fdroiddata](https://gitlab.com/fdroid/fdroiddata) checkout to validate metadata:

```sh
# Run from this project; F must be a real fdroiddata checkout (including config/icons).
F=/path/to/fdroiddata
cp fdroid/dev.veigapunk.stremapk.yml "$F/metadata/"
cp fdroid/srclibs/*.yml "$F/srclibs/"
(cd "$F" && fdroid readmeta && fdroid lint dev.veigapunk.stremapk)
# With provisioned buildserver and audited input caches:
(cd "$F" && fdroid build --server --test dev.veigapunk.stremapk:3)
```

fdroidserver supplies the two srclibs at full SHAs. `fetch-web.sh` applies the overlay and installs the Web lock offline. `build-web.sh` calls the pinned core build and compares its WASM with the webpack output; the npm runtime payload is refused. `license-inventory.py` records the resolved graph. The recipe injects no private credentials or signing files.

**Provisioning is not solved by metadata.** Provide OpenJDK 21, SDK 36, Gradle 8.13, Node 24.21.0/pnpm 11.8.0, Rust 1.95.0 + wasm32 target, wasm-pack 0.15.0, wasm-bindgen CLI 0.2.121, Binaryen 130, Python and Unix tools. Prepare the verified pnpm store, npm cache, Cargo crates and git dependency, wasm-pack tools, and Gradle wrapper/Maven caches before isolated compilation. A cold build contacts GitHub, npm and its pinned Git tarballs, crates.io, and Google Maven/Maven Central; official tool downloads may also be needed. The source archive supplies both application trees and dependency source material, not a copied build-tool cache.

**Reproducibility:** pinned sources, lockfiles and artifact hashes make drift visible. `dependenciesInfo.includeInApk/includeInBundle = false`; `-PunsignedRelease=true` needs no signing key. Repeated builds on one host are useful but are not independent cross-host verification. Do not add `Binaries`/`AllowedAPKSigningKeys` without demonstrating the [signature-copying comparison](https://f-droid.org/docs/Reproducible_Builds/).

Bit-for-bit reproducibility is **best practice, not universally mandatory** for main inclusion: [F-Droid's developer FAQ, “Are reproducible builds required?”](https://f-droid.org/docs/FAQ_-_App_Developers/#are-reproducible-builds-required) answers “No.” That is distinct from requiring buildable, published FLOSS source and from exact verification to use an upstream signature.

**Historical 0.2.0 measurement:** two unsigned builds on one host did not match: `classes2.dex` and `assets/dexopt/baseline.prof` differed, though the web files matched. This is not a 0.2.1 signature reproduction. A separately hosted binary repository would still have to respect the same copyright, attribution, privacy and signing requirements.
