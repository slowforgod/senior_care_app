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
end

app = proj.new_target(:application, 'iosApp', :ios, '16.0')
grp = proj.main_group.new_group('iosApp', 'iosApp')
%w[iOSApp.swift ContentView.swift DebugLaunch.swift].each { |f| app.source_build_phase.add_file_reference(grp.new_file(f)) }
grp.new_file('Info.plist') # merged into the generated Info.plist; not a bundle resource

# Pinned official SQLCipher.swift 4.10.0 Community framework (Architecture §7): fetched/verified by the script into the
# git-ignored build/third-party, embedded into the app, linked by the app only (the Kotlin framework is static).
SQLCIPHER_SLICE = 'build/third-party/SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework/ios-arm64_x86_64-simulator'
fetch = app.new_shell_script_build_phase('Fetch and verify SQLCipher')
fetch.always_out_of_date = '1'
fetch.shell_script = %(bash "$SRCROOT/../scripts/setup-sqlcipher-ios.sh" >/dev/null || { echo "error: pinned SQLCipher archive missing or hash mismatch" >&2; exit 1; }\n)
app.build_phases.delete(fetch)
app.build_phases.insert(0, fetch)
sqlcipher_ref = proj.frameworks_group.new_reference("../#{SQLCIPHER_SLICE}/SQLCipher.framework")
sqlcipher_ref.source_tree = 'SOURCE_ROOT'
sqlcipher_ref.path = "../#{SQLCIPHER_SLICE}/SQLCipher.framework"
embed = app.new_copy_files_build_phase('Embed Frameworks')
embed.dst_subfolder_spec = '10'
embed_file = embed.add_file_reference(sqlcipher_ref)
embed_file.settings = { 'ATTRIBUTES' => %w[CodeSignOnCopy RemoveHeadersOnCopy] }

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
  s['FRAMEWORK_SEARCH_PATHS'] = ['$(inherited)', '$(SRCROOT)/../composeApp/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)', "$(SRCROOT)/../#{SQLCIPHER_SLICE}"]
  s['OTHER_LDFLAGS'] = ['$(inherited)', '-framework', 'ComposeApp', '-framework', 'SQLCipher']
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
