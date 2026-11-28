Ping Delay v2.1 - build with GitHub Actions

1) Extract this zip over your existing PingDelay folder (overwrite files).
2) In Termux:  cd /sdcard/Download/PingDelay
               git add -A && git commit -m v2 && git push <repo-url> main
3) GitHub -> Actions -> latest run -> Artifacts -> PingDelay-APK.
4) Uninstall the old app first, then install the new app-debug.apk.
