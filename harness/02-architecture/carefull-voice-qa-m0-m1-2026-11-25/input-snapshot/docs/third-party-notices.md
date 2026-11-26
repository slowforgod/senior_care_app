# Third-party notices (encrypted local storage)

Both dependencies are the **free Community editions** (BSD-style Zetetic license plus the bundled public-domain SQLite
notice). No commercial or trial edition, account, purchase or paid runtime is involved. A developer-time dependency
download is not an app network capability.

| Component | Platform | Version / source | Integrity pin | Complete license text kept in the repo |
|---|---|---|---|---|
| SQLCipher.swift Community XCFramework (SQLCipher core 4.10.0) | iOS | Official release archive `https://github.com/sqlcipher/SQLCipher.swift/archive/refs/tags/4.10.0.tar.gz`, tag `4.10.0` | archive SHA-256 `99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98` (measured locally; not a publisher-signed checksum) | [`docs/third-party/SQLCipher.swift-4.10.0-LICENSE.md`](third-party/SQLCipher.swift-4.10.0-LICENSE.md) — the whole package LICENSE incl. the SQLite README/notice |
| `net.zetetic:sqlcipher-android` | Android | Maven Central `4.9.0` (`gradle/libs.versions.toml`) | cached AAR SHA-256 `54654692913a00047c6536845d5085ebf3bc7d29a2f9f6e351e1675b7fd5c0cc` (measured locally) | [`docs/third-party/sqlcipher-android-4.9.0-LICENSE.txt`](third-party/sqlcipher-android-4.9.0-LICENSE.txt) — upstream `v4.9.0` LICENSE |

iOS build: `scripts/setup-sqlcipher-ios.sh` downloads (or copies from `SQLCIPHER_ARCHIVE_SOURCE`) the archive into the
git-ignored `build/third-party/`, **fails with a non-zero exit when the SHA-256 differs**, and never falls back to the
system SQLite. The Xcode app embeds `SQLCipher.framework` (simulator slice `ios-arm64_x86_64-simulator`); only the
`x86_64` slice is exercised here (arm64 execution and physical devices are NOT_RUN).

Redistribution (e.g. a future TestFlight/Play build) must ship the two license texts above with the product.
