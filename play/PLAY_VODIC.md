# Android Remote: vodič za Google Play (privatno testiranje)

Sastavljeno: 30. 11. 2026. Za korištenje u drugim sesijama. **U ovoj datoteci nema lozinki ni ključeva.**
Oznake: ✅ = pročitano izravno na Googleovoj stranici u toj sesiji; ⚠️ = nije potvrđeno u primarnom izvoru.

## 1. Stanje projekta
- Repozitorij: `dolujic80/android_remote`, grana `ccr-06671726-uxqu9w`. Aplikacija: jedan APK za dijeljenje zaslona
  i daljinsko upravljanje (view + dodir + tipkanje), ADB-postavljanje bez PC-a, otključavanje uzorkom.
- Verzija 1.12 (versionCode 13), `targetSdk`/`compileSdk` 36, `minSdk` 26. Od 1.12 su uklonjene tri neželjene dozvole iz biblioteke (`WRITE_EXTERNAL_STORAGE`, `READ_EXTERNAL_STORAGE`, `READ_PHONE_STATE`); ostaje 9 dozvola.
- `applicationId`: `io.github.dolujic80.androidremote` (kod i dalje u paketu `com.androidremote`; prepisuje se s
  `-PappId=...`). **Postaje trajan kad se prvi put učita u Play.**
- Mape: `play/PRIVACY_POLICY.md`, `play/LISTING.md`, `play/DECLARATIONS.md`, `play/KORACI.md`, ovaj vodič.
- Gradnja Play paketa (ključ iz okoline, nikad u repozitoriju):
  `UPLOAD_KEYSTORE_FILE=/putanja/upload-keystore.jks UPLOAD_KEYSTORE_PASSWORD=... UPLOAD_KEY_PASSWORD=... UPLOAD_KEY_ALIAS=upload ./gradlew bundleRelease`
  → `app/build/outputs/bundle/release/app-release.aab`.
- Privatni ključ za učitavanje (`upload-keystore.jks`) i lozinke (`upload-key-INFO.txt`) ima **korisnik** (poslano u
  chatu); u repozitoriju ih nema. Bez njih nova sesija mora tražiti da ih ponovno priloži. Ako se izgube,
  Google može resetirati ključ za učitavanje (Play App Signing).
- Za SDK 36 treba `sdkmanager "platforms;android-36" "build-tools;36.0.0"` (host `dl.google.com` je dopušten).
- Lokalno nije testirano na uređaju: pretvorba u APK, testovi (28) i lint prolaze.

## 2. Je li aplikacija privatna?
Da, ako se koristi samo **Internal testing** i nikad se ne objavi u **Production** ni **Open testing**.
- Nije u pretrazi ni na popisima; instalirati je mogu samo osobe čije Google račune dodaš na popis testera
  (e-mail), a ostali ne. ⚠️ Ograničenje od 100 testera nisam ponovno provjerio.
- Testerima daješ privatni link za pridruživanje; ⚠️ nakon prvog izdanja može proći nekoliko sati dok link proradi,
  a privatna stranica aplikacije može do 48 h imati privremeni naziv i opis.
- Google i Play Protect i dalje vide i skeniraju aplikaciju. Račun je vezan uz tvoj stvarni identitet.
- ✅ Za osobni račun Google na Google Playu prikazuje **pravo ime, državu i e-mail razvojnog programera** (puna
  adresa ako naplaćuješ). ⚠️ Vide li to i testeri na privatnoj stranici, nisam potvrdio.
- Huawei bez Google Playa ne može ovim putem; ostaje ručna instalacija APK-a.

## 3. Trošak
- ✅ **Jednokratna registracijska pristojba 25 USD.** Google može tražiti **službenu osobnu iskaznicu i kreditnu
  karticu na tvoje pravo ime**; ako podaci nisu valjani, pristojba se **ne vraća**.
- U eurima otprilike **21 do 23 €** ⚠️ (tečaj sam pročitao iz više izvora koji se razlikuju, nijedan nije bio dan
  stariji od kolovoza 2026.). Točan iznos vidiš na ekranu plaćanja; banka može dodati proviziju za pretvorbu.
- Aplikacija je besplatna, pa nema drugih troškova za Internal testing.

## 4. Pravila koja treba ispuniti
- ✅ **Internal testing nema uvjeta** ("Requirements to access track: None"); opcionalan je i dostupan prije dovršetka
  postavki aplikacije.
- ✅ Osobni računi otvoreni nakon 13. 11. 2023.: za **Production** treba zatvoreni test s 12 testera 14 dana
  neprekidno. Za Internal testing to ne vrijedi.
- ✅ **Data safety:** aplikacije koje su isključivo na Internal testing kanalu izuzete su od obrasca (obavezan je za zatvoreno, otvoreno i produkcijsko testiranje).
- ✅ **Ciljni API:** od 31. 8. 2026. nove aplikacije i nadogradnje moraju ciljati Android 16 (API 36).
- ✅ **Accessibility API:** aplikacija koja nije alat za osobe s invaliditetom mora imati **izričito objašnjenje i
  pristanak unutar aplikacije** (u normalnoj upotrebi, ne samo u opisu ili politici; zasebno od drugih obavijesti; uz
  potvrdu radnjom), ispuniti izjavu u Play Consoleu i priložiti **video** (objašnjenje, prihvaćanje i odbijanje).
  Autonomne radnje su zabranjene; deterministička automatizacija po pravilima dopuštena je. Ugrađeno: prozor "I agree"
  na prvom pokretanju, a na uređaju koji se kontrolira upravljanje ne radi dok ga vlasnik ne prihvati.
- Usluge u prednjem planu (`mediaProjection`, `dataSync`) treba obrazložiti u izjavama uz video.
- Izbačena je ograničena dozvola `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (gumb otvara popis aplikacija). Uklonjene su i tri dozvole koje je u manifest dodala biblioteka `libadb-android` (nema ciljni API, pa ih spajanje manifesta "podrazumijeva"); aplikacija ih ne koristi.
- Treba **javni URL politike privatnosti** (gist, GitHub Pages ili Google Sites) s tvojim kontakt e-mailom.
- Odgovori za izjave (Accessibility, usluge u prednjem planu, sigurnost podataka) su u `play/DECLARATIONS.md`.
- **Rizik koji ne mogu ukloniti:** funkcije koje aplikacija sama sebi dodjeljuje dozvole preko Wireless debugginga/USB-a,
  pokretanje snimanja zaslona bez dijaloga i unos tuđeg uzorka/PIN-a Google može tumačiti kao zaobilaženje
  pristanka. Internal testing nije javno izdanje, ali nije izuzet: moguće je blokiranje ili suspenzija.
  Plan B: izdanje bez tih funkcija ili izravna instalacija APK-a.

## 5. Koraci u Play Consoleu
1. https://play.google.com/console → registracija **osobnog** računa, plaćanje, provjera identiteta.
2. **Create app**: naziv, jezik, App, Free, izjave o pravilima.
3. **Test and release → Testing → Internal testing → Create new release**; ostavi **Play App Signing**; učitaj
   `app-release.aab`; bilješke izdanja; pregled i objava izdanja.
4. **Testers → Create email list**: Gmail adrese prijavljene u Playu na mobitelima; spremi; kopiraj link za
   pridruživanje; na svakom mobitelu otvori link s tog računa → Become a tester → instaliraj.
5. Kad Console zatraži: politika privatnosti, izjave (Accessibility, usluge u prednjem planu, sigurnost podataka),
   videi.
6. Nadogradnja: povećaj `versionCode`, izgradi isti ključ, učitaj novi paket u isti kanal; testeri ga dobivaju
   automatski.

## 6. Mogu li na svoj račun bilo koju aplikaciju?
Načelno da: račun služi za objavu aplikacija koje ispunjavaju **Developer Program Policy** i za koje imaš prava
(autorska i druga). Ograničenja i obveze:
- ✅ Za neke vrste aplikacija **moraš** imati račun za **organizaciju** (ne osobni): financijski proizvodi i usluge
  (bankarstvo, krediti, trgovanje, kripto novčanici/mjenjačnice), zdravstvene aplikacije, aplikacije s odobrenim
  `VpnService` i državne aplikacije (i one izrađene u ime državnog tijela). Organizacijski račun traži **D-U-N-S
  broj**.
- Odgovaraš za sadržaj, politike privatnosti i izjave svake aplikacije. Kršenje jedne može dovesti do suspenzije
  cijelog računa (⚠️ posljedice po račun nisu bile predmet ove provjere).
- ✅ Ime, država i e-mail razvojnog programera javno su prikazani uz objavljene aplikacije.

## 7. Što ako aplikaciju izrađujem za drugoga?
Tri izvedbe:
1. **Preporučeno: klijent ima vlastiti Play račun**, a ti radiš kao korisnik. ✅ Vlasnik ili administrator računa u
   *Users and permissions* **pozove e-mailom** i dodijeli dozvole za cijeli račun ili samo za jednu aplikaciju. Tvoje
   ime i e-mail tada nisu uz aplikaciju, a vlasništvo je jasno.
2. **Objaviš na svoj račun pa prenesiš klijentu.** ✅ Play ima **prijenos aplikacije na drugi račun** (korisnici,
   statistika, ocjene i opis idu s aplikacijom). Oba računa moraju biti registrirana i aktivna, treba
   transakcijski ID registracijske pristojbe, a novi račun košta 25 USD. Izvješća o zaradi se ne prenose.
3. **Zauvijek na tvom računu.** ⚠️ Nisam našao izričitu zabranu za ručno razvijene aplikacije, ali tada si ti
   javni "razvojni programer", odgovoran za politike i podatke. Ugovorom treba jasno urediti vlasništvo.
   ⚠️ Prijavljeno je pravilo da operator **alata za šablone/čarobnjaka** ne smije slati aplikacije u ime drugih;
   točan tekst nisam uspio pročitati u izvoru. Odnosi se na šablonske alate, ne nužno na ručni razvoj; provjeri u
   Developer Program Policy ako radiš takve aplikacije.
Za financijske, zdravstvene, VPN i državne aplikacije klijent mora imati **organizacijski** račun.
Ovo nije pravni savjet.

## 8. Otvorena pitanja
- Android developer verification (obvezna verifikacija razvojnih programera za instalaciju izvan trgovine): Play
  Console help ima odjeljak o tome; ⚠️ pojedinosti i rokove nisam čitao.
- Hoće li Google prihvatiti Accessibility izjavu za udaljeno upravljanje: ✅ pročitana je cijela stranica politike za
  Accessibility i u njoj se riječ "remote" (daljinsko) uopće ne pojavljuje, pa udaljena podrška nije izričito ni
  dopuštena ni zabranjena. Odluku donosi pregled izjave, a ishod ne mogu predvidjeti.
- Koliko točno traje i što provjerava Internal testing: Google navodi da su izdanja dostupna "unutar nekoliko
  sekundi"; ⚠️ za pojedinosti nadzora treba pogledati Console.

## 9. Izvori (Google Play Console Help)
- Testiranje za nove osobne račune: https://support.google.com/googleplay/android-developer/answer/14151465
- Registracija i pristojba: https://support.google.com/googleplay/android-developer/answer/6112435
- Tražena informacija za račun: https://support.google.com/googleplay/android-developer/answer/13628312
- Vrsta računa: https://support.google.com/googleplay/android-developer/answer/13634885
- Ciljni API: https://support.google.com/googleplay/android-developer/answer/11926878
- Accessibility API: https://support.google.com/googleplay/android-developer/answer/10964491
- Prijenos aplikacije: https://support.google.com/googleplay/android-developer/answer/6230247
- Korisnici i dozvole: https://support.google.com/googleplay/android-developer/answer/9844686
