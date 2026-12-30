<p align="center"><img src="bilder/symbol.png" width="128" alt="Symbol der App: TtC in Pixelschrift"></p>

<h1 align="center">Talk to Claudia</h1>

<p align="center">Mit der Claude-App reden, ohne das Handy anzufassen: im Auto über Android Auto oder einfach per „Hey Claudia“.</p>

<p align="center">
  <img src="bilder/start.png" width="300" alt="Startseite der App: „Ich höre zu“, darunter der Knopf „Mit Claudia sprechen“ und die Schalter der Spracherkennung">
  &nbsp;
  <img src="bilder/einrichtung.png" width="300" alt="Bereiche „Im Auto“ und „Einrichtung“ mit Haken bei Claude-App und Helfer">
</p>

Talk to Claudia startet den Sprachmodus der Claude-App auf deinem Handy und beendet ihn wieder. Es läuft über dein
eigenes Claude-Konto. Du brauchst kein Root und keinen API-Schlüssel, und die App selbst hat keinen Internetzugriff.

> **Früher Stand.** Getestet auf einem Xiaomi-Handy (HyperOS, Android 17) und mit dem Android-Auto-Simulator, noch nicht
> in einem echten Auto. Ein Update von Claude oder Android Auto kann etwas kaputt machen. Richte alles im Stand ein und
> probiere es dort aus.

## Was sie kann

- **Kachel in Android Auto:** neuen Chat starten oder im zuletzt offenen weitersprechen.
- **„Hey Claudia“:** startet das Gespräch per Stimme, auf Wunsch auch ohne Auto.
- **„Tschüss Claudia“:** beendet es wieder. „Claudia, stopp“ und „Gespräch beenden“ gehen auch.
- **Musik:** Pause beendet Claude und bringt deine Musik zurück.
- **Unterbrechungen:** Hält Claude an, zum Beispiel wegen einer Navi-Ansage, tippt die App für dich auf „Zum Fortsetzen
  tippen“.
- **Entsperren:** Ist das Handy im Auto gesperrt, kann die App deine PIN eintippen und danach wieder sperren.

„Hey Claudia“ und das Eintippen der PIN sind aus, bis du sie einschaltest.

## Einrichten

Du brauchst Android 10 oder neuer, einen 64-Bit-ARM-Prozessor (haben fast alle aktuellen Handys), die Claude-App und
fürs Auto Android Auto. Claude darf auf Deutsch oder Englisch eingestellt sein.

1. Die neueste APK unter [Releases](https://github.com/vCeeeee/talk-to-claudia/releases/latest) auf das Handy laden und
   öffnen. Fragt Android nach, die Installation aus dieser Quelle erlauben. Du kannst die App auch
   [selbst bauen](#selbst-bauen).
2. **Talk to Claudia** öffnen und den **Helfer** einschalten. Ist er ausgegraut: App-Info öffnen, auf die drei Punkte
   tippen und **Eingeschränkte Einstellungen zulassen** wählen.
3. Fürs Auto: In den Einstellungen von Android Auto 10-mal auf **Version und Berechtigungen** tippen. Danach in den
   **Entwicklereinstellungen** die **Unbekannten Quellen** einschalten.
4. Handy neu mit dem Auto verbinden. Die Kachel liegt bei deinen anderen Apps.

## Datenschutz und Sicherheit

- **Helfer:** Die App bedient Claude über Androids Bedienungshilfen. Das ist ein mächtiger Zugriff. Sie liest damit nur
  den Bildschirm der Claude-App und, wenn du das Entsperren nutzt, die Zifferntasten des Sperrbildschirms.
- **Mikrofon:** „Hey Claudia“ wird auf dem Handy selbst erkannt. Der Ton bleibt höchstens drei Sekunden im
  Arbeitsspeicher und wird nie gespeichert. Solange die App zuhört, zeigt Android den grünen Punkt.
- **PIN:** Sie liegt verschlüsselt auf dem Handy, mit einem Schlüssel aus Androids Schlüsselspeicher. Eingetippt wird sie
  nur, solange Android Auto läuft. Wurde sie einmal nicht angenommen, versucht die App es nicht wieder.

> **Wichtig beim Entsperren:** Mit dieser Funktion kommt jeder ins Handy, der dein Handy und dein Auto hat. Wählst du
> „Ohne Bluetooth“, reicht sogar ein beliebiges Gerät mit Android Auto. „Hey Claudia“ erkennt den Satz, nicht deine
> Stimme.

„Hey Claudia“ ohne Auto hört den ganzen Tag zu und kostet deshalb Akku. Du kannst es auf Android Auto beschränken.

## Selbst bauen

Du brauchst JDK 17 oder neuer, das Android-SDK (`ANDROID_HOME` gesetzt) und einmalig Python 3 für das Sprachmodell.

**1. Sprachmodell holen.** Es ist für „Hey Claudia“ nötig und liegt wegen seiner Größe nicht im Projekt. Lade
[vosk-model-small-de-0.15](https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip) herunter, entpacke es in den
Projektordner und kürze es auf 26 MB:

    pip install numpy==2.6.0 wordfreq==3.1.1
    python tools/shrink-model/kuerzen.py vosk-model-small-de-0.15 app/src/main/assets/model-de 3000

**2. Bauen und installieren.** Unter Windows `gradlew.bat` statt `./gradlew`:

| Befehl | Was er macht |
|---|---|
| `./gradlew installDebug` | baut und installiert auf dem angesteckten Handy |
| `./gradlew assembleRelease` | baut die kleine Fassung nach `app/build/outputs/apk/release` |
| `./gradlew build` | baut alles und lässt die Tests laufen |

**3. Eigener Schlüssel.** Liegt eine `signing.p12` (Alias `cartalk`) im Projektordner, wird die App damit signiert, das
Passwort kommt aus `SIGNING_PASSWORD`. Ohne sie bleibt die Release-Fassung unsigniert und lässt sich nicht installieren.
Heb den Schlüssel gut auf: Android nimmt Updates nur mit demselben Schlüssel an.
Deshalb lässt sich eine selbst gebaute Fassung auch nicht über die heruntergeladene installieren.

### Ohne Auto ausprobieren

Installiere im SDK-Manager den **Android Auto Desktop Head Unit Emulator**. Öffne auf dem Handy die
Entwicklereinstellungen von Android Auto, tippe auf die drei Punkte und dann auf **Head-Unit-Server starten**. Danach am
Computer:

    adb forward tcp:5277 tcp:5277
    $ANDROID_HOME/extras/google/auto/desktop-head-unit

Das Protokoll der App zeigt `adb logcat -s TalkToClaude`. Gesprächsinhalte stehen dort nie drin.

### Aufbau

Alle Entscheidungen fallen in `core/`, ganz ohne Android. Deshalb spielen die Tests komplette Gespräche an einem
nachgebauten Handy durch. Der Rest verbindet diese Logik mit Handy und Auto. Die Farben stehen in `colors.xml`.

## Herkunft und Lizenz

Talk to Claudia baut auf [talk-to-claude](https://github.com/joshunrau/talk-to-claude) von Joshua Unrau auf (MIT-Lizenz).
Von dort stammen die Kachel und die Steuerung der Claude-App. Neu dazugekommen sind die deutsche Fassung, „Hey Claudia“
und „Tschüss Claudia“, das Entsperren, der Betrieb ohne Auto, die neue Ansicht und die Anpassungen an HyperOS.

Lizenz: [MIT](LICENSE). Die Spracherkennung kommt von [Vosk](https://alphacephei.com/vosk/) (Apache 2.0).

Inoffizielles Projekt, ohne Verbindung zu Anthropic oder Google.
