# Phone Remote

Control a phone with broken touch from your working phone.

This version sends tap, long press, swipe, Back, Home and Recent actions over your local Wi-Fi or hotspot. It does not mirror the screen yet. Look at the broken phone screen while touching the pad on the working phone.

## Build APK with GitHub

1. Unzip this file on your computer or phone.
2. Create a new GitHub repository.
3. Upload all files and folders from inside the unzipped folder. The `.github` folder is very important.
4. Open the repository on GitHub.
5. Go to the **Actions** tab.
6. If GitHub asks, enable workflows.
7. Tap **Build APK**, then **Run workflow**.
8. Wait 2 to 5 minutes.
9. Open the finished run and download **phone-remote-apk**.
10. Unzip that download. Inside is `app-debug.apk`.
11. Install the same APK on both phones.

If you use Git on a computer:

```bash
git init
git add .
git commit -m "Phone Remote"
git branch -M main
git remote add origin YOUR_GITHUB_REPO_URL
git push -u origin main
```

## Use the app

1. Connect both phones to the same Wi-Fi. Or turn on hotspot on the working phone and connect the broken phone to it.
2. On the broken phone, open Phone Remote.
3. Tap **Broken Phone - Receiver**.
4. Tap **Start Receiver**.
5. Tap **Open Accessibility Settings** and turn ON **Phone Remote**. You may need a USB mouse with OTG one time for this step because touch is broken.
6. Note the IP address shown in the app.
7. On the working phone, open Phone Remote.
8. Tap **Working Phone - Controller**.
9. Enter the broken phone IP address and tap **Connect**.
10. Tap and swipe on the black touch pad.

## Safety

Only use this on your own phones and your own private Wi-Fi or hotspot. Anyone on the same network who knows the IP could send touches while the receiver is running. Close the app when you finish.
