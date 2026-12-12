# TinyWiiAndroid — TinyWii Backup Manager für Android

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](https://www.gnu.org/licenses/gpl-3.0.html)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-purple.svg)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-green.svg)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20(Material%203)-blueviolet.svg)](https://developer.android.com/jetpack/compose)

Ein vollständiger, nativer Android-Port des beliebten Windows-Tools **TinyWii Backup Manager** (inspiriert vom Originalprojekt von **QM1 / KiumOne / mq1**), entwickelt in modernem **Kotlin**, **Jetpack Compose** (Material Design 3), **Coroutines** und hardwarenaher Stream-Verarbeitung ohne externe Serverabhängigkeit.

Mit **TinyWiiAndroid** lassen sich Nintendo Wii- und GameCube-Sicherheitskopien direkt auf dem Android-Smartphone oder -Tablet verwalten, konvertieren, splitten und auf angeschlossene USB-Sticks, externe Festplatten oder SD-Karten übertragen – komplett ohne PC!

---

## Inhaltsverzeichnis

- [Projektübersicht](#projektübersicht)
- [Hauptfunktionen](#hauptfunktionen)
  - [1. Game-Library & Verwaltung](#1-game-library--verwaltung)
  - [2. Automatische QM1-Ordnerstruktur & Robuster Transfer](#2-automatische-qm1-ordnerstruktur--robuster-transfer)
  - [3. Homebrew Downloader (Open Shop Channel)](#3-homebrew-downloader-open-shop-channel)
  - [4. Tools, WAD-Manager & Cheat-Codes](#4-tools-wad-manager--cheat-codes)
  - [5. Cover-Art & Muzei Live Wallpaper](#5-cover-art--muzei-live-wallpaper)
  - [6. Queue- & Live-Log-System](#6-queue---live-log-system)
- [Unterstützte Disc- & Archiv-Formate](#unterstützte-disc---archiv-formate)
- [Download: Fertige APK (Direkt-Installation)](#download-fertige-apk-direkt-installation)
- [Systemvoraussetzungen & Berechtigungen](#systemvoraussetzungen--berechtigungen)
- [Bauen & Entwickeln](#bauen--entwickeln)
- [Lizenz](#lizenz)
- [Credits & Danksagung](#credits--danksagung)

---

## Projektübersicht

Der originale TinyWii Backup Manager von QM1 (KiumOne) gilt in der Wii-Homebrew-Community als eines der leichtgewichtigsten und zuverlässigsten Tools, um Backups für USB Loader GX, WiiFlow oder Nintendont vorzubereiten. 

**TinyWiiAndroid** bringt diesen vollen Funktionsumfang auf Android:
- **100 % Echte Byte-Streams:** Keine Platzhalter, keine simulierten Fortschritte – alle Dateioperationen nutzen echte Byte-Streams (`InputStream`, `OutputStream`, `ParcelFileDescriptor`) mit konfigurierbaren I/O-Puffern (128 KiB bis 1024 KiB) und 64-Bit-Offsets für Dateien > 4 GiB.
- **Modernes Material 3 UI:** Dynamische Farbthemen, Dark Mode, adaptive Layouts für Smartphones und Tablets (Navigation Rail) sowie Barrierefreiheit.
- **Android Storage Access Framework (SAF):** Voller Zugriff auf interne Speicherverzeichnisse, USB-OTG-Laufwerke und SD-Karten unter Einhaltung der Google-Play- und Android-Sicherheitsrichtlinien.

---

## Hauptfunktionen

### 1. Game-Library & Verwaltung
- **Strikte Speicherquellentrennung:** Getrennte Tabs für **„Interner Speicher“** und **„USB / SD-Karte“**. Backups werden niemals vermischt; die Quelle jedes Spiels ist sofort auf den ersten Blick ersichtlich.
- **Automatische Header-Erkennung:** Direktes Auslesen der echten Nintendo-Disc-Header (Magic Bytes `0x5D1C9EA3` für Wii, `0xC2339F3D` für GameCube).
- **Metadaten:** Automatische Anzeige von interner Disc-ID (`GAMEID`), Region (PAL, NTSC-U, NTSC-J, NTSC-K), internem Spieltitel, Disc-Nummer, Revision, Single-Layer vs. Dual-Layer (DL) und Sektor-Geometrie.
- **Integritätsprüfung:** Schneller Header-Check oder vollständige Block-Verifikation via CRC32- und SHA-1-Prüfsummen.
- **Suchen & Filtern:** Schnelle Volltextsuche sowie Filter nach System (Wii, GameCube), Split-Sets und Warnungen.

### 2. Automatische QM1-Ordnerstruktur & Robuster Transfer
- **Automatischer QM1-Standardpfad:** Legt Spiele automatisch im von QM1 etablierten Format an:
  - **Wii:** `<Ziel>/wbfs/Voller Titel [GAMEID]/GAMEID.wbfs` (bzw. gesplittet `.wbf1`, `.wbf2`)
  - **GameCube:** `<Ziel>/games/Voller Titel [GAMEID]/game.iso` (bzw. `disc2.iso`)
- **FAT32-Splitting (4 GiB / 2 GiB):** Zuverlässiges Aufteilen von Dateien an exakten 32-KiB- bzw. Sektorgrenzen, damit sie nahtlos auf FAT32-formatierten SD-Karten und USB-Laufwerken funktionieren.
- **Zweistufiger Import-Ablauf:**
  1. *Standard-Übertragung verwenden:* Startet direkt mit den voreingestellten QM1-Zieloptionen und automatischer Konvertierung.
  2. *Vorher selbst prüfen / anpassen:* Öffnet eine kompakte Prüfansicht, in der Zielordner, WBFS-Scrubbing, Split-Grenze und Pfadvorschau vor dem Start nochmals angepasst werden können.
- **Scrubbing-Schnelloptionen:**
  - *Scrub Empty Sectors:* Überspringt unbeschriebene Null-Sektoren zur Reduzierung der Backup-Größe.
  - *Remove Update Partition:* Entfernt die ungenutzte Wii-Systemupdate-Partition.
  - *WBFS Sector Size:* Wahl zwischen 2 MiB (SL-Standard), 4 MiB (DL-kompatibel) und 8 MiB.

### 3. Homebrew Downloader (Open Shop Channel)
- **Katalog-Browser:** Lädt die offizielle Open Shop Channel v3 API (`https://hbb1.oscwii.org/api/v3/contents`) mit Kategorien (*Utilities*, *Emulators*, *Games*, *Media*, *Demos*).
- **Zielablage:** Entpackt Apps automatisch und sauber nach `/apps/<slug>/` mit:
  - `boot.dol` bzw. `boot.elf` (Hauptausführbare Datei)
  - `meta.xml` (Name, Version, Beschreibung für den Homebrew-Kanal)
  - `icon.png` (Kanal-Icon)
- **Ausfallsicherheit & Fallback:** Robuste HTTP-Streams mit Timeout-, Retry- und Range-Resume-Unterstützung. Schlägt ein ZIP-Archiv fehl, werden die Einzel-Assets (`boot.dol`, `meta.xml`, `icon.png`) direkt vom Open Shop Channel bezogen.
- **Fehlerbehandlung:** Klare Fehlermeldungen bei fehlenden SAF-Schreibrechten oder Netzwerkfehlern statt stillem Scheitern.
- **Direkt-Download:** Eigene `.zip`-, `.wii`-, `.wad`- oder `.dol`-URLs können direkt geladen und installiert werden.

### 4. Tools, WAD-Manager & Cheat-Codes
- **WAD-Manager & Splitting:**
  - Inspektion von WAD-Dateien (Header, Ticket, TMD, Title-ID, benötigte IOS-Version).
  - WAD-Chunk-Splitting für FAT32 (`.wad.0`, `.wad.1`) und verlustfreies Wiederzusammenfügen (Merge).
  - Entpacken von WAD-Dateien in ihre Bestandteile.
- **Ocarina / Gecko Cheat-Manager:**
  - Integrierter GCT-Compiler: Wandelt Gecko-Hex-Codes direkt in binäre `.gct`-Cheat-Dateien um.
  - Online-Abruf von Gecko-Cheats anhand der Game-ID.
  - Export direkt in den Zielordner `/codes/<GAMEID>.gct` und `/txtcodes/<GAMEID>.txt`.
- **Bibliotheks-Tools:**
  - Batch-Normalisierung aller Spiele auf QM1-Dateinamen.
  - Export der Spieleliste als formatiertes Textdokument (`games_list.txt`) oder CSV (`games_list.csv`).
  - Erkennung von Duplikaten (gleiche Game-ID auf mehreren Medien).

### 5. Cover-Art & Muzei Live Wallpaper
- **GameTDB-Integration:** Lädt hochauflösende 2D-, 3D- und Disc-Cover automatisch anhand der Region und Game-ID herunter und speichert sie im App-Cache.
- **Muzei Live Wallpaper:** Eigener `MuzeiArtProvider`, der gecachte Spiele-Cover als rotierende Live-Hintergründe in Muzei bereitstellt.

### 6. Queue- & Live-Log-System
- **Asynchrone Job-Queue:** Hintergrundausführung aller rechenintensiven Kopiervorgänge, Konvertierungen und Prüfungen.
- **Live-Telemetrie:** Anzeige von Fortschrittsbalken, verarbeiteten Bytes, MB/s und Restzeitschätzung (ETA).
- **Sauberer Abbruch:** Sofortiger Abbruch ohne unvollständige Dateileichen auf dem Ziellaufwerk.
- **Detaillierte System-Logs:** Farbcodierte Protokolle (Info, Warnung, Fehler, Erfolg) mit Export- und Löschfunktion.

---

## Unterstützte Disc- & Archiv-Formate

| Format | Endung | Erkennung / Magic | Lesen | Schreiben / Konvertierung |
| :--- | :--- | :--- | :---: | :---: |
| **Wii / GC Plain ISO** | `.iso` | Nintendo Disc Magic (`0x5D1C9EA3` / `0xC2339F3D`) | Ja | Ja (reines Kotlin) |
| **WBFS (Single / Split)** | `.wbfs`, `.wbf1`… | `WBFS` (`0x57424653`) | Ja | Ja (reines Kotlin) |
| **Compact ISO (CISO)** | `.ciso` | `CISO` (`0x4349534F`) | Ja | Ja (reines Kotlin) |
| **GameCube Compressed (GCZ)** | `.gcz` | GCZ Deflate Magic | Ja | Transcode via JNI |
| **RVZ / WIA (Dolphin / Wiimm)** | `.rvz`, `.wia` | `RVZ\1` / `WIA\1` | Ja | **RVZ → ISO: Ja (reines Kotlin / ZSTD / XZ / BZip2)** |
| **NKit ISO** | `.nkit.iso` | NKit Header Tag | Ja (Header) | Standard Stream |
| **Wii WAD Package** | `.wad` | WAD Type Header (`Is`, `ib`…) | Ja | Ja (Split / Merge) |

---

## Download: Fertige APK (Direkt-Installation)

Um die App direkt auf einem Android-Gerät zu installieren, musst du **kein Quellcode-ZIP** entpacken oder manuell kompilieren:

1. **GitHub Actions Artifacts (Jeder Commit/Build):**
   - Wechsle im GitHub-Repository oben auf den Reiter **[Actions](../../actions)**.
   - Klicke auf den obersten, erfolgreichen Workflow-Lauf (*Android CI & APK Build*).
   - Scrolle ganz nach unten zum Bereich **Artifacts**.
   - Klicke auf **`app-debug`** (bzw. `tinywii-manager-debug-apk`). Der Download startet sofort.
   - Die heruntergeladene Datei enthält direkt die installierbare **`app-debug.apk`**.

2. **GitHub Releases (Stabile Versionen):**
   - Unter **[Releases](../../releases)** steht für jeden Release-Tag die fertige **`app-debug.apk`** direkt zum Einzel-Download bereit.

3. **Installation auf Android:**
   - Öffne die `.apk`-Datei auf deinem Smartphone oder Tablet und bestätige die Installation (ggf. „Aus dieser Quelle installieren“ einmalig in den Android-Einstellungen erlauben).

---

## Bauen & Entwickeln

Das Projekt nutzt Gradle mit Kotlin DSL (`build.gradle.kts`):

```bash
# Repository klonen
git clone https://github.com/DeinBenutzer/TinyWiiAndroid.git
cd TinyWiiAndroid

# Lokale Robolectric- & Unit-Tests ausführen
./gradlew testDebugUnitTest

# Debug-APK erstellen
./gradlew assembleDebug
```

Die fertige APK befindet sich nach dem Build unter `app/build/outputs/apk/debug/app-debug.apk`.

---

## Lizenz

Dieses Projekt ist unter der **GNU General Public License v3.0 (GPL-3.0)** lizenziert.

```text
TinyWiiAndroid - Android port of TinyWii Backup Manager
Copyright (C) 2026 TinyWiiAndroid Contributors
Based on TinyWii Backup Manager by QM1 / KiumOne (mq1)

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

Der vollständige Lizenztext ist in der Datei [`LICENSE`](LICENSE) im Root-Verzeichnis dieses Repositories hinterlegt und online unter [https://www.gnu.org/licenses/gpl-3.0.html](https://www.gnu.org/licenses/gpl-3.0.html) abrufbar.

---

## Credits & Danksagung

- **QM1 / KiumOne / mq1:** Besonderer Dank und Anerkennung für das ursprüngliche Desktop-Tool [TinyWiiBackupManager](https://github.com/mq1/TinyWiiBackupManager), dessen intuitive Bedienung, WBFS-Algorithmen und Ordnerkonventionen die Vorlage für diesen Android-Port bildeten.
- **Open Shop Channel (OSC):** Für die Bereitstellung des großartigen, freien Homebrew-Katalogs und der API v3 für die Wii-Community.
- **GameTDB:** Für die umfangreiche Datenbank an Spiele-Covern und Disc-Artworks.
- **Wiimm / WIT & Dolphin Emulator Team:** Für die offene Dokumentation der WBFS-, CISO- und WAD-Strukturen sowie der Nintendo-Disc-Dateisysteme.
