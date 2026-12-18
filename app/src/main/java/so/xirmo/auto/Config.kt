package so.xirmo.auto

object Config {
    /**
     * ⬇️ Halkan ku dheji link-ga portal-kaaga (Apps Script → Deploy → Web app URL, /exec ku dhammaada).
     * Marka la buuxiyo, user-ku login-ka kaliya username iyo password ayuu gelinayaa.
     */
    const val PORTAL_URL = "https://xirmodata.online/api.php"

    /** Portal-kii hore (Google Apps Script) — keliya haddii server-ka cusub la gaari waayo (ka hor inta aan la rakibin). */
    const val LEGACY_URL = "https://script.google.com/macros/s/AKfycbz-exvxaX5Pcd-zpmBctjr9qzfen8-SDHpCRa7Po3AJUJ4ZzVziRe90d1Mso3G3lSc7wQ/exec"

    /** Developer-ka app-ka */
    const val DEVELOPER = "GEGSOOY ICT SOLUTION"
    const val DEVELOPER_URL = "https://www.gegsooyict.com/"

    const val SYNC_SECONDS = 30

    /** Update-ka app-ka: GitHub Releases (nooca ugu dambeeyay) */
    const val RELEASE_API = "https://api.github.com/repos/khadaafi1/xirmo-app/releases/latest"
    const val APK_URL = "https://github.com/khadaafi1/xirmo-app/releases/latest/download/XirmoAuto.apk"
    const val RENTAL_APK_URL = "https://github.com/khadaafi1/xirmo-app/releases/latest/download/XirmoRental.apk"
    const val APP_VERSION = "2.7.20"
    /** Build number (= versionCode). Updates are compared by this number. */
    const val APP_BUILD = 160
}
