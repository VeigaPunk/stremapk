# F-Droid

Stremapk is not on F-Droid and has not been submitted.

## The reference recipe

[`fdroid/dev.veigapunk.stremapk.yml`](../fdroid/dev.veigapunk.stremapk.yml) with its two [srclibs](../fdroid/srclibs/) describes how F-Droid would build `v0.4.0` (versionCode 4): Stremio Web and core as srclibs at their pinned commits, `fetch-web.sh` offline, `build-web.sh` (core from source, npm prebuilt WASM refused), `license-inventory.py`, then an unsigned Gradle release. It declares the `Tracking` and `NonFreeNet` anti-features ([privacy](privacy.md)). To lint it, copy it into an [fdroiddata](https://gitlab.com/fdroid/fdroiddata) checkout:

```sh
F=/path/to/fdroiddata
cp fdroid/dev.veigapunk.stremapk.yml "$F/metadata/"
cp fdroid/srclibs/*.yml "$F/srclibs/"
(cd "$F" && fdroid readmeta && fdroid lint dev.veigapunk.stremapk)
```

The recipe cannot run while this repository is private: F-Droid's build server clones `Repo:` anonymously, and the [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) requires publicly accessible source.

## Criteria the app does not meet today

- **Public source.** The repository and its tags are private.
- **Addon consent.** The [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) forbids downloading add-ons without explicit opt-in consent, and [Stremio's terms §1.3](https://www.stremio.com/tos) say users must install community addons manually; Stremapk installs Torrentio automatically on first run. This is the owner's decision for this private build.
- **License compatibility.** The APK combines GPL-2.0-only code with Apache-2.0 libraries, which is unresolved ([licensing](licensing.md#open-question-gpl-20-only-with-apache-20)).
- **Not verified:** a build on F-Droid's build server with its scanner (the build needs Rust, wasm-pack, Binaryen, Node and pnpm provisioned), three months of maintenance, and reproducible builds.
