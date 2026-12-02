# GitHub Actions: paket za Play potpisan iz tajni

## Što je gotovo
- Workflow `.github/workflows/build.yml` sada uz APK gradi i **paket za Play (`.aab`)**, ali samo ako postoje tajne
  s ključem za učitavanje (nikad za pull requestove). Bez tajni radi kao prije: samo APK, potpisan zajedničkim
  javnim ključem.
- Gradle odbija `bundleRelease` bez ključa za učitavanje, pa se paket za Play ne može slučajno izgraditi s
  javnim ključem.
- **Nije** napravljen prijenos u Play: paket i dalje učitavaš ručno u Play Console.

## Što moraš napraviti jednom: četiri tajne
GitHub → repozitorij → **Settings → Secrets and variables → Actions → New repository secret**. Nazivi moraju biti
točno ovakvi:

| Naziv | Vrijednost |
|---|---|
| `UPLOAD_KEYSTORE_BASE64` | cijeli sadržaj datoteke `upload-keystore.jks.base64.txt` (jedan redak, 3448 znakova, bez razmaka i novih redaka) |
| `UPLOAD_KEYSTORE_PASSWORD` | "Store password" iz `upload-key-INFO.txt` |
| `UPLOAD_KEY_PASSWORD` | "Key password" iz iste datoteke (ista vrijednost) |
| `UPLOAD_KEY_ALIAS` | `upload` |

## Pokretanje i provjera
1. **Actions → Build APK → Run workflow** (ili običan push).
2. Na kraju dobiješ artefakt **`AndroidRemote-play-bundle`** (paket `.aab`, čuva se 30 dana).
3. U sažetku izvršavanja (Summary) piše "Play bundle signed with" i otisak. Mora biti:
   `SHA256: C0:99:0C:04:A9:2A:65:0D:40:CB:7B:C5:BD:23:54:28:08:77:26:A0:75:F5:7C:52:C5:8C:F7:A4:E6:FB:75:EC`
   Ako se razlikuje, ne učitavaj paket.
4. Preuzmi `.aab` i učitaj ga u Play Console (korak 3 u `KORACI.md`).

## Provjera ključa (prije gradnje)
Prije gradnje workflow ima korak **Check the Play upload key**. Za nekoliko sekundi provjeri tajne i, ako nešto nije u redu,
ispiše razlog na hrvatskom (crvena poruka u koraku) umjesto da Gradle padne dvije minute kasnije. Ne ispisuje nijednu
vrijednost tajne.

| Poruka u koraku | Što napraviti |
|---|---|
| Tajna ... je prazna ili ne postoji | napravi tu tajnu (točan naziv) |
| Tajna ... ima razmak ili novi redak na početku ili kraju | unesi je ponovno, samo vrijednost, bez razmaka i novog retka |
| UPLOAD_KEYSTORE_PASSWORD i UPLOAD_KEY_PASSWORD moraju biti jednake | obje su ista lozinka; jedna je pogrešno unesena (npr. kopiran je cijeli redak s "(same as the store password...)") |
| UPLOAD_KEYSTORE_PASSWORD ne otvara ključ | lozinka je pogrešna; unesi je ponovno iz retka "Store password" |
| U ključu nema aliasa koji piše u tajni UPLOAD_KEY_ALIAS | alias mora biti `upload` |
| Ključ se ne može pročitati: UPLOAD_KEYSTORE_BASE64 je nepotpuna ili oštećena | zalijepi cijeli sadržaj datoteke `upload-keystore.jks.base64.txt` |
| Žuta upozorenja o znakovima koji nisu slova ni brojke | provjeri da u lozinku nisu ušli oznaka, razmak ili zagrada |

Kad je sve u redu, korak ispiše "Ključ za učitavanje je ispravan" i otisak ključa.

## Napomene
- **`versionCode`** moraš povisiti ručno (u `app/build.gradle.kts`) prije svakog novog učitavanja. Nije automatizirano.
- **Datoteka s base64 ključem** jednako je osjetljiva kao sam ključ: nakon unosa tajne obriši je s mobitela i iz
  razgovora. Ključ i lozinke ne stavljaj u repozitorij.
- **Tajne** se u logovima maskiraju, ali ih može ispisati bilo koji workflow koji piše netko s pravom pisanja u
  repozitorij. Ne dodavaj nepouzdane suradnike. Pull requestovi iz tuđih forkova tajne ne dobivaju.
- **APK iz CI-ja** potpisan ključem za učitavanje ne može nadograditi aplikaciju instaliranu iz Playa (Play
  potpisuje drugim ključem) i obrnuto. Za Play koristi samo `.aab`.
