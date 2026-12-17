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
| `/antixray status`   | Modus und Anzahl maskierter Blöcke          |
| `/antixray reload`   | Konfiguration neu laden                     |
| `antixray.admin`     | Darf `/antixray` benutzen (Standard: OP)    |
| `antixray.bypass`    | Sieht alle Erze                             |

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
