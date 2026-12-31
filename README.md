# Quest Remote for Android

USB OTG / Wi-Fi ADB controller for Quest 2. Build APK from GitHub Actions on this dedicated `questremote-apk-build` branch. Existing repository default branch is unrelated and untouched.

Requires Android phone with USB Host, Quest developer mode and explicit ADB authorization in headset. USB authorization cannot be bypassed. Opening Quest Browser uses the VR Shell app selector; a crashed VR Shell might not display it.

The workflow builds `app-debug.apk`, uploads an Actions artifact, and publishes `downloads/QuestRemote-debug.apk` in this isolated branch. GitHub Actions builds are untested until the workflow completes.
