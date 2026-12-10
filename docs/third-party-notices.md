# Third-party notices

Both dependencies are the **free Community editions** (BSD-style Zetetic license plus the bundled public-domain SQLite
notice). No commercial or trial edition, account, purchase or paid runtime is involved. A developer-time dependency
download is not an app network capability.

| Component | Platform | Version / source | Integrity pin | Complete license text kept in the repo |
|---|---|---|---|---|
| SQLCipher.swift Community XCFramework (SQLCipher core 4.10.0) | iOS | Official release archive `https://github.com/sqlcipher/SQLCipher.swift/archive/refs/tags/4.10.0.tar.gz`, tag `4.10.0` | archive SHA-256 `99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98` (measured locally; not a publisher-signed checksum) | [`docs/third-party/SQLCipher.swift-4.10.0-LICENSE.md`](third-party/SQLCipher.swift-4.10.0-LICENSE.md) — the whole package LICENSE incl. the SQLite README/notice |
| `net.zetetic:sqlcipher-android` | Android | Maven Central `4.9.0` (`gradle/libs.versions.toml`) | cached AAR SHA-256 `54654692913a00047c6536845d5085ebf3bc7d29a2f9f6e351e1675b7fd5c0cc` (measured locally) | [`docs/third-party/sqlcipher-android-4.9.0-LICENSE.txt`](third-party/sqlcipher-android-4.9.0-LICENSE.txt) — upstream `v4.9.0` LICENSE |

iOS build: `scripts/setup-sqlcipher-ios.sh` downloads (or copies from `SQLCIPHER_ARCHIVE_SOURCE`) the archive into the
git-ignored `build/third-party/`, **fails with a non-zero exit when the SHA-256 differs**, and never falls back to the
system SQLite. The Xcode app references the whole `SQLCipher.xcframework` and embeds the matching slice: simulator
`ios-arm64_x86_64-simulator` (x86_64 exercised here) and device `ios-arm64` (iosArm64, 2026-11-26; built, physical-device
execution NOT_RUN). Both slices are hash-verified against the archive.

Redistribution (e.g. a future TestFlight/Play build) must ship the two license texts above with the product.

## Voice Q&A (spec docs/voice-qa-pipeline-spec.md, added 2026-11-26)

| Component | Platform | Version / source | Integrity pin | License |
|---|---|---|---|---|
| multilingual-e5-small (intfloat) | iOS (Core ML), Android later (ONNX) | `build/models/multilingual-e5-small/model.onnx` (fp32 ONNX); iOS ships the Core ML conversion `e5-emb16` made by `scripts/build-coreml-e5.py` | source SHA-256 in `build/app-assets/rag/manifest.json`; converted files in `build/app-assets/coreml/coreml-manifest.json` | MIT (model card) |
| Ktor client (`ktor-client-core`, `-darwin`, `-okhttp`; `-mock` tests only) | iOS, Android | Maven Central `3.4.3` (`gradle/libs.versions.toml`) | Gradle dependency resolution | Apache-2.0 |
| OkHttp / Okio (Ktor Android engine) | Android | transitive from `ktor-client-okhttp` 3.4.3 | Gradle dependency resolution | Apache-2.0 |
| whisper.cpp | iOS | `v1.8.2` official source archive, built by `scripts/setup-whisper-ios.sh` (M4) | archive SHA-256 `bcee25589bb8052d9e155369f6759a05729a2022d2a8085c1aa4345108523077` | MIT (upstream LICENSE copied to `build/third-party/whisper/LICENSE`) |
| OpenAI Whisper small weights, ggml q5_1 (`ggml-small-q5_1.bin`) | iOS | Hugging Face `ggerganov/whisper.cpp` revision `5359861c739e955e79d9a303bcbc70fb988958b1` | SHA-256 `ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb`, 190,085,487 bytes | MIT |

Development-only tools (never shipped, never app dependencies): coremltools 9.0, ONNX, ONNX Runtime 1.23.2 (Python
reference and conversion). Ktor is the single approved network client (spec §12.3); `scripts/check-network-capability.sh`
allows it only in `carefull/qa/llm`.

## Kakao login (MVP §6.1, added 2026-12-05)

Swift Package Manager dependencies of the iOS app target (`iosApp.xcodeproj`, pinned in
`iosApp/iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved`). Used only by
`iosApp/iosApp/KakaoLoginBridge.swift` for Kakao login; the app's own sources still reach only the relay through Ktor
(`scripts/check-network-capability.sh sources`).

| Component | Platform | Version / source | Integrity pin | Complete license text kept in the repo |
|---|---|---|---|---|
| Kakao SDK for iOS (`KakaoSDKCommon`, `KakaoSDKAuth`, `KakaoSDKUser`) | iOS | `https://github.com/kakao/kakao-ios-sdk`, tag `2.30.0` | git revision `7a3aecd54167b56dddd29a52f581634db897b8e7` (Package.resolved) | [`docs/third-party/kakao-ios-sdk-2.30.0-LICENSE.txt`](third-party/kakao-ios-sdk-2.30.0-LICENSE.txt) — Apache-2.0 (no upstream `NOTICE` file). Also kept: upstream OSS notice [`docs/third-party/kakao-ios-sdk-2.30.0-notice.html`](third-party/kakao-ios-sdk-2.30.0-notice.html) (byte copy, SHA-256 `340b9794b93c8db903facf04fa0baf097c4ece0272fdca721b27a29cb0f18d83`; Alamofire MIT and the "Apple MIT License" text for Apple sample code) and the MIT notice of code embedded in `KakaoSDKCommon/common/extension/{Encoding,Decoding}Container+AnyCollection.swift`, "Copyright (c) 2019 levantAJ": [`docs/third-party/kakao-ios-sdk-2.30.0-levantAJ-MIT.txt`](third-party/kakao-ios-sdk-2.30.0-levantAJ-MIT.txt) (file header text, comment markers removed). |
| Alamofire (transitive, Kakao SDK's HTTP client) | iOS | `https://github.com/Alamofire/Alamofire.git`, tag `5.12.2` | git revision `bda9ed57d72988a3a2ada33d824583541f86eac6` (Package.resolved) | [`docs/third-party/Alamofire-5.12.2-LICENSE.txt`](third-party/Alamofire-5.12.2-LICENSE.txt) — MIT |

License texts were copied from the Xcode SPM checkouts at exactly these revisions. Redistribution must ship all four
texts (Kakao SDK Apache-2.0, Kakao `notice.html` contents including the Apple MIT License, the levantAJ MIT notice,
Alamofire MIT) with the product, as for SQLCipher above. An in-app license screen is not built yet (release item).
