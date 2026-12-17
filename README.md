# AntiXray (Spigot)

Ein Anti-X-Ray-Plugin für Spigot-Server (1.21.x). Erze, die rundum von festen
Blöcken umgeben sind, werden dem Client als Stein, Deepslate oder Netherrack
angezeigt. X-Ray-Mods und Texturepacks sehen dann keine Erze im Gestein.

## So funktioniert es

* Wird ein Chunk an einen Spieler gesendet, scannt das Plugin ihn asynchron und
  schickt für jedes verdeckte Erz einen gefälschten Block an den Spieler.
* Erze, die an Luft, Wasser, Glas usw. grenzen, bleiben sichtbar. Höhlen sehen
  also normal aus.
* Kommt der Spieler auf `reveal-radius` Blöcke heran, oder wird daneben ein Block
  abgebaut, gesprengt, verschoben usw., wird das echte Erz gezeigt.
* Die Welt auf dem Server wird **nicht** verändert. Es geht nur darum, was der
  Client sieht.

## Installation

1. `AntiXray-1.0.0.jar` in den Ordner `plugins/` legen.
2. Optional, aber empfohlen: [ProtocolLib](https://github.com/dmulloy2/ProtocolLib)
   installieren. Damit erkennt das Plugin genau, wann ein Chunk gesendet wird.
   Ohne ProtocolLib läuft ein reiner Spigot-Modus.
3. Server starten und `plugins/AntiXray/config.yml` anpassen.

## Befehle und Rechte

| Befehl / Recht       | Bedeutung                                   |
|----------------------|---------------------------------------------|
| `/antixray status`   | Aktiv/inaktiv, Lizenzstatus, Modus          |
| `/antixray on`/`off` | Plugin lokal ein- oder ausschalten          |
| `/antixray key <key>`| Lizenz-Key setzen und sofort prüfen         |
| `/antixray reload`   | Konfiguration neu laden, Lizenz neu prüfen  |
| `antixray.admin`     | Darf `/antixray` benutzen (Standard: OP)    |
| `antixray.bypass`    | Sieht alle Erze                             |

## Key-System (Fernsteuerung)

Damit bestimmst du selbst, wo und ob das Plugin läuft:

1. Lege online eine Textdatei an, z.B. als **GitHub Gist**. Vorlage: `keys-example.txt`.
2. Baue das Plugin mit dem **Raw-Link** dieser Datei. Er wird fest in die JAR eingebaut:
   ```bash
   ./gradlew build -PlicenseUrl=https://gist.githubusercontent.com/DEINNAME/ID/raw/keys.txt
   ```
   Wichtig: Nimm den Raw-Link **ohne** Commit-ID darin, sonst werden deine Änderungen nicht gesehen.
3. Einen Key erzeugen:
   ```bash
   ./gradlew genKey
   ```
   Den **Key** gibst du dem Serverbetreiber. Den **Hash** trägst du in die Datei ein.
4. Der Serverbetreiber setzt den Key mit `/antixray key <key>` oder in der `config.yml`.

Was du in der Datei steuern kannst:

* `enabled=false` schaltet das Plugin auf **allen** Servern aus.
* Eine Hash-Zeile löschen oder mit `#` auskommentieren sperrt **diesen einen** Key.

Das Plugin prüft beim Start und dann alle 10 Minuten. Solange es keinen gültigen Key
hat, prüft es jede Minute. Bis zur ersten erfolgreichen Prüfung ist es inaktiv.
Fällt der Key-Server bei einer schon gültigen Lizenz kurz aus, läuft es weiter.
GitHub kann Raw-Dateien ein paar Minuten zwischenspeichern, Änderungen greifen also
nicht immer sofort.

Ohne `-PlicenseUrl` ist das Key-System aus und das Plugin läuft immer.

**Hinweis:** Java-Plugins lassen sich dekompilieren. Wer sich Mühe gibt, kann die
Prüfung entfernen. Das Key-System hält normale Nutzer ab, ist aber kein
unknackbarer Schutz.

## Bauen

```bash
./gradlew build
```

Die JAR liegt danach in `build/libs/`. Eine andere API-Version:
`./gradlew build -PspigotApiVersion=1.21.4-R0.1-SNAPSHOT`.

## Grenzen

* Die Maske wird direkt **nach** dem Chunk-Paket gesendet. Ein Client, der rohe
  Chunk-Pakete mitschneidet, könnte die echten Daten noch kurz sehen. Normale
  X-Ray-Mods und Texturepacks sind trotzdem wirkungslos.
* Im reinen Spigot-Modus (ohne ProtocolLib) wird die Maske mehrfach mit Verzögerung
  gesendet. Das ist weniger exakt als mit ProtocolLib.
* Folia wird nicht unterstützt.
