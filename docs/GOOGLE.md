# Inloggen met Google

ServerDeck bewaart je servers, wachtwoorden, apps en instellingen in je eigen Google-account. Op een nieuw apparaat log je in, vul je je sync-wachtwoord in en staat alles terug.

- Alles wordt op je apparaat versleuteld (AES-256-GCM) met je **sync-wachtwoord**. Kwijt = niet te herstellen.
- De app krijgt alleen toegang tot zijn eigen verborgen map (`drive.appdata`), niet tot je andere bestanden.
- Zijn een apparaat en Google allebei gewijzigd, dan vraagt de app welke je wilt houden.

## Eenmalig instellen (± 10 minuten, gratis)

Google eist dat de maker van een app die registreert. Dat kan alleen met jouw Google-account.

1. Ga naar <https://console.cloud.google.com/> en maak een project, bijvoorbeeld `ServerDeck`.
2. Zet de **Google Drive API** aan: <https://console.cloud.google.com/apis/library/drive.googleapis.com>
3. Open **Google Auth Platform**: <https://console.cloud.google.com/auth/overview>. Kies *Get started*, naam `ServerDeck`, doelgroep **External**.
4. Voeg bij **Data access** de scope `https://www.googleapis.com/auth/drive.appdata` toe.
5. Kies bij **Audience** voor **Publish app**. In de testmodus verloopt je aanmelding na 7 dagen.
6. Maak bij **Clients** een client van het type **Android**:
   - Package name: `nl.serverhub.app`
   - SHA-1: `97:85:B9:31:41:CA:3F:AB:DE:F9:24:89:23:19:E2:B0:D0:58:66:5B`
7. Voor de computer-app: maak nog een client van het type **Desktop app**. Plak de client-ID en het secret in ServerDeck bij *Sign in with Google*. Zet ze niet in de repository.

Op de telefoon hoef je niets in te vullen: Google herkent de app aan stap 6.

## Gebruiken

- Telefoon: op het welkomstscherm, of **More → Settings → Google account & backup**.
- Computer: links op het inlogscherm.

Foutmelding *error 10* betekent dat stap 6 ontbreekt of nog niet is doorgevoerd. Dat kan enkele minuten duren.
