# Regenerates iosApp/iosApp.xcodeproj (app + XCUITest target + shared scheme). Requires the `xcodeproj` gem.
# Usage: ruby scripts/gen-ios-project.rb <repo-root>
require 'xcodeproj'
root = ARGV[0] || File.expand_path('..', __dir__)
path = File.join(root, 'iosApp/iosApp.xcodeproj')
FileUtils.rm_rf(path)
proj = Xcodeproj::Project.new(path)
proj.root_object.attributes['LastUpgradeCheck'] = '2650'

# Intel(x86_64) host: Simulator builds are x86_64 only (Architecture G1).
def common_settings(s)
  s['SWIFT_VERSION'] = '5.0'
  s['TARGETED_DEVICE_FAMILY'] = '1'
  # Simulator-only ad-hoc "Sign to Run Locally" (no team/account). Unsigned apps get errSecMissingEntitlement
  # (-34018) from the Simulator Keychain, so CODE_SIGNING_ALLOWED=NO cannot run the Keychain tests.
  s['CODE_SIGN_STYLE'] = 'Manual'
  s['CODE_SIGN_IDENTITY'] = '-'
  s['DEVELOPMENT_TEAM'] = ''
  s['CODE_SIGNING_ALLOWED'] = 'YES'
  s['ENABLE_USER_SCRIPT_SANDBOXING'] = 'NO'
  s['ARCHS'] = 'x86_64'
  s['VALID_ARCHS'] = 'x86_64'
  s['ONLY_ACTIVE_ARCH'] = 'YES'
  s['EXCLUDED_ARCHS[sdk=iphonesimulator*]'] = 'arm64'
  # Real iPhone (iosArm64, spec §10.2). Device signing needs the Apple Developer team (MVP §11-8), set by a person.
  s['ARCHS[sdk=iphoneos*]'] = 'arm64'
  s['VALID_ARCHS[sdk=iphoneos*]'] = 'arm64'
end

app = proj.new_target(:application, 'iosApp', :ios, '16.0')
grp = proj.main_group.new_group('iosApp', 'iosApp')
%w[iOSApp.swift ContentView.swift DebugLaunch.swift KakaoLoginBridge.swift].each { |f| app.source_build_phase.add_file_reference(grp.new_file(f)) }
grp.new_file('Info.plist') # merged into the generated Info.plist; not a bundle resource
# Relay host/token for every configuration (2026-11-30 현): Config.xcconfig includes the git-ignored Secrets.xcconfig
# (scripts/write-ios-secrets.sh); Info.plist carries them as CarefullRelayHost/CarefullRelayToken.
config_ref = grp.new_file('Config.xcconfig')

# Pinned official SQLCipher.swift 4.10.0 Community framework (Architecture §7): fetched/verified by the script into the
# git-ignored build/third-party, embedded into the app, linked by the app only (the Kotlin framework is static).
# The whole xcframework is referenced so Xcode picks the simulator (x86_64) or device (arm64) slice.
SQLCIPHER_XCFRAMEWORK = 'build/third-party/SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework'
fetch = app.new_shell_script_build_phase('Fetch and verify SQLCipher')
fetch.always_out_of_date = '1'
fetch.shell_script = %(bash "$SRCROOT/../scripts/setup-sqlcipher-ios.sh" >/dev/null || { echo "error: pinned SQLCipher archive missing or hash mismatch" >&2; exit 1; }\n)
app.build_phases.delete(fetch)
app.build_phases.insert(0, fetch)
sqlcipher_ref = proj.frameworks_group.new_reference("../#{SQLCIPHER_XCFRAMEWORK}")
sqlcipher_ref.source_tree = 'SOURCE_ROOT'
sqlcipher_ref.path = "../#{SQLCIPHER_XCFRAMEWORK}"
embed = app.new_copy_files_build_phase('Embed Frameworks')
embed.dst_subfolder_spec = '10'
embed_file = embed.add_file_reference(sqlcipher_ref)
embed_file.settings = { 'ATTRIBUTES' => %w[CodeSignOnCopy RemoveHeadersOnCopy] }
app.frameworks_build_phase.add_file_reference(sqlcipher_ref)

# Kakao login (MVP §6.1, 2026-12-04): official Kakao iOS SDK via Swift Package Manager, pinned to an exact version.
# KakaoSDKCommon (initSDK), KakaoSDKAuth (OAuth token, handleOpenUrl), KakaoSDKUser (loginWithKakaoTalk/Account).
# The app key comes from KAKAO_NATIVE_APP_KEY (Config.xcconfig <- git-ignored Secrets.xcconfig) through Info.plist.
KAKAO_SDK_VERSION = '2.30.0'
kakao_pkg = proj.new(Xcodeproj::Project::Object::XCRemoteSwiftPackageReference)
kakao_pkg.repositoryURL = 'https://github.com/kakao/kakao-ios-sdk'
kakao_pkg.requirement = { 'kind' => 'exactVersion', 'version' => KAKAO_SDK_VERSION }
proj.root_object.package_references << kakao_pkg
%w[KakaoSDKCommon KakaoSDKAuth KakaoSDKUser].each do |product|
  dep = proj.new(Xcodeproj::Project::Object::XCSwiftPackageProductDependency)
  dep.package = kakao_pkg
  dep.product_name = product
  app.package_product_dependencies << dep
  build_file = proj.new(Xcodeproj::Project::Object::PBXBuildFile)
  build_file.product_ref = dep
  app.frameworks_build_phase.files << build_file
end

# On-device RAG assets (e5 Core ML model, `<app>/rag/` bundle, Core ML digest) are no longer built into the app
# (현 2026-12-04): Q&A runs on the relay's POST /v1/ask. The source stays (IosQaPlatform.create(onDeviceRag = true),
# scripts/build-coreml-e5.py, build-rag-bundle.py, verify-coreml-ios.sh); restoring that path means re-adding the
# .mlpackage reference, the "Copy RAG bundle" and "Verify Core ML model" phases here (see git history).

# whisper.cpp (spec §10.4, M4): static libwhisper.a per SDK slice from scripts/setup-whisper-ios.sh, linked because the
# iosWhisper source set (WhisperSpeechToText, cinterop) stays in the Kotlin framework. The ggml model is no longer
# fetched or bundled (현 2026-12-04): speech recognition goes through the relay's POST /v1/transcribe.
# Wired only when the M4 setup script exists in this checkout.
WHISPER = File.exist?(File.join(root, 'scripts/setup-whisper-ios.sh'))
if WHISPER
  wfetch = app.new_shell_script_build_phase('Fetch and verify whisper.cpp')
  wfetch.always_out_of_date = '1'
  wfetch.shell_script = %(bash "$SRCROOT/../scripts/setup-whisper-ios.sh" --skip-model >/dev/null || { echo "error: pinned whisper.cpp missing or hash mismatch" >&2; exit 1; }\n)
  app.build_phases.delete(wfetch)
  app.build_phases.insert(1, wfetch)
end

script = app.new_shell_script_build_phase('Build Kotlin framework')
script.shell_script = <<~SH
  if [ "YES" = "$OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED" ]; then
    echo "Skipping Gradle build task invocation due to OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED env variable set to \\"YES\\""
    exit 0
  fi
  cd "$SRCROOT/.."
  ./gradlew --no-daemon :composeApp:embedAndSignAppleFrameworkForXcode
SH
app.build_phases.delete(script)
app.build_phases.insert(1, script)

app.build_configurations.each do |c|
  c.base_configuration_reference = config_ref
  s = c.build_settings
  common_settings(s)
  s['PRODUCT_BUNDLE_IDENTIFIER'] = 'carefull.foundation.dev'
  s['PRODUCT_NAME'] = 'iosApp'
  s['GENERATE_INFOPLIST_FILE'] = 'YES'
  # Compose Multiplatform's PlistSanityCheck throws at launch unless CADisableMinimumFrameDurationOnPhone=true.
  s['INFOPLIST_FILE'] = 'iosApp/Info.plist'
  s['INFOPLIST_KEY_UILaunchScreen_Generation'] = 'YES'
  s['INFOPLIST_KEY_UIApplicationSceneManifest_Generation'] = 'YES'
  s['INFOPLIST_KEY_CFBundleDisplayName'] = 'Carefull'
  s['FRAMEWORK_SEARCH_PATHS'] = ['$(inherited)', '$(SRCROOT)/../composeApp/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)']
  s['OTHER_LDFLAGS'] = ['$(inherited)', '-framework', 'ComposeApp']
  s['COREML_CODEGEN_LANGUAGE'] = 'None'
  # Voice questions are recorded and sent to the relay's POST /v1/transcribe (현 2026-12-04 wording).
  # Pill-envelope photo (T4, DT4-2 draft wording; 현 approves before release with H2). No NSPhotoLibrary(Add)UsageDescription:
  # the gallery uses the permission-less PHPicker and the app must not be able to write to the photo album.
  s['INFOPLIST_KEY_NSCameraUsageDescription'] = '약봉투에 적힌 복약 방법을 읽어 알람을 맞추는 데만 씁니다. 사진은 휴대폰 안에서만 읽고 저장하거나 보내지 않습니다.'
  s['INFOPLIST_KEY_NSMicrophoneUsageDescription'] = '질문을 글자로 바꾸는 데만 씁니다. 녹음은 글자로 바꾸기 위해 서버로 보내며, 저장하지 않습니다.'
  if WHISPER
    s['LIBRARY_SEARCH_PATHS[sdk=iphonesimulator*]'] = ['$(inherited)', '$(SRCROOT)/../build/third-party/whisper/whisper.xcframework/ios-x86_64-simulator']
    s['LIBRARY_SEARCH_PATHS[sdk=iphoneos*]'] = ['$(inherited)', '$(SRCROOT)/../build/third-party/whisper/whisper.xcframework/ios-arm64']
    s['OTHER_LDFLAGS'] += ['-lwhisper', '-framework', 'Metal', '-framework', 'Accelerate', '-lc++']
  end
  s['LD_RUNPATH_SEARCH_PATHS'] = ['$(inherited)', '@executable_path/Frameworks']
end

ui = proj.new_target(:ui_test_bundle, 'iosAppUITests', :ios, '16.0')
ugrp = proj.main_group.new_group('iosAppUITests', 'iosAppUITests')
ui.source_build_phase.add_file_reference(ugrp.new_file('CarefullFlowUITests.swift'))
ui.source_build_phase.add_file_reference(ugrp.new_file('CheckinFlowUITests.swift'))
ui.source_build_phase.add_file_reference(ugrp.new_file('EnvelopeFlowUITests.swift'))
ui.add_dependency(app)
ui.build_configurations.each do |c|
  s = c.build_settings
  common_settings(s)
  s['PRODUCT_BUNDLE_IDENTIFIER'] = 'carefull.foundation.dev.uitests'
  s['PRODUCT_NAME'] = 'iosAppUITests'
  s['GENERATE_INFOPLIST_FILE'] = 'YES'
  s['TEST_TARGET_NAME'] = 'iosApp'
end

# App-hosted unit tests: the Keychain needs the app process (a standalone test binary gets errSecNotAvailable).
unit = proj.new_target(:unit_test_bundle, 'iosAppTests', :ios, '16.0')
tgrp = proj.main_group.new_group('iosAppTests', 'iosAppTests')
%w[KeychainBackupTests.swift EncryptedStoreHostedTests.swift NetworkControlHostedTests.swift].each { |f| unit.source_build_phase.add_file_reference(tgrp.new_file(f)) }
unit.add_dependency(app)
unit.build_configurations.each do |c|
  s = c.build_settings
  common_settings(s)
  s['PRODUCT_BUNDLE_IDENTIFIER'] = 'carefull.foundation.dev.tests'
  s['PRODUCT_NAME'] = 'iosAppTests'
  s['GENERATE_INFOPLIST_FILE'] = 'YES'
  s['TEST_HOST'] = '$(BUILT_PRODUCTS_DIR)/iosApp.app/iosApp'
  s['BUNDLE_LOADER'] = '$(TEST_HOST)'
  # Module headers only; the Kotlin symbols come from the host app (static framework is linked once, into the app).
  s['FRAMEWORK_SEARCH_PATHS'] = ['$(inherited)', '$(SRCROOT)/../composeApp/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)']
end

proj.save
scheme = Xcodeproj::XCScheme.new
scheme.add_build_target(app)
scheme.set_launch_target(app)
scheme.add_test_target(unit)
scheme.add_test_target(ui)
scheme.save_as(path, 'iosApp', true)
puts 'ok'
