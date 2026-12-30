# OperFile

![Build](https://github.com/ardentiena/OperFile/actions/workflows/build.yml/badge.svg?branch=develop)

Simple file transfer between a laptop and an Android phone over a local network, built with Java.

> ⚠️ **Early development.** Transfers use mutual TLS between paired devices, but this has not been security reviewed. Do not use it for sensitive files.

## Features
- Send files in both directions, with accept or reject
- QR pairing and a saved device list (rename and remove)
- Progress bar and cancel
- Automatic device discovery, with manual IP as a fallback
- Desktop: received files sorted into `~/OperFile/{images,videos,audio,documents,others}`, or a folder you choose until the app closes
- Android: received files saved to `Download/OperFile`
- Send multiple files at once, with one approval

## Known limitations
- Sending from Android still requires the app to stay open
- Discovery does not work on some networks
- Cancel has no effect while connecting or preparing a file
- Tested with one Android phone and one Windows laptop only

## Planned
- Phone-to-phone and laptop-to-laptop transfers
- Installer and signed APK

## Build from source
Requires a JDK (developed with JDK 25), IntelliJ IDEA, Android Studio, and a phone with Android 10+ and Google Play services.

1. Create the laptop key once (PowerShell) and choose a password:
   ```powershell
   mkdir $HOME\.operfile
   keytool -genkeypair -alias operfile -keyalg EC -groupname secp256r1 -validity 3650 -dname "CN=OperFile Laptop" -storetype PKCS12 -keystore $HOME\.operfile\laptop.p12
   ```
2. In `core`, run the Maven `install` goal.
3. In `desktop`, set the `OPERFILE_KEY_PASSWORD` environment variable and run `Launcher`.
4. Run `OperFileAndroid` on your phone from Android Studio.
5. Show the pairing QR code on the desktop and scan it with the phone.

Both devices must be on the same network. The firewall must allow TCP 5050 and UDP 5051.