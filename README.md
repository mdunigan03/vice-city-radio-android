# Vice Radio for Android

Open this project in Android Studio and run the `app` configuration, or build a
debug APK with `./gradlew assembleDebug`. The APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.

The APK includes the station artwork and schedules, but not the approximately
11 GB of audio. Copy the original iOS project's `VR/Audio` folder to accessible
shared storage on the Android device, such as `Music/Audio`. Keep its
subfolders and filenames unchanged. Open the app, tap **Choose audio folder**,
and select the copied `Audio` folder. Allow notifications for background media
controls. Each station requires all of its scheduled files to be present.

Folders restricted by Android's file picker, such as `Android/data`, cannot be
selected. If the folder moves or access expires, choose it again in the app.
