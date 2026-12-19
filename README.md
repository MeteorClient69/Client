# AntiXray für Spigot 26.3 + Lizenz-Panel

Dieses Projekt besteht aus zwei Teilen:

| Teil | Ordner | Was es ist |
|------|--------|------------|
| **Plugin** | `plugin/` | Anti-X-Ray für Spigot **26.3** (Minecraft 26.3) |
| **Lizenz-Server** | `license-server/` | Web-Panel: Keys erstellen, aktive Server live sehen, sofort sperren |

![Panel](docs/panel-server.png)

---

## 1. Lizenz-Server auf Render starten

### Auf Render deployen

`render.yaml` nutzt den Tarif **Starter** mit einer **1-GB-Persistent-Disk** unter `/data`.
Dort liegen alle Keys. Sie bleiben bei Neustarts und Deploys erhalten, und der Dienst schläft nie ein.
Kosten: Starter-Instanz + Disk, siehe https://render.com/pricing. Der Workspace-Tarif bleibt **Hobby**.

1. Bei Render eine Zahlungsmethode hinterlegen (Workspace bleibt Hobby).
2. **New → Blueprint** → dieses Repository wählen → **Deploy Blueprint**.
3. Das **Admin-Passwort** steht unter: Dienst → **Environment** → `ADMIN_PASSWORD`.
4. Die Adresse `https://antixray-license.onrender.com` (bzw. deine) öffnen und anmelden.

> Gratis statt Starter geht auch: `plan: free` und den `disk`-Block entfernen. Dann gehen die Daten
> bei jedem Neustart verloren, außer du setzt `GIST_ID` und `GITHUB_TOKEN` (Token mit Recht `gist`)
> für eine Sicherung in einem privaten GitHub Gist.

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
* **Spieler** (Knopf bei jedem Key): AntiXray für einzelne Minecraft-Namen abschalten – diese
  Spieler sehen dann alle Erze.
* **Verlauf**: was wann passiert ist (neue Server, Sperren, Statuswechsel).
* **Einstellungen**: öffentliche Adresse und Prüf-Intervall.
* **Schach** (Modul links): Stockfish im Panel. Foto vom Brett machen oder Stellung von Hand setzen,
  dann den Zug anzeigen lassen. Wählbar ist die Stärke: **Bester**, **Sehr gut** (bis 0,3 Bauern schlechter),
  **Gut** (bis 0,8) oder **Solide** (bis 1,6). Für die Foto-Erkennung auf Render die Umgebungsvariable
  `ANTHROPIC_API_KEY` setzen (optional `ANTHROPIC_MODEL`, Standard `claude-sonnet-5-5`).

Sperren wirken **sofort** (etwa 1 Sekunde): Jedes Plugin hält eine Live-Verbindung zum
Lizenz-Server offen und prüft seine Lizenz direkt neu, sobald du im Panel etwas änderst.
Reißt die Verbindung ab, prüft das Plugin trotzdem alle 30 Sekunden.

Meldet ein Server einen unbekannten Key (z.B. nachdem Keys verloren gingen), kannst du ihn
mit **Key übernehmen** direkt wieder anlegen, ohne an den Minecraft-Server zu müssen.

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

## Admin-Panel: Konsole & Spieler

Das Panel kann einen Server auch **fernsteuern**: Konsole, OP geben/entziehen, Kick, Ban und
ein paar Spaß-Effekte. Weil das Plugin als „Anti-Xray + Admin-Panel" ausgeliefert wird, ist das
**standardmäßig an**. Beim Server erscheint dann im Panel der Knopf **Verwalten** mit Spielerliste
und Konsole.

**Transparenz:** Solange `admin-panel.enabled: true` ist, darf der Betreiber des Lizenz-Servers
Konsolen-Befehle auf diesem Server ausführen. Das Plugin weist beim Start **deutlich in der Konsole**
darauf hin. Kommuniziere das deinen Kunden offen – es ist wie ein RCON- oder Pterodactyl-Panel.

Abschalten geht jederzeit in der `plugins/AntiXray/config.yml` des Servers:

```yaml
admin-panel:
  enabled: false                              # auf false = keine Fernsteuerung
  blocked-commands: [stop, restart, reload]   # diese Befehle sperrt der Server selbst
```

> Sicherheitshinweis: Dein Panel hat **ein** Admin-Passwort. Wer es kennt, steuert **alle**
> verbundenen Server. Für ein echtes Mehrkunden-Panel (jeder Kunde sieht nur seine Server)
> braucht es getrennte Logins – das ist noch nicht eingebaut.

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

---

## WinterRanks (Ränge für Chat, Tab und Nametag)

Zweites Plugin im Ordner `winterranks/`, im Panel als Modul **WinterRanks**.

1. Im Panel unter **WinterRanks → Keys & Rechte** einen Key erstellen (Keys fangen mit `WR-` an).
2. Mit **JAR** das Plugin herunterladen: Panel-Adresse und Key sind schon eingebaut.
   Ist WinterRanks schon installiert, reicht ingame (als OP) oder in der Konsole: `rang key <Key>`.
3. Danach kannst du im Panel Ränge (mit Live-Farbvorschau, Hex und Verläufe), Spieler-Ränge
   und Einstellungen bearbeiten. Änderungen wirken sofort auf dem Server.
4. Unter **Keys & Rechte** legst du pro Key fest, **wer ingame `/rang` benutzen darf**
   (Spielernamen und optional alle OPs). Die Konsole darf immer.

Ohne gültigen Key bleibt WinterRanks inaktiv (kein Prefix im Chat, in der Tab und über dem Kopf).
Ist das Panel kurz nicht erreichbar, läuft ein bereits freigeschaltetes Plugin bis zu 6 Stunden weiter.
WinterRanks-Keys und -Server erscheinen nur im Modul WinterRanks, der globale AntiXray-Schalter gilt nicht für WinterRanks.
