# SweetLauncher R8 rules. Compose and AndroidX ship their own consumer rules;
# keep the entry points referenced from the manifest by name.
-keep class id.androbuddies.sweetlauncher.MainActivity { *; }
-keep class id.androbuddies.sweetlauncher.MediaNotificationListener { *; }
-keep class id.androbuddies.sweetlauncher.LockAdminReceiver { *; }
-keep class id.androbuddies.sweetlauncher.LockAccessibilityService { *; }
-dontwarn org.json.**
