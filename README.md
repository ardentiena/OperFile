# OperFile

![Build](https://github.com/ardentiena/OperFile/actions/workflows/build.yml/badge.svg?branch=develop)

Send files and folders between a Windows laptop and an Android phone over your local network. No cloud, no account, no cable. Built with Java.

> ⚠️ **Early development.** Transfers use mutual TLS between paired devices, but this has not been security reviewed. Do not use it for sensitive files.

The app interface is in Indonesian.

## Screenshots

### Desktop

| Light | Dark |
|---|---|
| ![Desktop light](docs/screenshots/desktop.png) | ![Desktop dark](docs/screenshots/desktop-dark.png) |

### Android

<p>
  <img src="docs/screenshots/android.jpg" alt="Android light" width="300">
  <img src="docs/screenshots/android-dark.jpg" alt="Android dark" width="300">
</p>

## Features

**Transfer**
- Send files and folders in both directions, keeping the folder structure
- One accept or reject prompt per transfer, showing file count, total size and the file list
- Separate send and receive progress, with speed, time left and cancel
- Free space is checked before a transfer is accepted
- Android keeps sending and receiving in the background
- Share files to OperFile from other Android apps
- Drag and drop files or folders onto the desktop window

**Pairing and devices**
- QR pairing with a code that expires after 1 minute
- Saved devices that can be renamed or removed
- Automatic device discovery, with manual IP as a fallback

**Interface**
- Light and dark theme on both apps
- IP addresses are hidden until you choose to show them

## Where files are saved

| Device | Files | Folders |
|---|---|---|
| Laptop | `~/OperFile/{images,videos,audio,documents,others}` | `~/OperFile/folders` |
| Phone | `Download/OperFile` | `Download/OperFile/folders` |

On the laptop you can pick another folder, which lasts until the app closes.

## Requirements

- Windows laptop with JDK 25
- Android 10 or newer, with Google Play services
- Both devices on the same network
- Firewall allows TCP 5050 and UDP 5051

## Build from source

1. Install the shared `core` module:
   ```bash
   cd desktop
   ./mvnw -f ../core/pom.xml install
   ```
2. Open `desktop` in IntelliJ IDEA and run `Launcher`.
3. Open `OperFileAndroid` in Android Studio and run it on your phone.

The laptop key is created on first launch in `~/.operfile`.

## Usage

1. Open OperFile on both devices.
2. On the laptop, click **Tampilkan QR Pairing**.
3. On the phone, tap **Scan QR Laptop** and scan the code.
4. Choose **Kirim File** or **Kirim Folder**, pick the destination, then accept on the other device.

## Project structure

| Folder | Contents |
|---|---|
| `core` | Protocol and logic shared by both apps |
| `desktop` | JavaFX desktop app |
| `OperFileAndroid` | Android app |

## Known limitations

- Up to 500 files per transfer, 4 GiB per file
- Empty folders are not sent
- Interrupted transfers restart from the beginning
- Discovery does not work on some networks
- Cancel has no effect while connecting or preparing a file
- Both apps must use the same protocol version, so update them together
- Tested with one Android phone and one Windows laptop only

## Planned

- Resume interrupted transfers
- Phone-to-phone and laptop-to-laptop transfers
- Installer and signed APK