# Quest AutoFix (experimental)

Automatically attempts to restore a missing Meta Quest 2 home menu at each boot,
without PC after initial setup. Targets only com.oculus.vrshell app storage settings.
No root and no direct shell privileges. It uses Android Accessibility UI clicking,
which is version-dependent and **not verified on Quest hardware**.

The old phone app remains in branch questremote-apk-build.

## Setup from already-authorized Windows SideQuest ADB

Install QuestAutoFix-debug.apk directly onto Quest 2.

Check current services before modifying them:
adb shell settings get secure enabled_accessibility_services

If there are none (null/empty):
adb shell settings put secure enabled_accessibility_services com.example.questautofix/.FixAccessibilityService

If others exist, add :com.example.questautofix/.FixAccessibilityService to the
existing colon-separated value; do not overwrite previously enabled services.

adb shell settings put secure accessibility_enabled 1

Confirm:
adb shell settings get secure enabled_accessibility_services
adb shell logcat -d -s QuestAutoFix:I

Reboot Quest 2 and wait ~45 seconds. The accessibility service must be bound by OS.
The headset may need to be awake/worn for Settings window events to be available.
The app attempts only once per boot. It may fail due to Meta modifications to
Settings UI or Android background activity restrictions.

## Uninstall and disable

Remove this app's component from enabled_accessibility_services (preserve others),
then:
adb shell pm uninstall com.example.questautofix

Never turn off system updates for this tool. Does not use ROOT, ADB shells or
dangerous system-wide privileges. Note that reset of VR Shell data affects
its settings; always verify the result on the Quest itself.
