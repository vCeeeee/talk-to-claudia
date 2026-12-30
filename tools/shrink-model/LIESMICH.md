# Sprachmodell kuerzen

Nimmt aus `vosk-model-small-de-0.15` (96 MB) nur 3.000 Woerter, das Ergebnis hat 26 MB.

    pip install numpy==2.6.0 wordfreq==3.1.1
    python kuerzen.py <vosk-model-small-de-0.15> <app/src/main/assets/model-de> 3000

Alle Woerter aus `WakeDetector.WORDS` muessen in `pflicht.json` stehen, sonst kennt die Erkennung sie nicht.
Nach jeder Aenderung `MODEL` in `Ears.kt` hochzaehlen.
