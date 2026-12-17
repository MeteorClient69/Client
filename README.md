# AntiXray für Spigot 26.3 + Lizenz-Panel

Dieses Projekt besteht aus zwei Teilen:

| Teil | Ordner | Was es ist |
|------|--------|------------|
| **Plugin** | `plugin/` | Anti-X-Ray für Spigot **26.3** (Minecraft 26.3) |
| **Lizenz-Server** | `license-server/` | Web-Panel: Keys erstellen, aktive Server live sehen, sofort sperren |

![Panel](docs/panel-server.png)

---

## 1. Lizenz-Server auf Render starten

### a) Datensicherung vorbereiten (einmalig, 2 Minuten)

Im Gratis-Tarif löscht Render bei jedem Neustart alle Dateien. Damit deine Keys
nicht verloren gehen, sichert der Server sie in einem privaten GitHub Gist.

1. Auf https://gist.github.com ein **Secret Gist** anlegen:
   * Dateiname: `antixray-license-data.json`
   * Inhalt: `{}`
2. Die ID aus der Adresse kopieren: `https://gist.github.com/DEINNAME/`**`a1b2c3...`**
3. Auf https://github.com/settings/tokens/new einen **classic** Token erstellen,
   nur mit dem Haken bei **`gist`**. Ablaufdatum: „No expiration“ oder lang.

### b) Auf Render deployen

1. Dieses Repository muss auf GitHub liegen.
2. Auf https://dashboard.render.com: **New → Blueprint** → dieses Repository wählen.
   Render liest `render.yaml` und legt den Dienst `antixray-license` an.
3. Wenn Render fragt, `GIST_ID` und `GITHUB_TOKEN` aus Schritt a) eintragen.
4. Warten, bis der Deploy fertig ist (beim ersten Mal ein paar Minuten).
5. Das **Admin-Passwort** findest du unter: Dienst → **Environment** → `ADMIN_PASSWORD`.
6. Die Adresse `https://antixray-license-xxxx.onrender.com` öffnen und anmelden.

> Gratis-Tarif: Render legt den Dienst nach 15 Minuten ohne Anfragen schlafen.
> Solange ein Minecraft-Server mit dem Plugin läuft, bleibt er wach, weil sich das
> Plugin alle 30 Sekunden meldet. Das erste Öffnen nach einer Pause dauert ca. 1 Minute.

### Ohne Render (eigener Server)

```bash
./gradlew :license-server:jar
ADMIN_PASSWORD=meinpasswort java -jar license-server/build/libs/AntiXray-LicenseServer-1.0.0.jar
```

Oder mit Docker: `docker build -t antixray-license . && docker run -p 8080:8080 -e ADMIN_PASSWORD=... -v antixray:/data antixray-license`

---

## 2. Das Panel

* **Globaler Schalter** oben: AntiXray auf **allen** Servern aus- oder einschalten.
* **Server**: alle Minecraft-Server, die sich melden, live mit IP, Spielern, Version und
  Lizenzstatus. **Sperren** sperrt genau diesen einen Server.
* **Keys**: Key erstellen (Name, max. Anzahl Server, Laufzeit), **deaktivieren**, löschen.
  **JAR** lädt eine fertige Plugin-Datei herunter, in der die Panel-Adresse und der Key schon
  eingebaut sind. Der Kunde legt sie nur noch in `plugins/`.
* **Verlauf**: was wann passiert ist (neue Server, Sperren, Statuswechsel).
* **Einstellungen**: öffentliche Adresse und Prüf-Intervall.

Eine Sperre wirkt spätestens nach dem Prüf-Intervall (Standard 30 Sekunden).

| Status im Panel | Bedeutung |
|---|---|
| gültig | läuft |
| Key unbekannt | Key existiert nicht (oder wurde gelöscht) |
| Key deaktiviert | du hast den Key deaktiviert |
| abgelaufen | Laufzeit vorbei |
| gesperrt | du hast diesen Server gesperrt |
| Server-Limit | mehr Server als erlaubt nutzen den Key |
| global aus | globaler Schalter ist aus |

Ist der Lizenz-Server nicht erreichbar, läuft ein bereits freigeschaltetes Plugin bis zu
6 Stunden weiter. Ein Server ohne erfolgreiche Prüfung bleibt inaktiv.

---

## 3. Das Plugin

Erze, die rundum von festen Blöcken umgeben sind, sieht der Spieler als Stein, Deepslate
oder Netherrack. X-Ray-Mods und X-Ray-Texturepacks finden nichts. Erze in Höhlen bleiben
sichtbar. Kommt der Spieler auf 3 Blöcke heran oder wird daneben etwas abgebaut, gesprengt
oder verschoben, wird das echte Erz gezeigt. Die Welt auf dem Server wird nicht verändert.

**Installation:** Die JAR aus dem Panel (Knopf **JAR**) in `plugins/` legen und den Server starten.
[ProtocolLib](https://github.com/dmulloy2/ProtocolLib) ist optional und macht das Verstecken
genauer. Passt ProtocolLib nicht zur Minecraft-Version, wechselt das Plugin automatisch in den
reinen Spigot-Modus.

| Befehl / Recht | Bedeutung |
|---|---|
| `/antixray status` | aktiv/inaktiv, Lizenzstatus, Modus |
| `/antixray on` / `off` | lokal ein-/ausschalten |
| `/antixray key <key>` | Key setzen und sofort prüfen |
| `/antixray reload` | Konfiguration neu laden |
| `antixray.admin` | darf `/antixray` (Standard: OP) |
| `antixray.bypass` | sieht alle Erze |

---

## Bauen

```bash
./gradlew build
```

* Plugin: `plugin/build/libs/AntiXray-1.0.0.jar` (ohne eingebaute Adresse, Key-System aus)
* Lizenz-Server: `license-server/build/libs/AntiXray-LicenseServer-1.0.0.jar` (enthält das Plugin)

Andere Spigot-Version: `./gradlew build -PspigotApiVersion=26.4-R0.1-SNAPSHOT`

## Grenzen

* Die Tarnung kommt direkt nach den echten Chunk-Daten. Wer rohe Netzwerkpakete mitschneidet,
  könnte die Erze kurz sehen. Gegen normale X-Ray-Mods und Texturepacks hilft das Plugin.
* Java-Plugins lassen sich dekompilieren. Wer sich Mühe gibt, kann die Lizenzprüfung entfernen.
  Das Key-System hält normale Nutzer ab, ist aber kein unknackbarer Schutz.
* Folia wird nicht unterstützt.
