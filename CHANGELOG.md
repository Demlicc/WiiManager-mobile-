# Changelog — Wii Manager Mobile

Alle wesentlichen Änderungen an **Wii Manager Mobile** werden hier dokumentiert.

## [1.0.x] — Aktueller Stand

### Neu
- **Cloud- & NAS-Anbindung (`Cloud & NAS`):**
  - Verknüpfung freigegebener Cloud-Ordner (Google Drive, OneDrive, Dropbox, Nextcloud) direkt über **Android SAF** – ohne Fake-OAuth.
  - Direkte Anbindung von **Heim-NAS- & Direkt-Servern** über **WebDAV (HTTPS)** und **FTP** inkl. Startordner, maskierter Passwörter und ehrlichem Hinweis zu Windows-Freigaben (SMB).
  - **Direkt-Pipeline „Herunterladen → Konvertieren → auf USB/SD“** für `.rvz`, `.wia`, `.iso`, `.wbfs`, `.wbf1`, `.gcz`, `.gcm`, `.zip`, `.7z`, `.n64`, `.z64` und `.sfc` mit `StatFs`-Speicherprüfung, 64-KiB-Streaming, Fortschritt/Abbruch und automatischer Bereinigung temporärer Dateien.
  - **Streaming-Upload für Game Saves & Spiele:** Direkte Backup-Funktion in Cloud (SAF), WebDAV (HTTP `PUT`) und FTP für einzelne Save-Dateien (`data.bin`, `.gci`, `.raw`, `.sav`, `.zip`), komplette Save-Ordner (automatisch als ZIP gepackt, Standard `/WiiSaves/`) sowie Spiele-Backups (Standard `/WiiGames/`, mit Warnhinweis ab 100 MB).
- **WLAN-FTP-Client:**
  - Direkter FTP-Client für Wii (*WiiXplorer* / *ftpii*) und NAS im Binary- und Passiv-Modus (`PASV`) mit dauerhaft gespeicherten Verbindungsdaten, Remote-Dateibrowser, Ordner-Erstellung, Löschen, Download, Direkt-Konvertierung und Upload (inkl. 100-MB-Warnhinweis).
- **Homebrew App-Info-Overlay (`ModalBottomSheet`):**
  - Tipp auf eine Homebrew-App-Karte oder das Info-Icon öffnet eine vollständige Info-Ansicht mit Icon, Entwickler, Quelle, Kategorie, Version, Größe, Beschreibung, Zielpfad, Kurz-Erklärung bei bekannten Apps sowie Direkt-Aktionen (*Auf Wii starten*, *Installieren*, *Projektseite öffnen*).
- **Smart-Link-Detektor & Quell-Presets im Homebrew-Tab:**
  - Automatische Erkennung beim Hinzufügen eigener HTTPS-Repos: JSON/OSC/`libget`, GitHub-Repos/Releases/Suche, GitLab/Codeberg/Gitea, MediaWiki-Wikis (z. B. **WiiBrew**) sowie direkte `.zip`/`.dol`/`.elf`-Links – mit klaren Meldungen statt Parserfehlern bei regulären HTML-Webseiten.
  - Optionale Presets (**WiiBrew**, **GitHub Wii-Homebrew-Suche**, optional **ForTheUsers Wii U** standardmäßig aus).
  - Neuer Einstellungsbereich *„Homebrew-Quellen & Browser“* im Tools-Tab zum separaten Ein- und Ausschalten jeder einzelnen Quelle.
- **Integrierter 7-Modul-Echtzeit-Selbsttest:**
  - Über Tools- und Logs-Tab startbare Live-Diagnose für Einstellungen, Datei-Analyse & Konvertierung, Archiv-/N64-Engine, Homebrew-API, Update-Checker, Hintergrundmusik und SAF-Speicherplatz mit ehrlichen Statusmeldungen (`PASS`, `WARN`, `SKIP`, `FAIL`).
- **Automatische Versionierung, dynamischer In-App-Updater & APK-Bereinigung:**
  - Fortlaufende GitHub-Actions-Versionierung (`v1.0.<run_number>`, `WiiManagerMobile-v1.0.<run_number>.apk`).
  - Dynamischer Update-Checker & In-App-Downloader über die GitHub-Releases-API ohne fest einkodierte Dateinamen.
  - Automatische Bereinigung alter/installierter Update-APKs aus dem App-Cache beim App-Start.

### Verbessert
- **Aufgeräumtes Homebrew-Tab-Layout:** **`FTP`** und **`Cloud / NAS`** wurden aus der horizontalen Quellen-Scroll-Leiste gelöst und als symmetrische 2-Spalten-Zeile direkt unterhalb der Quellen und über der Suchleiste platziert.
- **Vollständige 6-Sprachen-Lokalisierung:** Alle neuen Dialoge, Statusmeldungen, Upload-Optionen und Fehlermeldungen wurden durchgängig in **EN, DE, ES, FR, IT und PT** übersetzt.
- **Konsistentes Wii-Black / Wii-White Design:** Alle neuen Sheets und Dialoge nutzen durchgehend die bestehende Theme-Farbpalette mit Wii-Cyan (`#00B4FF`) als Akzentfarbe.
- **Logs & Transparenz:** Alle FTP-, Cloud-, NAS-, Upload-, Download- und Selbsttest-Vorgänge werden sauber und ohne Passwörter im Logs-Tab protokolliert.

### Behoben
- Keine 404-Fehler mehr bei In-App-Updates durch vollständige Entfernung fester APK-Dateinamen zugunsten dynamischer GitHub-Release-Asset-Erkennung und numerischer Versionsvergleiche (z. B. `v1.0.10` > `v1.0.9`).
- Keine kryptischen JSON-Fehlermeldungen mehr beim Hinzufügen normaler Webseiten-Links als eigenes Homebrew-Repo.
- Zuverlässiges Aufräumen temporärer Download- und Save-ZIP-Dateien sowie geschlossener Netzwerk-/Dateistreams in `finally`-Blöcken bei Erfolg, Abbruch oder Fehlern.
