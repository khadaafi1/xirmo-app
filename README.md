# Xirmo Auto

App Android ah oo:
1. Akhriya SMS-ka marka macmiil lacag soo diro
2. Haddii lacagtu ku beegan tahay xirmo diiwaan gashan, si automatic ah ugu dira xirmada number-ka macmiilka (USSD + PIN)
3. Haddii lacagtu xirmo ku beegnayn, ama dirista la hubin waayo, **waiting list** ayay gashaa, dealer-ka ayaana go'aan ka gaara (xirmo dooro oo dir, ama celi)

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
| Lacagta | `5` | Marka $5 la soo diro, xirmadan ayaa la dirayaa |
| USSD code | `*707#` | Code-ka la garaacayo |
| Jawaabaha | `2\|1\|{phone}\|{pin}` | Popup kasta oo meel wax lagu qoro leh, jawaabta xigta ayaa la gelinayaa |

`{phone}` = number-ka macmiilka, `{pin}` = PIN-kaaga, `{amount}` = lacagta.
Haddii operator-ku ogol yahay, code-ka oo dhan hal mar ayaad qori kartaa: `*707*{phone}*1#`, jawaabahana `{pin}`.

**Tijaabi xirmo kasta** adigoo isticmaalaya "Dir xirmo gacanta" (Dashboard), number-kaagana u dir, ka hor intaadan shidin automatic-ga.

## 5. Sida ay u shaqeyso
- Hal USSD hal mar (saf). Mid kasta waxaa la sugaa ilaa 90 ilbiriqsi.
- Jawaabta ugu dambeysa haddii ay ku jiraan **erayada guusha** (Settings), waxaa lagu calaamadiyaa ✅.
  Haddii kale waiting list ayay gashaa, waxna automatic dib looguma diro, si aan labo jeer loo dirin.
  Akhri jawaabta, kadib go'aan ka gaar.
- Transaction ID kasta hal mar ayaa la isticmaalaa. SMS-ka hal mar ka badan yimaada xirmo labaad ma keenayo.
- SMS ka yimid cid aan ahayn short code-ka operator-ka waa la iska dhaafaa.

## 6. Talooyin
- Taleefan gaar ah u isticmaal: korontada ku xiran, **shaashad lock la'aan** (ama screen timeout dheer).
  USSD popup-ku taleefannada qaarkood kama muuqdo marka shaashaddu xiran tahay.
- Ha gelin taleefankan apps kale oo isticmaala Accessibility.
- Haddii operator-ku beddelo menu-ga USSD-ga, kaliya **Jawaabaha** xirmada ayaad beddeleysaa. Code looma baahna.
