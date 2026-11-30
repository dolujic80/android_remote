# Koraci: privatno testiranje preko Google Playa (Internal testing)

Što je gotovo: potpisani paket `app-release.aab`, privatni ključ za učitavanje, tekstovi i izjave u ovoj mapi.
Što radiš ti: račun u Play Consoleu, učitavanje i dodavanje testera. Ništa od ovoga nije javno.

## 1. Račun
1. Otvori https://play.google.com/console i registriraj se kao **osobni** razvojni račun (jednokratno ~25 USD).
2. Slijedi provjeru identiteta koju Google traži.

## 2. Stvori aplikaciju
1. **Create app** → naziv `Android Remote`, jezik, **App**, **Free**.
2. Potvrdi izjave o pravilima. (Za Internal testing ne moraš dovršiti sav "App content" prije prvog učitavanja.)

## 3. Učitaj paket
1. **Test and release → Testing → Internal testing → Create new release**.
2. Ostavi uključeno **Play App Signing** (Google drži pravi ključ; ti ga ne gubiš).
3. Učitaj `app-release.aab`. Ime izdanja i bilješke: "First test version".
4. **Next → Save → Go to publishing overview → Send for review/rollout.**

## 4. Dodaj testere (samo oni mogu instalirati)
1. Internal testing → **Testers** → **Create email list** → upiši Gmail adrese koje su prijavljene u Playu
   na mobitelima (tvoj, roditelja…) → Save.
2. Označi popis na kartici testera i kopiraj **link za pridruživanje** (opt-in URL).
3. Na svakom mobitelu otvori link s tog Google računa → **Become a tester** → **Download on Google Play**.

Roditelji s Huaweijem bez Google Playa ne mogu ovako; za njih ostaje ručna instalacija APK-a.

## 5. Izjave (kad Console zatraži)
Odgovori su pripremljeni u `DECLARATIONS.md`. Treba ti još:
- javni URL politike privatnosti (`PRIVACY_POLICY.md`, upiši svoj e-mail),
- kratki video za Accessibility i za usluge u prednjem planu (upute u `DECLARATIONS.md`).

## 6. Nadogradnje
Povećaj `versionCode` (sada 12), izgradi novi paket istim ključem, učitaj u isti kanal. Testeri dobivaju
nadogradnju automatski, bez Auto Blockera i bez Play Protect upozorenja za "nepoznati izvor".

## Važno
- **Ključ:** `upload-keystore.jks` + `upload-key-INFO.txt` spremi na sigurno mjesto (upravitelj lozinki). Ne
  stavljaj ih u GitHub. Ako ga izgubiš, Google ti može resetirati ključ za učitavanje.
- **Identifikator** aplikacije `io.github.dolujic80.androidremote` postaje **trajan** čim prvi put učitaš paket.
  Ako ga želiš promijeniti, učini to prije toga (`-PappId=...` pri gradnji).
- Ova je aplikacija **druga aplikacija** od one koju sada imaš (drugi identifikator): stara i nova mogu
  istovremeno biti na mobitelu. Postavke se ne prenose; deinstaliraj staru kad prijeđeš na novu.
