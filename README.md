# Maps Island

Eigenständiges Android-Plugin für Essentials Island. Orte suchen, auf einer OpenStreetMap-Karte ansehen und den gewählten Ort im Island-Panel anzeigen.

## Bauen und installieren

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Maps Island öffnen, einen Ort suchen und **In Island anzeigen** antippen. In Essentials Maps Island unter **Island → Provider** aktivieren und die Verbindung bestätigen, falls eine Freigabe angefragt wird.

Das App-Icon wird aus `app/src/main/assets/gemini-svg.svg` erzeugt.

## Karten und Namensnennung

Die Kartenkacheln stammen von OpenStreetMap und werden mit Leaflet dargestellt. Die Ortssuche verwendet den öffentlichen Nominatim-Dienst und ist auf höchstens eine Anfrage pro Sekunde begrenzt. Eine Internetverbindung ist erforderlich. Bei einer Wiederverwendung der Karte muss die sichtbare OpenStreetMap-Namensnennung erhalten bleiben.