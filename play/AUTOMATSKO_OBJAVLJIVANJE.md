# Automatsko slanje na Google Play (Internal testing)

GitHub Actions može sam učitati novi paket na Internal testing i poslati **bilješke izdanja** iz repozitorija.
Prvo izdanje mora ostati ručno (već je učinjeno). Oznake: ✅ = potvrđeno u dokumentaciji akcije
`r0adkll/upload-google-play` (v1.1.5); ⚠️ = nije potvrđeno u primarnom izvoru, provjeri u Consoleu.

## Kako se okida
- **Tag `v*`** (npr. `git tag v1.13 && git push origin v1.13`) ili gumb **Actions → Build APK → Run workflow**.
- **Obični push ne objavljuje.** Play odbija paket čiji je `versionCode` već korišten, pa bi svaki push pao.
- Treba tajne iz `play/CI_TAJNE.md` (ključ za učitavanje) i novu tajnu `PLAY_SERVICE_ACCOUNT_JSON`. Bez nje se korak preskače.

## Prije svakog izdanja
1. Povećaj `versionCode` (i `versionName`) u `app/build.gradle.kts`.
2. Upiši što je novo u `play/whatsnew/whatsnew-en-US` (ime datoteke je `whatsnew-<jezik>`, npr. `whatsnew-hr-HR`).
   ⚠️ Ograničenje je 500 znakova po jeziku (Play); README akcije ga ne navodi. Dodaj samo jezike koje Console nudi.
3. Commit, push, zatim tag.

## Jednokratna priprema (servisni račun)
1. Google Cloud Console: izradi projekt, uključi **Google Play Android Developer API**.
2. **IAM → Service accounts → Create**, bez dodjele uloga ✅ (akcija kaže: ne dodjeljuj dozvole u Cloudu).
3. Na računu: **Keys → Add key → JSON**; preuzmi datoteku.
4. Play Console → **Users and permissions → Invite new users**, upiši e-mail servisnog računa i u **App permissions**
   dodaj aplikaciju ✅. ⚠️ Koje točno dozvole (npr. izdavanje na testne kanale) treba uključiti, akcija ne navodi;
   uključi upravljanje izdanjima za testne kanale. ⚠️ Na novim računima poziv može proraditi tek nakon nekog vremena.
5. GitHub → Settings → Secrets and variables → Actions → **New repository secret**:
   ime `PLAY_SERVICE_ACCOUNT_JSON`, vrijednost = **cijeli sadržaj** JSON datoteke. Nikad je ne stavljaj u repozitorij.

## Ikona
`play/icon-512.png` (512 × 512) učitaj ručno u Console → **Main store listing → App icon**. Izvor je `play/icon.svg`,
isti crtež kao ikona aplikacije. Akcija ne mijenja grafike ni opise trgovine, samo paket i bilješke izdanja ✅.
