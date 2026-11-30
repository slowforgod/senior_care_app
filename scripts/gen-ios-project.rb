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
%w[iOSApp.swift ContentView.swift DebugLaunch.swift].each { |f| app.source_build_phase.add_file_reference(grp.new_file(f)) }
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

# e5 Core ML model (spec §4.5, §10.3): built by scripts/build-coreml-e5.py into the git-ignored build/app-assets/coreml;
# Xcode compiles the .mlpackage into e5-emb16.mlmodelc inside the app bundle.
coreml_ref = proj.main_group.new_reference('../build/app-assets/coreml/e5-emb16.mlpackage')
coreml_ref.source_tree = 'SOURCE_ROOT'
coreml_ref.path = '../build/app-assets/coreml/e5-emb16.mlpackage'
coreml_ref.last_known_file_type = 'folder.mlpackage'
app.source_build_phase.add_file_reference(coreml_ref)

# RAG bundle (spec §4.1): the five shipped files + manifest go to <app>/rag/. model.onnx (470 MB) stays out; iOS uses
# the Core ML conversion above. The app re-checks every sha256 at load (RagBundle.load), so this copy only places files.
rag = app.new_shell_script_build_phase('Copy RAG bundle')
RAG_FILES = %w[manifest.json tokenizer.json kdca_chunks.jsonl kdca_bm25.json kdca_e5.f32 kdca-topics.json]
rag.input_paths = RAG_FILES.map { |f| "$(SRCROOT)/../build/app-assets/rag/#{f}" }
rag.output_paths = RAG_FILES.map { |f| "$(TARGET_BUILD_DIR)/$(UNLOCALIZED_RESOURCES_FOLDER_PATH)/rag/#{f}" }
rag.shell_script = <<~SH
  set -e
  dest="$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH/rag"
  mkdir -p "$dest"
  for f in #{RAG_FILES.join(' ')}; do
    [ -f "$SRCROOT/../build/app-assets/rag/$f" ] || { echo "error: build/app-assets/rag/$f missing (scripts/build-rag-bundle.py)" >&2; exit 1; }
    cp "$SRCROOT/../build/app-assets/rag/$f" "$dest/$f"
  done
SH

# Core ML integrity (2026-11-30): the .mlpackage must match coreml-manifest.json, and a digest of the compiled
# e5-emb16.mlmodelc goes into the app, where IosQaPlatform re-checks it before loading and turns Q&A off on a mismatch.
coreml_check = app.new_shell_script_build_phase('Verify Core ML model')
coreml_check.always_out_of_date = '1'
coreml_check.shell_script = %(bash "$SRCROOT/../scripts/verify-coreml-ios.sh"\n)

# whisper.cpp (spec §10.4, M4): static libwhisper.a per SDK slice and the bundled ggml-small-q5_1 model, from
# scripts/setup-whisper-ios.sh. Wired only when the M4 setup script exists in this checkout.
WHISPER = File.exist?(File.join(root, 'scripts/setup-whisper-ios.sh'))
if WHISPER
  wfetch = app.new_shell_script_build_phase('Fetch and verify whisper.cpp')
  wfetch.always_out_of_date = '1'
  wfetch.shell_script = %(bash "$SRCROOT/../scripts/setup-whisper-ios.sh" >/dev/null || { echo "error: pinned whisper.cpp/model missing or hash mismatch" >&2; exit 1; }\n)
  app.build_phases.delete(wfetch)
  app.build_phases.insert(1, wfetch)
  wmodel = proj.main_group.new_reference('../build/app-assets/whisper')
  wmodel.source_tree = 'SOURCE_ROOT'
  wmodel.path = '../build/app-assets/whisper'
  wmodel.last_known_file_type = 'folder'
  app.resources_build_phase.add_file_reference(wmodel)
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
  if WHISPER
    s['LIBRARY_SEARCH_PATHS[sdk=iphonesimulator*]'] = ['$(inherited)', '$(SRCROOT)/../build/third-party/whisper/whisper.xcframework/ios-x86_64-simulator']
    s['LIBRARY_SEARCH_PATHS[sdk=iphoneos*]'] = ['$(inherited)', '$(SRCROOT)/../build/third-party/whisper/whisper.xcframework/ios-arm64']
    s['OTHER_LDFLAGS'] += ['-lwhisper', '-framework', 'Metal', '-framework', 'Accelerate', '-lc++']
    s['INFOPLIST_KEY_NSMicrophoneUsageDescription'] = '질문을 기기 안에서 글자로 바꾸는 데만 씁니다. 녹음은 저장하거나 보내지 않습니다.'
  end
  s['LD_RUNPATH_SEARCH_PATHS'] = ['$(inherited)', '@executable_path/Frameworks']
end

ui = proj.new_target(:ui_test_bundle, 'iosAppUITests', :ios, '16.0')
ugrp = proj.main_group.new_group('iosAppUITests', 'iosAppUITests')
ui.source_build_phase.add_file_reference(ugrp.new_file('CarefullFlowUITests.swift'))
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
