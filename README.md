# Wii Manager Mobile — Wii & GameCube Backup Suite für Android

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](https://www.gnu.org/licenses/gpl-3.0.html)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-purple.svg)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-green.svg)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20(Material%203)-blueviolet.svg)](https://developer.android.com/jetpack/compose)

**Wii Manager Mobile** ist ein nativer Android-Backup-Manager für Nintendo Wii und GameCube (inspiriert vom Desktop-Tool **TinyWii Backup Manager** von **mq1**). Die App konvertiert **RVZ / WIA direkt auf dem Smartphone oder Tablet zu WBFS oder ISO** – komplett ohne PC – und überträgt Spiele sowie Homebrew-Apps direkt in die passende Ordnerstruktur auf USB-Sticks und SD-Karten für **USB Loader GX**, **WiiFlow** und **Nintendont**.

---

## Inhaltsverzeichnis

- [Highlights](#highlights)
- [Hauptfunktionen](#hauptfunktionen)
  - [1. RVZ/WIA → WBFS & ISO direkt auf Android (ohne PC)](#1-rvzwia--wbfs--iso-direkt-auf-android-ohne-pc)
  - [2. Performance-Pipeline für USB/SD & SAF](#2-performance-pipeline-für-usbsd--saf)
  - [3. Spielerkennung & Game-Library](#3-spielerkennung--game-library)
  - [4. Automatische mq1-Ordnerstruktur & FAT32-Splitting](#4-automatische-mq1-ordnerstruktur--fat32-splitting)
  - [5. Homebrew Downloader (Open Shop Channel)](#5-homebrew-downloader-open-shop-channel)
  - [6. WAD-Manager, Ocarina-Cheats & GameTDB-Cover](#6-wad-manager-ocarina-cheats--gametdb-cover)
  - [7. Einstiegs-Guide, Queue & Live-Logs](#7-einstiegs-guide-queue--live-logs)
- [Unterstützte Disc- & Archiv-Formate](#unterstützte-disc---archiv-formate)
- [Kurzanleitung](#kurzanleitung)
- [Download: Fertige APK](#download-fertige-apk)
- [Bauen & Entwickeln](#bauen--entwickeln)
- [Lizenz](#lizenz)
- [Credits & Danksagung](#credits--danksagung)

---

## Highlights

- **Kein PC erforderlich:** Dekomprimiert Dolphin-**RVZ** und **WIA** (Zstandard, LZMA, LZMA2, Bzip2, Purge, None inkl. RVZ-LFG-PRNG-Unpacking) zu **100 % in reinem Kotlin** direkt in bootfähige **WBFS**- oder **ISO**-Dateien.
- **Bitgenaue Wii-Integritätsprüfung:** Vollständige H0/H1/H2-Hashbaum-Berechnung, AES-128-CBC-Re-Encryption, `wia_except_list_t`-Unterstützung, Live-**H2/H3-Abgleich** gegen die Partition-H3-Tabelle sowie Post-Write-WBFS-Bootability-Check.
- **Konstante USB/SD-Schreibgeschwindigkeit:** Mehrkern-Cluster-Dekodierung (`Dispatchers.Default`), entkoppelte Producer-Consumer-Pipeline mit Buffer-Pool (`Channel`) und 4–8 MiB gepuffertem SAF-I/O bzw. `FileChannel.transferTo`.
- **Strikte Quellentrennung:** Klare Trennung zwischen **Internem Speicher** und **USB / SD-Karte** inklusive automatischer Erkennung des Ziel-Laufwerks via Android Storage Access Framework (SAF).

---

## Hauptfunktionen

### 1. RVZ/WIA → WBFS & ISO direkt auf Android (ohne PC)
- **Direktes Streaming ohne Zwischen-ISO:** Wandelt `.rvz` und `.wia` in einem Durchgang sektor- und offsetgenau in `.wbfs` (inkl. 2/4/8-MiB-WBFS-Blöcken & optionalem Scrubbing von Leerblöcken und Update-Partitionen) oder in vollständige `.iso`-Abbilder um.
- **Spezifikationsgetreue Wii-Partitionen:** Korrekte Behandlung von `0x20000`-Partitions-Alignment, 64-Sektor-Subgruppen (auch bei 128-KiB-Chunks und unvollständigen Abschluss-Clustern), RVZ-PRNG-Packing sowie Exception-Listen.
- **Live-H2/H3-Verifikation:** Jeder rekonstruierte Wii-Cluster-Subgroup-Hash wird gegen die H3-Tabelle der Partition geprüft; nach dem Schreiben wird der erzeugte WBFS-Header samt `wlba_table`, Disc-Header (`0x000`), Partitionstabelle (`0x40000`) und Region-Header (`0x4E000`) validiert.

### 2. Performance-Pipeline für USB/SD & SAF
- **CPU & I/O entkoppelt:** Parallele Dekompression, Hash-Berechnung und AES-Verschlüsselung auf mehreren CPU-Kernen (`Dispatchers.Default`) speisen eine begrenzte Ausgabewarteschlange (`Channel`) mit strikter Blockreihenfolge, während der Writer asynchron auf `Dispatchers.IO` schreibt.
- **Große Puffer & Buffer-Reuse:** Konfigurierbare **1 / 2 / 4 / 8 MiB** Stream-I/O-Puffer (Standard: **4 MiB**), wiederverwendbare `ByteArray`-Pools sowie wiederverwendete `MessageDigest`- und `Cipher`-Instanzen vermeiden GC-Pausen und Durchsatzeinbrüche.
- **Kein Mid-Loop-Flush & Zero-Copy-Kopieren:** Auf USB/SD wird erst einmalig beim Abschluss einer Datei geflusht/gesynct; reine Kopier-, Split- und Merge-Vorgänge nutzen nach Möglichkeit `FileChannel.transferTo`.
- **Geglättete Fortschrittsanzeige:** Gedrosselte UI-Updates (~350 ms) mit gleitendem Durchschnitts-Durchsatz (MiB/s) und stabiler Restzeitschätzung (ETA).

### 3. Spielerkennung & Game-Library
- **Robuste Disc- & Pfad-Erkennung:** Liest echte Nintendo-Header (`0x5D1C9EA3` Wii / `0xC2339F3D` GameCube) aus `.rvz`, `.wia`, `.wbfs`, `.iso`, `.ciso`, `.gcz` und `.nkit.iso` und nutzt bei unvollständigen Headern saubere Fallbacks aus Ordnernamen (`Titel [GAMEID]`), Dateinamen, Region-Code und Systemkontext.
- **Split-Set-Erkennung & Diagnose:** Gruppiert mehrteilige Backups (`.wbfs`/`.wbf1`/`.wbf2`, `.iso.0`/`.iso.1`, `.part0.iso`) automatisch und meldet fehlende Teildateien sofort als Warnung.
- **Übersichtliche Karten & Detailansicht:** Jede Spielkarte zeigt Titel, Game-ID, Region, Format (inkl. Kompression), Dateigröße, Split-Anzahl, Herkunft (`Intern` vs. `USB/SD`) und Prüfstatus (*Bereit*, *Geprüft*, *Prüfen*, *Defekt*). Die Detailansicht zeigt zusätzlich die automatische Zielpfad-Vorschau, virtuelle Disc-Größe, WBFS-Block-Map und alle Teildateien.

### 4. Automatische mq1-Ordnerstruktur & FAT32-Splitting
- **Automatische Ablage nach mq1-Standard:**
  - **Wii:** `<Ziel>/wbfs/Voller Titel [GAMEID]/GAMEID.wbfs` (bei Split: `.wbf1`, `.wbf2` …)
  - **GameCube:** `<Ziel>/games/Voller Titel [GAMEID]/game.iso` (bzw. `disc2.iso`)
- **Nur-lesende mq1-Pfadprüfung (*mq1-Pfade prüfen*):** Scannt das Ziel-Laufwerk lesend auf korrekte `/wbfs/`- und `/games/`-Struktur sowie SAF-Duplikate (` (1)`) und zeigt eine klare Übersicht – komplett ohne Dateien umzubenennen oder zu verändern.
- **FAT32-kompatibles Splitting:** Wählbare Split-Grenzen (**4 GiB FAT32**, **2 GiB**, **1 GiB**, **Kein Split** oder **Benutzerdefiniert in MiB**), exakt an 32-KiB-Sektorgrenzen ausgerichtet.
- **Scrubbing-Optionen:** Leere Blöcke auslassen (*Scrub Empty Sectors*), Wii-Update-Partition entfernen (*Remove Update Partition*) und WBFS-Blockgröße wählen (2 MiB / 4 MiB / 8 MiB).

### 5. Homebrew Downloader (Open Shop Channel)
- **Integrierter OSC-v3-Katalog:** Durchsuche und filtere Wii-Homebrew-Apps (*Utilities*, *Emulators*, *Games*, *Media*, *Demos*) direkt in der App.
- **Direkte Installation nach `/apps/<slug>/`:** Entpackt `boot.dol`/`boot.elf`, `meta.xml` und `icon.png` direkt auf dein Ziel-Laufwerk – inkl. Mirror-Fallback, Einzeldatei-Fallback und Unterstützung für eigene ZIP-/DOL-URLs.

### 6. WAD-Manager, Ocarina-Cheats & GameTDB-Cover
- **WAD-Manager & Splitter:** Inspektion von `.wad`-Paketen (Title-ID, Typ, benötigtes IOS, Inhalte), FAT32-Chunk-Split (`.wad.0`, `.wad.1`), verlustfreies Zusammenfügen (Merge) und Entpacken in Einzelkomponenten.
- **Ocarina / Gecko Cheat-Manager:** Importiert `.txt`/`.gct`, lädt Gecko-Cheats anhand der Game-ID online, kompiliert binäre `.gct`-Dateien und exportiert direkt nach `/codes/<GAMEID>.gct`.
- **GameTDB-Cover:** Lädt 3D-Boxart, 2D-Cover und Disc-Artworks automatisch anhand von Game-ID & Region in den lokalen Offline-Cache.
- **Bibliotheks-Werkzeuge:** Duplikat-Erkennung, nur-lesende Prüfung auf mq1-Ordner-/Dateipfade (*mq1-Pfade prüfen*) sowie Export als `games_list.txt` oder `games_list.csv`.

### 7. Einstiegs-Guide, Queue & Live-Logs
- **Kurzanleitung beim Erststart:** Ein 3-Schritte-Guide erklärt beim ersten Öffnen die Einrichtung des Ziel-Laufwerks, den Spiele-Import sowie Homebrew, Queue & Logs – und lässt sich unter **Tools → Kurzanleitung** jederzeit erneut öffnen.
- **Queue & Logs:** Alle Konvertierungen, Transfers, Splits, Prüfungen und Downloads laufen asynchron mit Live-Fortschritt, Abbruch-Option (inkl. Aufräumen unvollständiger Dateien) und detaillierten Protokollen.

---

## Unterstützte Disc- & Archiv-Formate

| Format | Endung | Erkennung / Magic | Lesen | Konvertierung / Schreiben |
| :--- | :--- | :--- | :---: | :---: |
| **Dolphin RVZ** | `.rvz` | `RVZ\1` (`0x52565A01`) | Ja | **RVZ → WBFS & ISO (100 % Kotlin, Zstd/LZMA/LZMA2/Bzip2/Purge)** |
| **Wiimm WIA** | `.wia` | `WIA\1` (`0x57494101`) | Ja | **WIA → WBFS & ISO (100 % Kotlin)** |
| **WBFS (Single / Split)** | `.wbfs`, `.wbf1`… | `WBFS` (`0x57424653`) | Ja | **WBFS ↔ ISO, Split & Merge (reines Kotlin)** |
| **Wii / GC Plain ISO** | `.iso`, `.iso.0`… | `0x5D1C9EA3` / `0xC2339F3D` | Ja | **ISO ↔ WBFS, ISO ↔ CISO, Split & Merge (reines Kotlin)** |
| **Compact ISO (CISO)** | `.ciso` | `CISO` (`0x4349534F`) | Ja | **CISO → ISO & WBFS (reines Kotlin)** |
| **GameCube GCZ** | `.gcz` | GCZ Deflate Magic | Ja | Header-Inspektion & Stream-Kopie |
| **NKit ISO** | `.nkit.iso` | NKit Header Tag | Ja | Header-Inspektion & Stream-Kopie |
| **Wii WAD Package** | `.wad` | WAD Header (`Is`, `ib`…) | Ja | **Inspektion, Split, Merge & Unpack (reines Kotlin)** |

---

## Kurzanleitung

1. **Ziel-Laufwerk verbinden & auswählen:** USB-Stick oder SD-Karte (per OTG oder Kartenslot) anschließen und in **Wii Manager Mobile** einmalig als Ziel-Laufwerk auswählen.
2. **Spiele importieren:** In der **Library** auf *Import* tippen, `.rvz`, `.wia`, `.iso` oder `.wbfs` auswählen – die App konvertiert Wii-Spiele automatisch ins FAT32-fähige `/wbfs/`-Layout (inkl. H2/H3-Check) und GameCube-Spiele nach `/games/`.
3. **Homebrew installieren & Status prüfen:** Im Tab **Homebrew** Apps wie *USB Loader GX* oder *Nintendont* direkt nach `/apps/` laden und alle Vorgänge in **Queue** & **Logs** überwachen.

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

# JVM-Engine-Tests ausführen (RVZ/WIA, LFG, H0/H1/H2/H3, WBFS, Parser)
./gradlew :app:testDebugUnitTest --tests "com.example.BinaryDiscEngineTest"

# Debug-APK bauen
./gradlew assembleDebug
```

Die erzeugte APK liegt anschließend unter `app/build/outputs/apk/debug/app-debug.apk`.

---

## Lizenz

Dieses Projekt steht unter der **GNU General Public License v3.0 (GPL-3.0)**.

```text
Wii Manager Mobile - Wii & GameCube Backup Suite for Android
Copyright (C) 2026 Wii Manager Mobile Contributors
Based on TinyWii Backup Manager by mq1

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

## Credits & Danksagung

- **mq1:** Für das ursprüngliche Desktop-Tool [TinyWiiBackupManager](https://github.com/mq1/TinyWiiBackupManager) und dessen WBFS-/Ordnerkonventionen.
- **Dolphin Emulator Team & Wiimm (WIT):** Für die offenen Spezifikationen zu RVZ, WIA, WBFS, CISO, WAD und Wii-Partitions-Hashbäumen.
- **Open Shop Channel (OSC):** Für den freien Wii-Homebrew-Katalog (API v3).
- **GameTDB:** Für die Spiele-Cover- und Disc-Artwork-Datenbank.
