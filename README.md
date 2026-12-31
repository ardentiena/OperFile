# OperFile

![Build](https://github.com/ardentiena/OperFile/actions/workflows/build.yml/badge.svg?branch=develop)

Simple file transfer between a laptop and an Android phone over a local network, built with Java.

> ⚠️ **Early development.** Transfers use mutual TLS between paired devices, but this has not been security reviewed. Do not use it for sensitive files.

## Features
- Send files and folders in both directions, keeping the folder structure
- One accept or reject prompt per transfer, showing name, file count and total size
- Transfers that do not fit in free space are rejected with a message
- QR pairing with a code that expires after 1 minute, and a saved device list (rename and remove)
- Separate send and receive progress, with speed, time left and cancel
- Drag and drop files or folders onto the desktop window
- Automatic device discovery, with manual IP as a fallback
- Desktop: files sorted into `~/OperFile/{images,videos,audio,documents,others}`, folders into `~/OperFile/folders`, or a folder you choose until the app closes
- Android: files saved to `Download/OperFile`, folders to `Download/OperFile/folders`

## Known limitations
- Sending from Android still requires the app to stay open
- Up to 500 files per transfer, 4 GiB per file
- Empty folders are not sent
- Interrupted transfers restart from the beginning
- Discovery does not work on some networks
- Cancel has no effect while connecting or preparing a file
- Both apps must use the same protocol version, so update them together
- Tested with one Android phone and one Windows laptop only

## Planned
- Redesigned UI
- Background sending and sharing from other Android apps
- Resume interrupted transfers
- Phone-to-phone and laptop-to-laptop transfers
- Installer and signed APK

## Build from source
Requires a JDK (developed with JDK 25), IntelliJ IDEA, Android Studio, and a phone with Android 10+ and Google Play services.

1. In `core`, run the Maven `install` goal.
2. In `desktop`, run `Launcher`. The laptop key is created on first launch in `~/.operfile`.
3. Run `OperFileAndroid` on your phone from Android Studio.
4. Show the pairing QR code on the desktop and scan it with the phone.

Both devices must be on the same network. The firewall must allow TCP 5050 and UDP 5051.