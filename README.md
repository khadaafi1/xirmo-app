# Xirmo Auto

App Android ah oo:
1. Akhriya SMS-ka marka macmiil lacag soo diro
2. Macmiil firfircoon oo lambarkiisa lacagta la diiwaan geliyay: xirmadiisa ugu horreysa ee shaqaynaysa ayaa si automatic ah loogu diraa number-ka datada (USSD + PIN)
3. Macmiil aan diiwaan gashnayn ama aan firfircoonayn, xirmo aan la heli karin, ama diris aan la hubin waxay galaan **waiting list**, dealer-ka ayaana go'aan ka gaara

## 0. Portal-ka (marka hore)
Rakib portal-ka adigoo raacaya `XirmoPortal/README.md`, kadib link-ga `/exec` ku dheji
`app/src/main/java/so/xirmo/auto/Config.kt` (`PORTAL_URL`). App-ku login ayuu u baahan yahay.

## v3.5: GUI cusub
- Material Design 3 (material 1.14.0), Android 15 edge-to-edge, splash screen, icon cusub (adaptive iyo themed), badhamo pill ah, kaarar 24dp ah.
- Salaan ("Subax wanaagsan"), pull-to-refresh (hoos u jiid), badhan sabaynaya "Dir xirmo", dark mode, predictive back.
- Build: AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9, compileSdk/targetSdk 35. Android Studio Ladybug ama ka dambe.

## 1. Dhis app-ka
1. Ku rakib **Android Studio** (bilaash ah) kombiyuutarkaaga
2. Furo galkan `XirmoAuto` (File, Open)
3. Sug inta Gradle uu dhammaynayo (internet ayuu u baahan yahay marka ugu horeysa)
4. Taleefanka ku xir USB (Developer options, USB debugging), kadib riix ▶ Run.
   Ama Build, Build APK(s), kadib `app-debug.apk` u dir taleefanka oo rakib.

## 2. Diyaarinta taleefanka (dealer)
1. Fur app-ka, riix **Sii ogolaanshaha** (SMS, Call, Phone, Notifications)
2. **Android 13 iyo ka dambe:** Settings, Apps, Xirmo Auto, ⋮ (sare midig), **Allow restricted settings**.
   Tan la'aanteed Accessibility-ga lama shidi karo, sababtoo ah app-ka Play Store lagama soo dejin.
3. Riix **Shid Accessibility**, dooro Xirmo Auto, shid
4. Riix **Battery: ha joojin app-ka**
5. Samsung/Xiaomi/Tecno: sidoo kale app-ka u ogolow **Autostart**, Battery-gana ka dhig "Unrestricted"

## 3. Settings
- **PIN-ka** mobile money
- **Short code-ka operator-ka** ee SMS-ka lacagta soo dira (tusaale `192`). Ka eeg SMS-ka lacagta: cidda soo dirtay.
- **Tijaabi SMS (Settings):** ku dheji SMS dhab ah oo lacag la helay, hubi in lacagta, number-ka iyo transaction-ka si sax ah loo helay.
  Haddii aysan sax ahayn, beddel regex-yada (ama ii soo dir tusaale SMS ah, waan kuu qorayaa).

## 4. Xirmooyinka
Xirmo kasta waxay leedahay:
| Goob | Tusaale | Macnaha |
|---|---|---|
| Lacagta | `5` | Qiimaha xirmada; xirmada macmiilka waxaa lagu doortaa kala horraynta diiwaankiisa |
| USSD code | `*707#` | Code-ka la garaacayo |
| Jawaabaha | `2\|1\|{phone}\|{pin}` | Popup kasta oo meel wax lagu qoro leh, jawaabta xigta ayaa la gelinayaa |

`{phone}` = number-ka macmiilka, `{pin}` = PIN-kaaga, `{amount}` = lacagta.
Haddii operator-ku ogol yahay, code-ka oo dhan hal mar ayaad qori kartaa: `*707*{phone}*1#`, jawaabahana `{pin}`.

Nambarada Soomaaliya ku geli 9 digit, qaabka `71XXXXXXX`. Qaababka `+252` iyo eberka hore si toos ah ayaa loo hagaajiyaa; nambar 7 ama 8 digit ah lama diri karo.

**Tijaabi xirmo kasta** adigoo isticmaalaya "Dir xirmo gacanta" (Dashboard), number-kaagana u dir, ka hor intaadan shidin automatic-ga.

## 5. Sida ay u shaqeyso
- Hal USSD hal mar (saf). Mid kasta waxaa la sugaa ilaa 90 ilbiriqsi.
- Jawaabta ugu dambeysa haddii ay ku jiraan **erayada guusha** (Settings), waxaa lagu calaamadiyaa ✅.
  Haddii kale waiting list ayay gashaa, waxna automatic dib looguma diro, si aan labo jeer loo dirin.
  Akhri jawaabta, kadib go'aan ka gaar.
- Edit bundle → Delivery confirmation: dooro nooca dirista taleefankan (Existing rules, Data bundle, Airtime sale ama MyCash transfer). Noocyada cusub waxay aqbalaan oo keliya qaababka la xaqiijiyay ee MyCash transfer ama airtime sale, oo ay number-ka iyo lacagtu la mid yihiin dirista; data bundle weli si automatic ah looma xaqiijiyo. Haddii USSD-ga, jawaabaha ama operator-ku is beddelo, nooca dib u hubi. Dejintu waa telefoon iyo shirkad gaar; taleefan cusub dib ugu deji. SMS xaqiijin wuxuu u baahan yahay sender sax ah oo sidoo kale ku jira trusted SMS senders, wuxuuna shaqeeyaa inta diristu socoto oo keliya; diris hore loo tijaabiyay ama mid u eg oo dhowaan dhacday SMS si automatic ah looma xaqiijiyo. Jawaab aan la aqoon Waiting ayay ku jirtaa; hubi ka hor intaadan dib u dirin.
- Transaction ID kasta hal mar ayaa la isticmaalaa. SMS-ka hal mar ka badan yimaada xirmo labaad ma keenayo.
- SMS ka yimid cid aan ahayn short code-ka operator-ka waa la iska dhaafaa.
- Haddii portal-ku diido fadhiga taleefanka (`auth`), diristu way joogsataa ilaa login cusub; lacagaha, xirmooyinka, macaamiisha iyo PIN-ku taleefanka ayay ku sii jiraan.
- Login iyo sync ma isticmaalaan portal-kii hore haddii kan cusub la waayo. Hal account oo laba taleefan lagu galo wuxuu ka saarayaa taleefankii kale; taleefan kasta account u gaar ah ha yeesho.
- Dirista xirmada waxaa lagu xakameeyaa wakhtiga portal-ka iyo elapsedRealtime, ma aha saacadda taleefanka. Reboot ama wakhti server oo aan la xaqiijin kadib, sync ayaa loo baahan yahay ka hor diris cusub. Marka kiradu dhacdo, shaqooyinka safka ku jira waxay galaan Waiting; si automatic ah dib looma diro marka kirada la bixiyo. Portal v10.4.5 ayaa loo baahan yahay warbixinta `notSent`. Shaqo hore u bilowday waxaa la siiyaa fursad ay ku dhammaato.
- Rent reminders appear up to 7, 3 and 1 day before expiry and when rent expires. Android notifications and the Rent reminders channel must be enabled. The app retries a blocked notification while its sync loop runs; Android may delay or stop background work, so notification delivery at the exact expiry time is not guaranteed.
- Pay Rent uses the portal's configured routes and a PIN entered on the phone. Only the verified MyCash transfer reply format is recognized automatically; other or interrupted replies require owner review. The portal decides whether a claim opens the company. Portal v10.4.8 can receive uncertain attempts, including legacy attempts with unknown route and amount, and deliver an owner decision. Not paid permits a new attempt unless a claim is pending. Paid keeps Pay Rent disabled on this phone until the owner records and links the correct Billing payment, the phone receives and acknowledges its matching recorded signal, and the portal reports no pending claim. No payment or claim is retried automatically.
- Haddii lacagtu ka yar tahay qiimaha xirmada macmiilka (oo ay ku jirto qiime gaar ah), waxay tagtaa Waiting list; dirista gacanta waxay u baahan tahay xaqiijin.
- Kala hormari xirmooyinka macmiilka adigoo isticmaalaya fallaadhaha Edit customer. Waiting list-ka waxaa laga shaandheyn karaa diris fashilantay ama aan la xaqiijin.
- Settings → Receipt contact ku qor lambarka ama xiriirka dukaanka; waxaa lagu kaydiyaa telefoonkan, shirkadda iyo account-ka hadda jira. Rasiidka wuxuu isticmaalaa magaca shirkadda ee portal-ka.
- Phone health wuxuu ogeysiiyaa USSD access oo dansan, SIM maqan, portal sync oo muddo joogsaday iyo haraag hoose; ogeysiisyada Android waa inay shidan yihiin.
- History-ga waxaa laga raadin karaa number, transaction reference iyo taariikh; natiijooyinka waa 300-kii ugu dambeeyay ee shaandhada ku jira. Warbixinta habeenkii waxay tirisaa dirisyada fashilmay ama aan la xaqiijin ee weli waiting ku jira oo maanta la cusboonaysiiyay.
- Settings → Receipt contact iyo logo waxay ku kaydsan yihiin account-ka iyo shirkadda hadda jirta ee taleefankan. Rasiidku wuxuu adeegsadaa magaca iyo midabka shirkadda ee portal-ka.
- Edit customer: geli taariikhda uu dhacayo, oggolaanshaha macmiilkana shid si SMS loogu diro number-kiisa lacagta ee koowaad. SMS-ku wuxuu u baahan yahay SEND_SMS, default SMS SIM, receipt contact iyo notification; kharash ayaa dhici kara. Android wuxuu isku dayaa ka dib 17:00 waqtiga Muqdisho, maalinta ka horreysa; waqtigu sax ma aha, haddii taleefanku maqnaadona maalintaas waa la seegayaa. `SENT` waxay ka dhigan tahay in taleefanku aqbalay dirista, ma aha in la xaqiijiyay gaarsiinta. Diris fashilantay ama aan la xaqiijin si automatic ah dib looguma diro; la xiriir macmiilka gacanta. Diiwaankani waa taleefan kasta gaar, markaa dhowr taleefan oo isla macmiilka loo shido waxay diri karaan SMS-yo badan.
- For a bundle transaction marked sent, History → transaction → More actions → Prepare customer SMS lets the shop choose a number and confirm customer consent before opening an SMS draft. Check that the transaction belongs to the displayed company. The shop must send the draft itself; charges may apply, and the app does not track delivery or prevent duplicate messages. The message says the order is marked sent, not that an operator independently verified delivery.
- Settings → Change phone / uninstall shows pending sends, reports and other changes and offers Sync now. Android can uninstall without notifying the app, so open this check before uninstalling. Queued work and unacknowledged or other-company reports stay on the original phone; investigate any review warning before changing phones. On the new phone, log in and sync from the portal. PINs, local delivery confirmation types, receipt branding and reminder settings are phone-only and must be configured again. Customer CSV import/export remains in the portal.
- Phone-move counts cover the listed local transaction updates, reports and other pending changes, not a complete reconciliation of every portal record. Local duplicate checks do not prevent another phone from sending the same payment. Cross-phone protection requires a portal-side atomic claim protocol; until then coordinate sending phones with the owner.
- Existing transaction sync state is migrated from the last successful timestamp when upgrading. Versions created after the upgrade are tracked individually; the app cannot reconstruct older records missed by the previous timestamp-based sync. Check the portal against the old phone before retiring it.
- Wallet Protocol v1 weli **waa dansan yahay** (`WalletProtocol.ENABLED = false`), app-kuna ma shaaciyo `wallet-v1`. Deposit, tenant-scoped outboxes, renewal USSD, shop resolutions, 9-daqiiqo xadka app-ka iyo jawaabta USSD ee soo daahda waa la diyaariyay. SMS xaqiijin soo daahda si ammaan ah weli looma xiriiriyo dalab gaar ah; lama isticmaali karo in wallet si automatic ah looga jaro. Ha hawlgelin ilaa habka SMS-ka la caddeeyo iyo tijaabooyinka portal-ka iyo taleefannada dhabta ahi dhammaadaan, gaar ahaan manual retry iyo app-ka oo hakada. Haraaga wallet-ka portal-ka ayaa laga maamulaa; PIN-ku taleefanka ayuu ku jiraa.
- Wallet v9.7 preparation: conflicting sends return `BUSY`; trusted same-SIM messages are kept locally as **unverified** evidence for review, never uploaded or used to confirm a renewal. This is not yet a complete seven-day evidence guarantee: messages received without the original active company session or deduplicated by the existing inbox may be missed, and retention uses the device clock. Resolve these limitations and verify real-phone behavior before enabling wallet.

## 6. Talooyin
- Taleefan gaar ah u isticmaal: korontada ku xiran, **shaashad lock la'aan** (ama screen timeout dheer).
  USSD popup-ku taleefannada qaarkood kama muuqdo marka shaashaddu xiran tahay.
- Ha gelin taleefankan apps kale oo isticmaala Accessibility.
- Haddii operator-ku beddelo menu-ga USSD-ga, kaliya **Jawaabaha** xirmada ayaad beddeleysaa. Code looma baahna.
