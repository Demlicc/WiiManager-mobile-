# Wii Manager Mobile — Wii, GameCube & Emulator Suite für Android

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](https://www.gnu.org/licenses/gpl-3.0.html)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-purple.svg)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-green.svg)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20(Material%203)-blueviolet.svg)](https://developer.android.com/jetpack/compose)

**Wii Manager Mobile** ist ein eigenständiges Open-Source-Android-Projekt (GPL-3.0) zur Verwaltung, Konvertierung und Übertragung von **Nintendo Wii**, **GameCube (Nintendont)** und **Wii-Emulator-ROMs** – komplett ohne PC. Die App konvertiert **Wii RVZ/WIA direkt zu WBFS/ISO**, **GameCube RVZ/WIA/GCM/CISO direkt zu Nintendont-ISO (`game.iso`)**, organisiert alle gängigen **Wii-Emulatoren** inkl. **eigener Emulatoren** und prüft bestehende Laufwerke mit dem rein lesenden **Path Checker**.

---

## Inhaltsverzeichnis

- [Highlights](#highlights)
- [Hauptfunktionen](#hauptfunktionen)
  - [1. Wii RVZ/WIA → WBFS & ISO direkt auf Android](#1-wii-rvzwia--wbfs--iso-direkt-auf-android)
  - [2. GameCube RVZ/WIA/GCM/CISO → Nintendont ISO](#2-gamecube-rvzwiagcmciso--nintendont-iso)
  - [3. Alle gängigen Wii-Emulatoren & Eigene Emulatoren](#3-alle-gängigen-wii-emulatoren--eigene-emulatoren)
  - [4. Systeme & Emulatoren (Erststart & Einstellungen)](#4-systeme--emulatoren-erststart--einstellungen)
  - [5. Performance-Pipeline für USB/SD & SAF](#5-performance-pipeline-für-usbsd--saf)
  - [6. Path Checker (nur lesend) & FAT32-Splitting](#6-path-checker-nur-lesend--fat32-splitting)
  - [7. Homebrew Downloader (Open Shop Channel), WAD & Cheats](#7-homebrew-downloader-open-shop-channel-wad--cheats)
- [Unterstützte Disc-, ROM- & Archiv-Formate](#unterstützte-disc--rom---archiv-formate)
- [Konvertierungs-Tutorial (Schritt für Schritt)](#konvertierungs-tutorial-schritt-für-schritt)
- [Download: Fertige APK](#download-fertige-apk)
- [Bauen & Entwickeln](#bauen--entwickeln)
- [Lizenz](#lizenz)
- [Credits & Shoutouts](#credits--shoutouts)

---

## Highlights

- **Vollautomatische Erkennung & „Auto-Konvertieren / Formatieren“ (Standard: AN):** Egal ob komprimiert (`.rvz`, `.wia`, `.ciso`, `.zip`, `.7z`, `.gz`) oder unkomprimiert (`.iso`, `.gcm`, `.wbfs`, `.z64`/`.v64`/`.n64`, `.sfc`, `.nes`, `.gba`, `.cue`/`.bin` u. v. m.) – die App erkennt Konsole & Format automatisch, konvertiert/splittet/entpackt (inkl. N64 `.v64`/`.n64` → Big-Endian `.z64`) und sortiert direkt in den passenden Zielordner. Bei ausgeschaltetem Schalter werden Dateien **1:1 unverändert** kopiert.
- **Wii ohne PC:** Dekomprimiert Dolphin-**RVZ** und **WIA** (Zstandard, LZMA, LZMA2, Bzip2, Purge, None inkl. RVZ-LFG-PRNG-Unpacking) zu **100 % in reinem Kotlin** direkt in bootfähige **WBFS**- oder **ISO**-Dateien mit Live-**H0/H1/H2/H3-Integritätsprüfung**.
- **GameCube für Nintendont:** Konvertiert GameCube-Images (`.rvz`, `.wia`, `.gcm`, `.ciso`, `.iso`, erkannt über Magic `0xC2339F3D`) automatisch in unkomprimierte `.iso`-Dateien unter `/games/<Titel> [<GAMEID>]/game.iso` (Disc 2: `disc2.iso`).
- **Modern Wii Design (Wii Black & Wii White):** Eigenständige Konsolen-Ästhetik mit zwei wählbaren Modi (*Wii Black* Graphit/Cyan als Standard und *Wii White* Classic Menü-Weiß), schlanker Top-App-Bar, Disc-Artwork-Kacheln und einheitlichen System-Badges (Wii Cyan, GameCube Indigo, Retro Amber, Homebrew/WAD Emerald).
- **Mehrsprachig (6 Sprachen):** Vollständig lokalisierte Oberfläche in **Englisch (Standard)**, **Deutsch**, **Spanisch**, **Französisch**, **Italienisch** und **Portugiesisch** – direkt umschaltbar unter *Tools → Design → Sprache / Language* (inkl. Systemstandard).
- **Erweiterte Emulatoren-, WAD- & Homebrew-Formate:** Automatische Erkennung und Zielordner-Zuordnung für **N64**, **SNES**, **NES**, **GBA/GB/GBC**, **Sega / Sega CD (inkl. `.chd`)**, **PS1 (inkl. `.chd`)**, **PC Engine**, **Atari**, **Arcade**, **WonderSwan (`.ws`, `.wsc`)**, **Neo Geo Pocket (`.ngp`, `.ngc`)**, **ColecoVision (`.col`)**, **C64 (`.dsk`, `.tap`)**, **WiiWare/VC (`.wad` → `/wad/`)** und **Homebrew (`.dol`, `.elf` → `/apps/`)** sowie frei definierbare eigene Emulatoren und **„Nur Wii“**-Schnellauswahl.
- **Path Checker (streng nur lesend):** Prüft Wii (`/wbfs/`), GameCube (`/games/`) und alle aktiven Emulator-Ordner auf korrekte Pfade, SAF-Duplikate (` (1)`) und unentpackte ROM-Archive – ohne jemals Dateien umzubenennen, zu verschieben oder neu zu erstellen.
- **Konstante USB/SD-Schreibgeschwindigkeit:** Mehrkern-Cluster-Dekodierung (`Dispatchers.Default`), entkoppelte Producer-Consumer-Pipeline mit Buffer-Pool (`Channel`) und 4–8 MiB gepuffertem SAF-I/O bzw. `FileChannel.transferTo`.

---

## Hauptfunktionen

### 1. Wii RVZ/WIA → WBFS & ISO direkt auf Android
- **Direktes Streaming ohne Zwischen-ISO:** Wandelt `.rvz` und `.wia` in einem Durchgang sektor- und offsetgenau in `.wbfs` (inkl. 2/4/8-MiB-WBFS-Blöcken & optionalem Scrubbing von Leerblöcken und Update-Partitionen) oder in vollständige `.iso`-Abbilder um.
- **Spezifikationsgetreue Wii-Partitionen:** Korrekte Behandlung von `0x20000`-Partitions-Alignment, 64-Sektor-Subgruppen (auch bei 128-KiB-Chunks und unvollständigen Abschluss-Clustern), RVZ-PRNG-Packing sowie Exception-Listen.
- **Live-H2/H3-Verifikation:** Jeder rekonstruierte Wii-Cluster-Subgroup-Hash wird gegen die H3-Tabelle der Partition geprüft; nach dem Schreiben wird der erzeugte WBFS-Header samt `wlba_table`, Disc-Header (`0x000`), Partitionstabelle (`0x40000`) und Region-Header (`0x4E000`) validiert.

### 2. GameCube RVZ/WIA/GCM/CISO → Nintendont ISO
- Erkennt GameCube-Images automatisch anhand des Disc-Headers (`0xC2339F3D`) in `.rvz`, `.wia`, `.gcm`, `.ciso` und `.iso`.
- Schreibt automatisch Nintendont-kompatible unkomprimierte `.iso`-Dateien in `/games/<Titel> [<GAMEID>]/game.iso` (Disc 2 automatisch `disc2.iso`).

### 3. Alle gängigen Wii-Emulatoren & Eigene Emulatoren
| System | Emulator(en) | Unterstützte Endungen | Standard-Zielordner | `.zip`-Standard |
| :--- | :--- | :--- | :--- | :---: |
| **N64** | Not64 / Wii64 | `.z64`, `.n64`, `.v64` (Auto → Big-Endian `.z64`) | `/not64/roms/` (oder `/wii64/roms/`) | Entpacken (`.zip`/`.7z`/`.gz`) |
| **SNES** | Snes9x GX | `.sfc`, `.smc` | `/snes9xgx/roms/` | Entpacken |
| **NES** | FCE Ultra GX | `.nes`, `.fds` | `/fceugx/roms/` | Entpacken |
| **GBA / GB / GBC** | VBA GX / mGBA | `.gba`, `.gb`, `.gbc` | `/vbagx/roms/` | Entpacken |
| **Sega / Sega CD** | Genesis Plus GX | `.md`, `.gen`, `.smd`, `.sms`, `.gg`, `.sg`, `.cue`+`.bin`, `.chd` | `/genplus/roms/` | Entpacken |
| **PlayStation 1** | WiiSX / WiiSXRX | `.cue`+`.bin`, `.iso`, `.img`, `.pbp`, `.chd` | `/wiisx/isos/` | Entpacken |
| **PC Engine** | WiiEngine | `.pce` | `/roms/pce/` | Entpacken |
| **Atari** | Wii2600 / Wii7800 / WiiXL | `.a26`, `.a78`, `.atr`, `.xex` | `/roms/atari/` | Entpacken |
| **Arcade / Neo Geo** | RetroArch Wii / FBA | `.zip` | `/roms/arcade/` | Gepackt lassen |
| **WonderSwan** | RetroArch Wii (Beetle WS) | `.ws`, `.wsc` | `/roms/wonderswan/` | Entpacken |
| **Neo Geo Pocket** | RetroArch Wii (Beetle NGP) | `.ngp`, `.ngc` | `/roms/ngp/` | Entpacken |
| **ColecoVision** | WiiColEm | `.col` | `/roms/coleco/` | Entpacken |
| **C64** | Frodo / VICE Wii | `.dsk`, `.tap` | `/roms/c64/` | Entpacken |
| **WiiWare / VC** | WAD-Installer / Manager | `.wad` | `/wad/` | Gepackt lassen |
| **Homebrew** | Homebrew Channel | `.dol`, `.elf` | `/apps/` | Gepackt lassen |
| **Eigene Emulatoren** | Frei definierbar | Beliebig | Frei konfigurierbar | Pro Emulator wählbar |

### 4. Systeme, Emulatoren & Auto-Konvertieren (Erststart & Einstellungen)
- **Auswahl beim Erststart (Onboarding):** Bereits beim ersten Öffnen wählst du per Chips oder Schnellwahl (**„Alle aktivieren“**, **„Nur Wii & GameCube“**, **„Nur Wii“**) aus, welche Systeme/Emulatoren du nutzt.
- **Unterpunkt *Tools → Systeme & Emulatoren*:**
  - Alle eingebauten Systeme lassen sich einzeln oder per **„Nur Wii“**-Button (deaktiviert sofort alle anderen Systeme & eigenen Emulatoren) umschalten – **nur aktivierte Systeme erscheinen als Filter-Chips in der Bibliothek**.
  - Für jeden Emulator lassen sich der **Zielordner auf USB/SD** (inkl. Schnellauswahl `/not64/roms/` vs. `/wii64/roms/`) und das **automatische Archiv-Entpacken** individuell anpassen.
  - Über **„Eigenen Emulator hinzufügen“** legst du beliebig viele weitere Emulatoren mit Name, Dateiendungen, Zielordner und Auto-Unzip-Option an.
- **Schalter „Auto-Konvertieren / Formatieren“ (Einstellungen & Import/Transfer, Standard: AN):**
  - **AN:** Automatische Konsolen-Erkennung, Konvertierung (Wii → `.wbfs` mit FAT32-Split, GC → `game.iso`, N64 `.v64`/`.n64` → `.z64`), Entpacken von `.zip`/`.7z`/`.gz` und Einsortierung in die Zielordner.
  - **AUS:** Kopiert ausgewählte Dateien **1:1 unverändert** direkt auf das Ziel-Laufwerk ohne Konvertierung, Entpacken, Umbenennen oder Splitting.

### 5. Performance-Pipeline für USB/SD & SAF
- **CPU & I/O entkoppelt:** Parallele Dekompression, Hash-Berechnung und AES-Verschlüsselung auf mehreren CPU-Kernen (`Dispatchers.Default`) speisen eine begrenzte Ausgabewarteschlange (`Channel`) mit strikter Blockreihenfolge, während der Writer asynchron auf `Dispatchers.IO` schreibt.
- **Große Puffer & Zero-Copy:** Konfigurierbare **1 / 2 / 4 / 8 MiB** Stream-I/O-Puffer (Standard: **4 MiB**), Buffer-Pools, kein Mid-Loop-`flush()` und `FileChannel.transferTo` für Kopier-, Split- und Merge-Vorgänge.

### 6. Path Checker (nur lesend) & FAT32-Splitting
- **Path Checker (read-only):** Scannt dein Ziel-Laufwerk (oder einzelne Spiele in der Detailansicht) ausschließlich lesend für **Wii** (`/wbfs/<Titel> [<ID>]/<ID>.wbfs`), **GameCube** (`/games/<Titel> [<ID>]/game.iso`) und **alle aktiven Emulatoren**. Es werden niemals Dateien umbenannt, verschoben oder neu angelegt.
- **FAT32-Splitting & Scrubbing:** Wählbare Split-Grenzen (**4 GiB FAT32**, **2 GiB**, **1 GiB**, **Kein Split**, **Benutzerdefiniert in MiB**), Scrubbing leerer WBFS-Sektoren, optionales Entfernen der Wii-Update-Partition und WBFS-Blockgrößen (2 / 4 / 8 MiB).

### 7. Homebrew Downloader (Open Shop Channel), WAD & Cheats
- **Open Shop Channel (OSC v3):** Homebrew-Apps (z. B. *USB Loader GX*, *Nintendont*, *Snes9x GX*, *Not64*) direkt in `/apps/<slug>/` installieren.
- **WAD-Manager & Splitter:** Inspektion von `.wad`-Paketen, FAT32-Chunk-Split (`.wad.0`, `.wad.1`), Merge und Entpacken in Einzelkomponenten.
- **Ocarina / Gecko Cheats & GameTDB-Cover:** `.txt`/`.gct`-Import, Online-Cheat-Abruf, `.gct`-Export nach `/codes/<GAMEID>.gct` sowie automatischer Offline-Cover-Cache von GameTDB.

---

## Unterstützte Disc-, ROM- & Archiv-Formate

| Format | Endung | Erkennung / Magic | Lesen | Konvertierung / Schreiben |
| :--- | :--- | :--- | :---: | :---: |
| **Dolphin RVZ (Wii & GC)** | `.rvz` | `RVZ\1` (`0x52565A01`) | Ja | **Wii → WBFS/ISO & GC → Nintendont ISO (100 % Kotlin)** |
| **Wiimm WIA (Wii & GC)** | `.wia` | `WIA\1` (`0x57494101`) | Ja | **Wii → WBFS/ISO & GC → Nintendont ISO (100 % Kotlin)** |
| **WBFS (Multi-Split)** | `.wbfs`, `.wbf1`, `.wbf2`, `.wbf3`… | `WBFS` (`0x57424653`) | Ja | **WBFS ↔ ISO, Split & Merge (reines Kotlin)** |
| **Wii / GC Plain ISO & GCM** | `.iso`, `.gcm`, `.iso.0`… | `0x5D1C9EA3` / `0xC2339F3D` | Ja | **Wii ISO ↔ WBFS/CISO, GC GCM → game.iso** |
| **Compact ISO (CISO)** | `.ciso` | `CISO` (`0x4349534F`) | Ja | **Wii → ISO/WBFS, GC → game.iso (reines Kotlin)** |
| **GCZ / NKit ISO** | `.gcz`, `.nkit.iso` | `0xB10BC001` / `NKIT` | Ja (Header & Info) | **Hinweis im Konvertierdialog (externe Konvertierung nötig)** |
| **Retro-ROMs, CHD & Archive** | `.z64`, `.v64`, `.n64`, `.sfc`, `.nes`, `.gba`, `.md`, `.cue`/`.bin`, `.chd`, `.pbp`, `.pce`, `.a26`, `.ws`, `.wsc`, `.ngp`, `.ngc`, `.col`, `.dsk`, `.tap`, `.zip`, `.7z`, `.gz` | Endung, CUE/BIN-, CHD-, PS1-, N64-Endian- & Archiv-Prüfung | Ja | **Auto-Entpacken (`.zip`/`.7z`/`.gz`), N64 → `.z64` & Zielordner-Transfer (oder 1:1 Kopie)** |
| **Wii WAD & Homebrew** | `.wad`, `.dol`, `.elf` | WAD Header (`Is`, `ib`…) / Endung | Ja | **`.wad` → `/wad/` (Inspektion, Split, Merge, Unpack) & `.dol`/`.elf` → `/apps/`** |

---

## Konvertierungs-Tutorial (Schritt für Schritt)

Die ausführliche 4-Schritte-Anleitung erscheint beim Erststart und lässt sich jederzeit unter **Tools → Cover & Credits → Tutorial & Kurzanleitung öffnen** aufrufen:

1. **Ziel-Laufwerk verbinden & auswählen:** USB-Stick oder SD-Karte anschließen und in **Wii Manager Mobile** einmalig als Ziel-Laufwerk wählen.
2. **Systeme & Emulatoren festlegen:** Beim Erststart (oder unter **Tools → Systeme & Emulatoren**) die gewünschten Systeme aktivieren, bei Bedarf Zielordner/Auto-Unzip pro Emulator anpassen oder über **„Eigenen Emulator hinzufügen“** eigene Systeme anlegen.
3. **Konvertieren & Übertragen:**
   - **Wii (`.rvz`/`.wia`/`.iso`/`.ciso` → `.wbfs`):** In der **Library** auf *Import* tippen (oder gemountetes Spiel auswählen) → automatische Konvertierung inkl. FAT32-Splitting & H0/H1/H2/H3-Prüfung nach `/wbfs/<Titel> [<ID>]/<ID>.wbfs`.
   - **GameCube (`.rvz`/`.wia`/`.gcm`/`.ciso` → `.iso`):** Gleicher Ablauf → automatische Umwandlung in unkomprimierte `/games/<Titel> [<ID>]/game.iso` (Disc 2: `disc2.iso`) für Nintendont.
   - **Retro-ROMs & ZIPs:** ROM-Dateien oder `.zip`-Archive auswählen → automatische Zuordnung zum passenden Emulator-Ordner inkl. optionalem Entpacken.
4. **Prüfen & Homebrew installieren:** Mit dem **Path Checker** (nur lesend) alle Pfade auf USB/SD prüfen, im Tab **Homebrew** Loader/Emulatoren nach `/apps/` laden und Fortschritt in **Queue** & **Logs** verfolgen.

---

## Download: Fertige APK

1. **GitHub Releases (empfohlen – immer aktuell):**
   - Öffne **[Releases](../../releases)** und lade unter **Wii Manager Mobile (Latest)** direkt die fertige `WiiManagerMobile-latest.apk` herunter.
2. **GitHub Actions Artifacts:**
   - Alternativ findest du im Reiter **[Actions](../../actions)** im neuesten erfolgreichen Build-Lauf das Artifact `WiiManagerMobile-latest`.
3. **Installation auf Android:**
   - Öffne die `.apk` auf deinem Android-Gerät (Android 8.0 / API 26 oder neuer) und bestätige die Installation.

---

## Bauen & Entwickeln

Das Projekt verwendet Gradle mit Kotlin DSL (`build.gradle.kts`):

```bash
# Repository klonen
git clone https://github.com/DeinBenutzer/WiiManager-mobile.git
cd WiiManager-mobile

# JVM-Engine-Tests ausführen (RVZ/WIA, LFG, H0/H1/H2/H3, GC, Emulatoren, Path Checker)
./gradlew :app:testDebugUnitTest --tests "com.example.BinaryDiscEngineTest"

# Debug-APK bauen
./gradlew assembleDebug
```

Die erzeugte APK liegt anschließend unter `app/build/outputs/apk/debug/app-debug.apk`.

---

## Lizenz

Dieses Projekt ist ein eigenständiges Open-Source-Projekt unter der **GNU General Public License v3.0 (GPL-3.0)**.

```text
Wii Manager Mobile - Wii, GameCube & Emulator Suite for Android
Copyright (C) 2026 Wii Manager Mobile Contributors

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.html>.
```

Der vollständige Lizenztext befindet sich in [`LICENSE`](LICENSE) sowie unter [https://www.gnu.org/licenses/gpl-3.0.html](https://www.gnu.org/licenses/gpl-3.0.html).

---

## Credits & Shoutouts

**Wii Manager Mobile** ist ein eigenständiges Open-Source-Projekt (GPL-3.0). Besonderer Dank und Shoutouts gehen an:

- **Dolphin-Team ([dolphin-emu.org](https://dolphin-emu.org/)):** Für die offenen Spezifikationen und Entwicklungsarbeit zu RVZ, WIA, GCZ, LFG-PRNG sowie Wii- und GameCube-Disc-Formaten.
- **TinyWiiBackupManager / mq1 ([github.com/mq1/TinyWiiBackupManager](https://github.com/mq1/TinyWiiBackupManager)):** Für die Inspiration und die bewährten USB-Loader-GX- und Nintendont-Ordnerkonventionen.
- **Wiimm (WIT):** Für offene Dokumentation rund um WBFS, CISO, WAD und Wii-Partitions-Hashbäume.
- **Open Shop Channel (OSC):** Für den freien Wii-Homebrew-Katalog (API v3).
- **GameTDB:** Für die Spiele-Cover- und Disc-Artwork-Datenbank.
