# Wii Manager Mobile — Wii, GameCube & Emulator Suite für Android

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](https://www.gnu.org/licenses/gpl-3.0.html)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-purple.svg)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024%2B)-green.svg)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20(Material%203)-blueviolet.svg)](https://developer.android.com/jetpack/compose)

**Wii Manager Mobile** ist ein eigenständiges Open-Source-Android-Projekt (GPL-3.0) im modernen **Wii-Black / Wii-White**-Design mit **Wii-Cyan (`#00B4FF`)**-Akzenten. Die App verwaltet, konvertiert und überträgt **Nintendo Wii**-, **GameCube (Nintendont)**- und **Wii-Emulator-ROMs** komplett ohne PC – direkt auf USB/SD, per **Wiiload**, über den integrierten **WLAN-FTP-Client** oder direkt aus verknüpften **Cloud-Ordnern (SAF)** und **Heim-NAS-Servern (WebDAV HTTPS & FTP)**.

Die Oberfläche ist vollständig in **6 Sprachen** lokalisiert: **Englisch (EN)**, **Deutsch (DE)**, **Spanisch (ES)**, **Französisch (FR)**, **Italienisch (IT)** und **Portugiesisch (PT)**.

---

## Inhaltsverzeichnis

- [Highlights](#highlights)
- [Hauptfunktionen](#hauptfunktionen)
  - [1. Konvertierung & USB/SD-Verwaltung (Wii, GameCube & Emulatoren)](#1-konvertierung--usbsd-verwaltung-wii-gamecube--emulatoren)
  - [2. Homebrew-Tab, App-Info & Smart-Quellen](#2-homebrew-tab-app-info--smart-quellen)
  - [3. FTP-Client (WLAN)](#3-ftp-client-wlan)
  - [4. Cloud- & NAS-Anbindung (Direkt-Pipeline & Save-/Spiele-Upload)](#4-cloud---nas-anbindung-direkt-pipeline--save-spiele-upload)
  - [5. Systeme, Emulatoren & Path Checker (nur lesend)](#5-systeme-emulatoren--path-checker-nur-lesend)
  - [6. Integrierter 7-Modul-Echtzeit-Selbsttest](#6-integrierter-7-modul-echtzeit-selbsttest)
  - [7. Automatische Versionierung, In-App-Updater & APK-Bereinigung](#7-automatische-versionierung-in-app-updater--apk-bereinigung)
- [Unterstützte Disc-, ROM- & Archiv-Formate](#unterstützte-disc--rom---archiv-formate)
- [Konvertierungs-Tutorial (Schritt für Schritt)](#konvertierungs-tutorial-schritt-für-schritt)
- [Download, Installation & Hinweis zu Google Play Protect](#download-installation--hinweis-zu-google-play-protect)
- [Änderungsprotokoll (Changelog)](#änderungsprotokoll-changelog)
- [Bauen & Entwickeln](#bauen--entwickeln)
- [Lizenz](#lizenz)
- [Credits & Shoutouts](#credits--shoutouts)

---

## Highlights

- **Wii-Black & Wii-White Design (`#00B4FF`):** Eigenständige Konsolen-Ästhetik mit wählbarem dunklem (*Wii Black*) und hellem (*Wii White*) Modus, Wii-Cyan-Akzenten, Disc-Artwork-Kacheln, System-Badges und optionaler Hintergrundmusik.
- **Mehrsprachig (6 Sprachen):** Vollständig übersetzt in **EN, DE, ES, FR, IT und PT** (inkl. Systemstandard) – direkt umschaltbar unter *Tools → Erscheinungsbild & Sprache*.
- **Wii & GameCube ohne PC:** Dekomprimiert **RVZ** und **WIA** zu **100 % in reinem Kotlin** direkt nach **WBFS** oder **ISO** (mit Live-**H0/H1/H2/H3-Prüfung** und **FAT32-Splitting**) sowie GameCube-Images (`.rvz`, `.wia`, `.gcm`, `.ciso`, `.iso`) direkt zu Nintendont-`game.iso`.
- **Smarter Homebrew-Browser:** **Open Shop Channel (OSC)**, **GitHub Releases**, eigene Repos mit **Smart-Link-Detektor**, optionale Presets (**WiiBrew**, **GitHub-Suche**, optional **ForTheUsers Wii U**), detailliertes **App-Info-Overlay** und einzeln schaltbare Quellen.
- **WLAN-FTP & Cloud / NAS:** Direkte 2-Spalten-Schnellzugriffe im Homebrew-Tab sowie im Tools-Tab – inklusive **Download → Konvertieren → USB/SD** und **Streaming-Upload für Game Saves (`/WiiSaves/`) & Spiele (`/WiiGames/`)**.
- **7-Modul-Echtzeit-Selbsttest:** Prüft Einstellungen, Konvertierung, Archive, Homebrew-API, Update-Checker, Musik-Engine sowie SAF-Speicher direkt in der App und meldet fehlende Voraussetzungen ehrlich.
- **Dynamischer In-App-Updater mit Auto-Cleanup:** Fortlaufende GitHub-Releases (`v1.0.<run_number>`), In-App-Download ohne starre Dateinamen und automatisches Löschen alter Update-APKs nach erfolgreicher Installation.

---

## Hauptfunktionen

### 1. Konvertierung & USB/SD-Verwaltung (Wii, GameCube & Emulatoren)
- **Wii RVZ / WIA / ISO / CISO → WBFS & ISO:** Direkte Streaming-Konvertierung ohne Zwischen-ISO mit wählbaren **FAT32-Split-Optionen** (**4 GiB FAT32**, **2 GiB**, **1 GiB**, **Kein Split**, **Benutzerdefiniert in MiB**), WBFS-Blockgrößen (**2 / 4 / 8 MiB**), Scrubbing leerer Blöcke, optionalem Entfernen der Update-Partition sowie Live-H2/H3- und WBFS-Header-/WLBA-Verifikation.
- **GameCube → Nintendont ISO:** Automatische Erkennung per Disc-Header (`0xC2339F3D`) und Ausgabe nach `/games/<Titel> [<GAMEID>]/game.iso` (Disc 2 automatisch `disc2.iso`).
- **Bibliothek, Warteschlange, Archive & Logs:** Übersichtliche Spielbibliothek mit GameTDB-Cover-Cache, WAD-Manager/Splitter, Ocarina/Gecko-Cheats, paralleler Producer-Consumer-Warteschlange mit konfigurierbaren I/O-Puffern (1–8 MiB), automatischem Archiv-Entpacken (`.zip`, `.7z`, `.gz`) und detailliertem Logs-Tab (inkl. CSV/TXT-Export).
- **Auto-Konvertieren / Formatieren (Standard: AN):** Erkennt System & Format automatisch (inkl. N64 `.v64`/`.n64` → Big-Endian `.z64`). Ist der Schalter deaktiviert, werden Dateien **1:1 unverändert** kopiert.

### 2. Homebrew-Tab, App-Info & Smart-Quellen
- **Integrierte Quellen:** **Open Shop Channel (OSC v3)** und **GitHub Releases** mit Direkt-Installation nach `/apps/<slug>/` und **Wiiload** (*Auf Wii starten*).
- **App-Info-Overlay (`ModalBottomSheet`):** Ein Tipp auf eine Homebrew-App-Karte oder das dezente Info-Icon öffnet die Detailansicht mit App-Icon, Entwickler/Autor, Quelle, Kategorie-Badge, Version, Dateigröße, vollständiger Beschreibung, Zielpfad (`/apps/<slug>/`), Kurz-Erklärung bei bekannten Wii-Apps sowie Direkt-Aktionen (*Auf Wii starten*, *Installieren*, *Projektseite öffnen*).
- **Eigene Repos mit Smart-Link-Detektor:** Beim Hinzufügen einer HTTPS-URL prüft die App URL, `Content-Type` und Server-Antwort und erkennt automatisch:
  - **JSON-Feeds:** Open Shop Channel (OSC), `libget`-Format sowie JSON-Arrays/-Objekte.
  - **Code-Forges:** GitHub-Repos, GitHub Releases, GitHub-Suche sowie GitLab-, Codeberg- und Gitea-Releases.
  - **MediaWiki-Wikis:** Automatische Erkennung z. B. von **WiiBrew** über die MediaWiki-API.
  - **Direkte Downloads:** `.zip`-, `.dol`- und `.elf`-Dateilinks.
  - **Klare Rückmeldung bei normalen Webseiten:** Reguläre HTML-Seiten ohne unterstützte API erzeugen eine verständliche Meldung statt kryptischer JSON-Fehler.
- **Optionale Quell-Presets:** **WiiBrew (Wiki-API)**, **GitHub Wii-Homebrew-Suche** und optional **ForTheUsers (Wii U)** (standardmäßig deaktiviert, mit klarem Wii-U-Hinweis).
- **Quellen einzeln steuerbar:** Unter *Tools → Homebrew-Quellen & Browser* lässt sich jede einzelne Quelle (OSC, GitHub Releases, Presets und eigene Repos) separat ein- und ausschalten.
- **Aufgeräumte Schnellzugriffe:** **`FTP`** und **`Cloud / NAS`** sitzen optisch getrennt in einer eigenen, symmetrischen 2-Spalten-Zeile direkt unterhalb der Homebrew-Quellen-Leiste und über der Suchleiste.

### 3. FTP-Client (WLAN)
- Erreichbar sowohl direkt im **Homebrew-Tab** als auch unter **Tools → FTP-Übertragung (WLAN)** (mit denselben in `SharedPreferences` gespeicherten Verbindungsdaten).
- Verbindet sich direkt per WLAN mit der Wii (**WiiXplorer** / **ftpii**) oder einem NAS im **Binary Mode** und wählbarem **Passiv-Modus (`PASV`, Standard: aktiv)** mit ehrlicher Statusanzeige (*Verbunden*, *Zeitüberschreitung*, *Verbindung abgelehnt*, *Login fehlgeschlagen*).
- **Remote-Dateibrowser & Aktionen:** Verzeichnisse wechseln, neue Ordner anlegen, Remote-Dateien löschen, Dateien aufs Handy herunterladen, unterstützte Spiele/ROMs direkt herunterladen & auf USB/SD konvertieren sowie Dateien, Save-Ordner (als ZIP) und Spiele hochladen – inklusive **Warnhinweis ab 100 MB** vor großen WLAN-Uploads, Fortschritt/Geschwindigkeit und Abbruch-Button.

### 4. Cloud- & NAS-Anbindung (Direkt-Pipeline & Save-/Spiele-Upload)
- Erreichbar über die 2er-Leiste im **Homebrew-Tab** sowie unter **Tools → Cloud & NAS**.
- **Cloud-Ordner über Android SAF:** Freigegebene Ordner aus installierten Cloud-Apps (**Google Drive**, **OneDrive**, **Dropbox**, **Nextcloud**) über den Android-Systemdialog verknüpfen – ganz ohne Fake-OAuth oder gespeicherte Cloud-Passwörter.
- **Heim-NAS & Direkt-Server:** Direkte Anbindung über **WebDAV (HTTPS)** (streng verschlüsselt ohne HTTP-Downgrade) oder **FTP** mit Servername, Adresse, Port, Benutzername, maskiertem Passwort und optionalem Startordner (z. B. `/WiiGames/`). Für Windows-Freigaben (SMB) weist die App ehrlich auf WebDAV/FTP oder Android-SAF-Anbieter hin.
- **Direkt-Pipeline „Herunterladen → Konvertieren → auf USB/SD“:**
  - Unterstützt `.rvz`, `.wia`, `.iso`, `.wbfs`, `.wbf1`, `.gcz`, `.gcm`, `.zip`, `.7z`, `.n64`, `.z64` und `.sfc`.
  - Führt vor dem Start eine **`StatFs`-Speicherprüfung** auf den App-Cache durch, streamt mit 64-KiB-Puffer inkl. Fortschritt, Geschwindigkeit (`KB/s` / `MB/s`) und Abbruch-Button, übergibt die Datei automatisch an die Konvertierungs-Pipeline und löscht temporäre Dateien nach Abschluss, Fehler oder Abbruch automatisch im `finally`-Block.
- **Game Saves & Spiele hochladen:**
  - **Game Save sichern:** Einzelne Save-Dateien (`data.bin`, `.gci`, `.raw`, `.sav`, `.zip` u. a.) oder einen kompletten Save-Ordner (wird automatisch als ZIP gepackt) direkt in einen wählbaren Zielordner hochladen – Standard-Vorschlag: **`/WiiSaves/`**.
  - **Spiel-Backup hochladen:** Spieldateien (`.wbfs`, `.wbf1`, `.rvz`, `.wia`, `.iso`, `.gcz`, `.gcm`, `.n64`, `.z64`, `.sfc`) mit automatischem **Warnhinweis ab 100 MB** hochladen – Standard-Vorschlag: **`/WiiGames/`** (bzw. aktuell geöffneter Ordner).
  - **Echter 64-KiB-Streaming-Upload:** Direktes Streamen über `DocumentFile` (Cloud SAF), HTTP-`PUT` mit automatischem `MKCOL` (WebDAV HTTPS) und Binary/PASV (FTP) ohne vollständiges Laden in den RAM; alle Vorgänge werden ohne Passwörter im **Logs**-Tab protokolliert.

### 5. Systeme, Emulatoren & Path Checker (nur lesend)
- **Alle gängigen Wii-Emulatoren & eigene Emulatoren:**

| System | Emulator(en) | Unterstützte Endungen | Standard-Zielordner | `.zip`-Standard |
| :--- | :--- | :--- | :--- | :---: |
| **N64** | Not64 / Wii64 | `.z64`, `.n64`, `.v64` (Auto → `.z64`) | `/not64/roms/` (oder `/wii64/roms/`) | Entpacken (`.zip`/`.7z`/`.gz`) |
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

- **Path Checker (streng nur lesend):** Prüft `/wbfs/`, `/games/` und alle aktiven Emulator-Ordner auf korrekte Pfade, SAF-Duplikate (` (1)`) und unentpackte Archive – ohne jemals Dateien umzubenennen, zu verschieben oder neu zu erstellen.

### 6. Integrierter 7-Modul-Echtzeit-Selbsttest
- Erreichbar im **Tools-Tab** (*App-Selbsttest*) sowie direkt über den **Logs-Tab**.
- Führt 7 Diagnosemodule in Echtzeit aus:
  1. **Einstellungen & Persistenz**
  2. **Datei-Analyse (Magic-Bytes & Header)** sowie optionale **Konvertierung & Ausgabeverifikation**
  3. **Archiv-Engine (`commons-compress`) & N64 Byte-Swap**
  4. **Homebrew-API & Größen-Resolver**
  5. **Update-Checker (GitHub Release)**
  6. **Hintergrundmusik-Engine (`res/raw/bgm_*`)**
  7. **SAF-Berechtigungen & Speicherplatz**
- Fehlende externe Voraussetzungen (z. B. keine angeschlossene SD-Karte / USB-Freigabe, keine ausgewählte Testdatei oder fehlende Netzwerk-/Wiiload-Verbindung) werden transparent mit klarem Status (`PASS`, `WARN`, `SKIP`, `FAIL`) statt falscher Fehler angezeigt.

### 7. Automatische Versionierung, In-App-Updater & APK-Bereinigung
- **Fortlaufende Versionierung:** Jeder GitHub-Actions-Build erzeugt automatisch eine streng steigende Version (`v1.0.<run_number>`, `versionCode = <run_number> + 200`) und veröffentlicht die signierte APK als `WiiManagerMobile-v1.0.<run_number>.apk`.
- **Dynamischer Update-Checker & In-App-Downloader:** Fragt die GitHub-Releases-API dynamisch ab (ohne fest einkodierten Dateinamen, ignoriert Drafts und unsignierte APKs), vergleicht Versionen numerisch korrekt (z. B. `v1.0.10` > `v1.0.9`) und lädt Updates direkt in der App herunter.
- **Automatische APK-Bereinigung:** Nach erfolgreicher Installation räumt die App beim nächsten Start alte oder bereits installierte Update-APKs automatisch aus dem eigenen Cache (`wmm_updates`) auf, um Speicherplatz auf dem Gerät freizugeben.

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
| **Game Saves (Upload/Backup)** | `data.bin`, `.gci`, `.raw`, `.sav`, `.zip` (oder kompletter Save-Ordner) | Dateiauswahl / SAF-Ordner | Ja | **Direkt-Upload (bzw. ZIP-Backup) nach `/WiiSaves/` über Cloud SAF, WebDAV & FTP** |

---

## Konvertierungs-Tutorial (Schritt für Schritt)

Die ausführliche 4-Schritte-Anleitung erscheint beim Erststart und lässt sich jederzeit unter **Tools → Cover & Credits → Tutorial & Kurzanleitung öffnen** aufrufen:

1. **Ziel-Laufwerk verbinden & auswählen:** USB-Stick oder SD-Karte anschließen und in **Wii Manager Mobile** einmalig als Ziel-Laufwerk wählen.
2. **Systeme & Emulatoren festlegen:** Beim Erststart (oder unter **Tools → Systeme & Emulatoren**) die gewünschten Systeme aktivieren, bei Bedarf Zielordner/Auto-Unzip anpassen oder eigene Emulatoren anlegen.
3. **Konvertieren & Übertragen:**
   - **Lokal (USB/SD/Handy):** In der **Library** auf *Import* tippen → automatische Konvertierung (Wii → `/wbfs/`, GameCube → `/games/`, Retro-ROMs → jeweiliger Emulator-Ordner).
   - **Aus Cloud / NAS / FTP:** Im **Homebrew-Tab** (oder unter **Tools**) **Cloud / NAS** oder **FTP** öffnen → Spiel wählen → *Konvertieren* startet Download, Speicherprüfung, Konvertierung auf USB/SD und anschließende Cache-Bereinigung.
4. **Prüfen & Homebrew verwalten:** Mit dem **Path Checker** (nur lesend) alle Pfade kontrollieren, im **Homebrew-Tab** Apps installieren oder per **Wiiload** starten und Fortschritt in **Queue** & **Logs** verfolgen.

---

## Download, Installation & Hinweis zu Google Play Protect

### Installation über GitHub Releases (empfohlen)
1. Öffne die **[GitHub-Releases-Seite](../../releases)** und wähle das neueste Release (`Wii Manager Mobile v1.0.<run_number>`).
2. Lade die dort angehängte, v1 + v2 signierte APK-Datei **`WiiManagerMobile-v1.0.<run_number>.apk`** auf dein Android-Gerät herunter (Android 7.0 / API 24 oder neuer).
3. Tippe auf die heruntergeladene APK-Datei, erlaube bei Bedarf einmalig die Installation aus der verwendeten Quelle (**„Unbekannte Apps installieren“**) und schließe die Installation ab.
4. **In-App-Updates:** Künftige Updates lassen sich direkt über **Tools → App-Updates** prüfen, herunterladen und installieren (dafür in Android einmalig *„Unbekannte Apps installieren“* für *Wii Manager Mobile* erlauben). Nach der Installation wird die alte Update-APK automatisch aus dem Cache entfernt.

### Hinweis zum Google Play Protect Scan („Wird gescannt…“)
Da **Wii Manager Mobile** als Open-Source-App direkt über GitHub Releases (Sideloading außerhalb des Google Play Stores) verteilt wird, zeigt Android beim ersten Installieren einer neuen APK-Version standardmäßig kurz den **Google Play Protect Scan** (*„App wird gescannt…“*) an. Das ist ein normaler Sicherheitsvorgang von Android für direkt geladene APKs – warte einfach kurz ab, bis der Scan durchgelaufen ist, und tippe anschließend auf **Installieren**. Die offizielle Signatur-Prüfsumme (SHA-256-Fingerprint) steht zur Überprüfung direkt in den jeweiligen GitHub-Release-Notes.

---

## Änderungsprotokoll (Changelog)

Alle aktuellen Neuerungen, Verbesserungen und Fehlerbehebungen findest du kompakt zusammengefasst in **[`CHANGELOG.md`](CHANGELOG.md)**.

---

## Bauen & Entwickeln

Das Projekt verwendet Gradle mit Kotlin DSL (`build.gradle.kts`):

```bash
# Repository klonen
git clone https://github.com/Demlicc/WiiManager-mobile-.git
cd WiiManager-mobile-

# Alle Unit- & Robolectric-Tests ausführen
./gradlew :app:testDebugUnitTest

# Debug-APK bauen
./gradlew assembleDebug
```

Die erzeugte Debug-APK liegt anschließend unter `app/build/outputs/apk/debug/app-debug.apk`.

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
- **Open Shop Channel (OSC) & WiiBrew:** Für den freien Wii-Homebrew-Katalog (API v3) und die Community-Dokumentation.
- **GameTDB:** Für die Spiele-Cover- und Disc-Artwork-Datenbank.
