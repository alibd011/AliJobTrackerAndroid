package com.ali.jobmate
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.provider.Settings
import android.net.Uri
import android.util.Base64
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.CookieManager
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.firebase.auth.FirebaseAuth
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.firebase.auth.GoogleAuthProvider
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.FieldValue
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private var sharedCircularListener: com.google.firebase.firestore.ListenerRegistration? = null

    private val googleSignInRequestCode = 9001
    private val googleDeleteReauthRequestCode = 9002

    private companion object {
        const val FEATURE_AI_CAREER_ASSISTANT = false
        const val FEATURE_GOOGLE_SIGN_IN = true
    }

    // Encrypt all local app preferences with a key protected by Android Keystore.
    // Migrate the previous plaintext preference file once, then clear it.
    private val prefs by lazy {
        val secure = EncryptedSharedPreferences.create(
            applicationContext,
            "ali_job_tracker_secure",
            MasterKey.Builder(applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        val legacy = getSharedPreferences("ali_job_tracker", MODE_PRIVATE)
        if (legacy.all.isNotEmpty() && !secure.getBoolean("_legacy_migrated", false)) {
            val editor = secure.edit()
            legacy.all.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.putBoolean("_legacy_migrated", true)
            if (!editor.commit()) {
                throw IllegalStateException("Could not securely migrate existing app data.")
            }
            if (!legacy.edit().clear().commit()) {
                throw IllegalStateException("Could not clear the old plaintext app data.")
            }
        }
        secure
    }

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout

    private var currentPage = "Home"
    private var savedInitialTab = "saved"
    private var menuDialog: Dialog? = null
    private val dashboardNoticeHandler = Handler(Looper.getMainLooper())
    private var dashboardNoticeRunnable: Runnable? = null
    private var noticePageRefreshRunnable: Runnable? = null
    private var updateDialogShowing = false
    private var webView: WebView? = null
    private var pendingResizeWidth = 0
    private var pendingResizeHeight = 0
    private var pendingResizeLabel = "Image"
    private var appLockAuthenticated = false
    private var appLockPromptVisible = false
    private var selectedCircular = JSONObject()
    private var previousPageForDetails = "Job Circulars"

    private val isDarkMode: Boolean get() = prefs.getBoolean("dark_mode", false)
    private val navy: Int get() = if (isDarkMode) Color.rgb(164, 145, 255) else Color.rgb(79, 57, 179)
    private val navyLight: Int get() = if (isDarkMode) Color.rgb(185, 169, 255) else Color.rgb(112, 87, 224)
    private val teal: Int get() = if (isDarkMode) Color.rgb(143, 119, 255) else Color.rgb(105, 79, 216)
    private val background: Int get() = if (isDarkMode) Color.rgb(16, 17, 29) else Color.rgb(247, 245, 255)
    private val ink: Int get() = if (isDarkMode) Color.rgb(241, 239, 255) else Color.rgb(34, 30, 59)
    private val muted: Int get() = if (isDarkMode) Color.rgb(174, 171, 197) else Color.rgb(111, 106, 139)
    private val white: Int get() = if (isDarkMode) Color.rgb(29, 30, 47) else Color.WHITE
    private val red: Int get() = if (isDarkMode) Color.rgb(255, 130, 145) else Color.rgb(230, 55, 65)

    private val today: String
        get() = SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date())

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    private fun profile(): JSONObject {
        val obj = try {
            val array = JSONArray(prefs.getString("profiles", "[]"))
            array.optJSONObject(0) ?: JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        return obj
    }

    private fun saveProfile(obj: JSONObject) {
        val array = JSONArray()
        array.put(obj)
        prefs.edit()
            .putString("profiles", array.toString())
            .putString("profile_picture_uri_local", obj.optString("profilePictureUri"))
            .putString("signature_uri_local", obj.optString("signatureUri"))
            .apply()
        saveCloudData()
    }

    private fun applications(): JSONArray {
        return try {
            JSONArray(
                prefs.getString("applications", "[]")
            )
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun cloudSafeApplications(array: JSONArray): JSONArray {
        val safe = JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            safe.put(cloudSafeProfile(item))
        }
        return safe
    }

    private fun saveApplications(array: JSONArray) {
        prefs.edit().putString("applications", array.toString()).apply()
        val user = auth.currentUser
        if (user != null && !user.isAnonymous) {
            val safeJson = cloudSafeApplications(array).toString()
            db.collection("users").document(user.uid).collection("private").document("applications")
                .set(mapOf("applicationsJson" to safeJson, "updatedAt" to System.currentTimeMillis()))
                .addOnFailureListener { toast("ক্লাউড sync হয়নি। তথ্য এই ফোনে এনক্রিপ্টেডভাবে আছে।") }
        }
        NoticeWorker.checkNow(this)
        refreshCircularCacheIfDue(force = false)
    }

    private fun syncApplicationsFromCloud(onComplete: (() -> Unit)? = null) {
        val user = auth.currentUser
        if (user == null || user.isAnonymous) { onComplete?.invoke(); return }
        val ref = db.collection("users").document(user.uid).collection("private").document("applications")
        ref.get().addOnSuccessListener { document ->
            if (document.exists()) {
                try {
                    val array = JSONArray(document.getString("applicationsJson").orEmpty())
                    prefs.edit().putString("applications", array.toString()).apply()
                    // Rewrite older cloud copies after removing any credential/identity fields.
                    ref.set(mapOf("applicationsJson" to cloudSafeApplications(array).toString(),
                        "updatedAt" to System.currentTimeMillis()))
                } catch (_: Exception) { toast("Cloud application data could not be read.") }
            } else {
                val local = applications()
                ref.set(mapOf("applicationsJson" to cloudSafeApplications(local).toString(),
                    "updatedAt" to System.currentTimeMillis()))
            }
            onComplete?.invoke()
        }.addOnFailureListener {
            toast("Could not sync My Applications. Local data is available.")
            onComplete?.invoke()
        }
    }

    private fun notices(): JSONArray {
        return try {
            JSONArray(
                prefs.getString("notifications", "[]")
            )
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveNotices(array: JSONArray) {
        prefs.edit()
            .putString("notifications", array.toString())
            .apply()
    }

    // --------------------------------------------------
    // FIREBASE
    // --------------------------------------------------

    // Profile information is synced to the signed-in owner's private Firestore document.
    // Authentication secrets, OTPs and credential-like values remain device-only.
    private fun cloudSafeProfile(source: JSONObject): JSONObject {
        val blocked = setOf("pin", "otp", "verificationcode", "verification_code")
        val result = JSONObject()
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val normalized = key.lowercase().replace(Regex("[^a-z0-9]"), "")
            if (normalized in blocked || normalized.contains("password") || normalized.contains("passcode") ||
                normalized.contains("secret") || normalized == "otp" ||
                normalized.contains("teletalk") && (normalized.contains("pass") || normalized.contains("credential"))) continue
            when (val value = source.opt(key)) {
                is JSONObject -> result.put(key, cloudSafeProfile(value))
                is JSONArray -> {
                    val safeArray = JSONArray()
                    for (i in 0 until value.length()) {
                        val item = value.opt(i)
                        safeArray.put(if (item is JSONObject) cloudSafeProfile(item) else item)
                    }
                    result.put(key, safeArray)
                }
                else -> result.put(key, value)
            }
        }
        result.remove("profilePictureUri")
        result.remove("signatureUri")
        return result
    }

    private fun saveCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return
        val data = hashMapOf(
            "profiles" to listOf(cloudSafeProfile(profile()).toMap()),
            // Remove any sensitive legacy fields from older versions of the app.
            "applications" to FieldValue.delete(),
            "notifications" to FieldValue.delete(),
            "updatedAt" to System.currentTimeMillis()
        )
        db.collection("users").document(user.uid).collection("private").document("data")
            .set(data, SetOptions.merge())
            .addOnFailureListener { toast("প্রোফাইল ক্লাউডে সেভ হয়নি। ফোনে এনক্রিপ্টেড কপি আছে।") }
    }

    // Profile media is normalized before both local save and Firestore sync.
    private fun compressProfileImage(bitmap: Bitmap, isSignature: Boolean): ByteArray {
        val targetBytes = if (isSignature) 50 * 1024 else 100 * 1024
        var quality = 92
        while (quality >= 5) {
            val stream = java.io.ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)) {
                throw IllegalStateException("Could not compress image.")
            }
            val bytes = stream.toByteArray()
            if (bytes.size < targetBytes) return bytes
            quality -= 5
        }
        throw IllegalStateException(
            if (isSignature) "Signature could not be reduced below 50 KB. Please use a simpler signature image."
            else "Photo could not be reduced below 100 KB. Please choose another photo."
        )
    }

    // Stored in separate Firestore documents, already normalized to exact Teletalk dimensions.
    private fun uploadProfileImageToCloud(bytes: ByteArray, isSignature: Boolean) {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val docName = if (isSignature) "media_signature" else "media_photo"
        db.collection("users").document(user.uid).collection("private").document(docName)
            .set(mapOf(
                "imageBase64" to encoded,
                "width" to 300,
                "height" to if (isSignature) 80 else 300,
                "sizeBytes" to bytes.size,
                "updatedAt" to System.currentTimeMillis()
            ))
            .addOnSuccessListener { toast(if (isSignature) "Signature synced to your account" else "Photo synced to your account") }
            .addOnFailureListener { toast("Cloud sync unavailable. Image remains on this phone.") }
    }

    private fun syncProfileImagesFromCloud(onComplete: (() -> Unit)? = null) {
        val user = auth.currentUser
        if (user == null || user.isAnonymous) { onComplete?.invoke(); return }
        val privateRef = db.collection("users").document(user.uid).collection("private")
        var remaining = 2
        fun finished() { remaining--; if (remaining <= 0) onComplete?.invoke() }
        listOf("media_photo" to "profile_picture_cloud_b64", "media_signature" to "signature_cloud_b64").forEach { (docName, prefKey) ->
            privateRef.document(docName).get()
                .addOnSuccessListener { doc ->
                    val encoded = doc.getString("imageBase64")
                    if (!encoded.isNullOrBlank() && encoded.length <= 420_000) {
                        prefs.edit().putString(prefKey, encoded).apply()
                    } else {
                        // Do not display a previous account's cached image when the
                        // current account has no cloud copy for this image slot.
                        prefs.edit().remove(prefKey).apply()
                    }
                    finished()
                }
                .addOnFailureListener { error ->
                    android.util.Log.w("AliJobTracker", "Could not download $docName from Firebase", error)
                    finished()
                }
        }
    }

    private fun profileImageBitmap(isSignature: Boolean): Bitmap? {
        val uriKey = if (isSignature) "signatureUri" else "profilePictureUri"
        // The cloud copy is authoritative for signed-in accounts, so it wins over
        // any device-specific MediaStore URI left from an older installation.
        val prefKey = if (isSignature) "signature_cloud_b64" else "profile_picture_cloud_b64"
        val encoded = prefs.getString(prefKey, null)
        if (!encoded.isNullOrBlank()) {
            try {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
            } catch (_: Exception) { }
        }
        val localKey = if (isSignature) "signature_uri_local" else "profile_picture_uri_local"
        val localUri = prefs.getString(localKey, null) ?: profile().optString(uriKey)
        if (localUri.isNotBlank()) {
            try {
                return contentResolver.openInputStream(Uri.parse(localUri))?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { }
        }
        return null
    }

    private fun jsonArrayToList(
        array: JSONArray
    ): List<Map<String, Any?>> {
        val list = mutableListOf<Map<String, Any?>>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            list.add(obj.toMap())
        }

        return list
    }

    private fun JSONObject.toMap(): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        val keys = keys()

        while (keys.hasNext()) {
            val key = keys.next()
            val value = opt(key)

            map[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> value.toMap()
                is JSONArray -> jsonArrayToList(value)
                else -> value
            }
        }

        return map
    }

    private fun syncCloudData(onComplete: (() -> Unit)? = null) {
        val user = auth.currentUser ?: run {
            onComplete?.invoke()
            return
        }
        if (user.isAnonymous) {
            onComplete?.invoke()
            return
        }

        // Profile media and details belong to the signed-in account. If the
        // account changes on this device, clear the previous account's local
        // profile cache before reading the new account's cloud copy.
        val previousUid = prefs.getString("profile_sync_uid", null)
        if (previousUid != user.uid) {
            val editor = prefs.edit()
                .remove("profile_picture_cloud_b64")
                .remove("signature_cloud_b64")
            if (previousUid != null) {
                // Never carry one account's private records into another account.
                editor.putString("profiles", "[]")
                    .putString("applications", "[]")
                    .putString("notifications", "[]")
                    .remove("profile_picture_uri_local")
                    .remove("signature_uri_local")
            }
            editor.apply()
        }

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .get()
            .addOnSuccessListener { document ->
                if (!document.exists()) {
                    // A new account starts with an empty cloud profile. Do not
                    // silently upload this device's profile: it may belong to a
                    // different person/account. The user can save it explicitly.
                    prefs.edit().putString("profile_sync_uid", user.uid).apply()
                    syncApplicationsFromCloud {
                        syncProfileImagesFromCloud {
                            if (onComplete != null) onComplete() else showPage("Home")
                        }
                    }
                    return@addOnSuccessListener
                }

                val editor = prefs.edit()
                val cloudProfiles = document.get("profiles") as? List<*>
                val first = cloudProfiles?.firstOrNull() as? Map<*, *>
                if (first != null) {
                    val obj = JSONObject()
                    first.forEach { (key, value) ->
                        if (key != null) obj.put(key.toString(), value ?: JSONObject.NULL)
                    }
                    editor.putString("profiles", JSONArray().put(obj).toString())
                } else {
                    // Never leave a previous account's profile visible when the
                    // current account has no saved profile document.
                    editor.putString("profiles", "[]")
                }

                // Do not restore applications or notices from cloud.
                // These remain local-only by design.
                editor.putString("profile_sync_uid", user.uid).apply()
                // The cloud document is authoritative during startup sync.
                // Do not call saveCloudData() here: SharedPreferences.apply() is
                // asynchronous, so profile() could still return the previous local
                // profile and overwrite the freshly downloaded Education/Address data.
                syncApplicationsFromCloud {
                    syncProfileImagesFromCloud {
                        if (onComplete != null) onComplete() else showPage("Home")
                    }
                }
            }
            .addOnFailureListener {
                if (onComplete != null) onComplete()
                else toast("Could not refresh account data. Check your internet connection.")
            }
    }

    // --------------------------------------------------
    // ACTIVITY START
    // --------------------------------------------------

   
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    auth = FirebaseAuth.getInstance()
    db = FirebaseFirestore.getInstance()
    // Firebase Auth persists sessions by default. Honour the user's opt-out on the next launch.
    if (!prefs.getBoolean("remember_me", true)) {
        auth.signOut()
    }
    // Subscribe immediately so the shared catalogue is cached as soon as the app opens.
    startSharedCircularListener()
    // Collect official websites in the background while the cached Firebase feed loads.
    refreshCircularCacheIfDue(force = true)

    createNotificationChannel()

    // Show the branded splash before entering the app.
    showSplash()

    // Start automatic background monitoring every 15 minutes.
    NoticeWorker.schedule(this, 15)
    // Also run the first check immediately.
    NoticeWorker.checkNow(this)
    rescheduleSavedReminders()

    // Sync data if user is logged in
    if (auth.currentUser != null) {
        syncCloudData()
    }

    requestNotificationPermission()
    checkForAppUpdate(showNoUpdateMessage = false)
}


    private fun showSplash() {
        val splash = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            setBackgroundColor(this@MainActivity.background)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        splash.addView(logo, LinearLayout.LayoutParams(116, 116))
        splash.addView(centerLabel("ALI JOBMATE", 27f, navy, true))
        splash.addView(centerLabel("চাকরি খুঁজুন • আবেদন করুন • আপডেট পান", 14f, muted, false))
        val progress = ProgressBar(this).apply { isIndeterminate = true }
        val params = LinearLayout.LayoutParams(42, 42)
        params.topMargin = (22 * resources.displayMetrics.density).toInt()
        splash.addView(progress, params)
        setContentView(splash)
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing) {
                val restorePage = prefs.getString("language_restore_page", "Home") ?: "Home"
                prefs.edit().remove("language_restore_page").apply()
                showPage(restorePage)
            }
        }, 850)
    }

    override fun onResume() {
        super.onResume()
        if (::auth.isInitialized && prefs.getBoolean("app_lock_enabled", false) && !appLockAuthenticated) {
            showAppUnlockDialog()
        }
    }

    override fun onPause() {
        if (::auth.isInitialized && prefs.getBoolean("app_lock_enabled", false)) {
            appLockAuthenticated = false
        }
        super.onPause()
    }

    // --------------------------------------------------
    // NOTIFICATION PERMISSION
    // --------------------------------------------------

    private fun createNotificationChannel() {
        NoticeWorker.createNotificationChannel(this)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    501
                )
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 501) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toast("Job alerts and reminders are enabled.")
            NoticeWorker.checkNow(this)
            return
        }

        val canAskAgain = Build.VERSION.SDK_INT < 33 ||
            ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            )
        if (!canAskAgain && Build.VERSION.SDK_INT >= 33) {
            AlertDialog.Builder(this)
                .setTitle(appText("Notifications are disabled"))
                .setMessage(appText("To receive exam, application deadline and job notice alerts, allow notifications for Ali Jobmate in Android Settings."))
                .setNegativeButton("Later", null)
                .setPositiveButton("Open Settings") { _, _ ->
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                    } catch (_: Exception) {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", packageName, null))
                        )
                    }
                }
                .show()
        } else {
            toast(appText("Notifications are off. Allow permission to receive job reminders."))
        }
    }
    // --------------------------------------------------
// --------------------------------------------------
// LOGIN CHECK
// --------------------------------------------------


private fun startGoogleSignIn() {
    val webClientIdResource = resources.getIdentifier("default_web_client_id", "string", packageName)
    if (webClientIdResource == 0) {
        toast("Google Login setup is incomplete. Enable Google in Firebase Authentication and add the updated google-services.json.")
        return
    }
    try {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestIdToken(getString(webClientIdResource))
            .build()
        val client = GoogleSignIn.getClient(this, options)
        startActivityForResult(client.signInIntent, googleSignInRequestCode)
    } catch (e: Exception) {
        toast(e.message ?: "Could not start Google Login.")
    }
}

private fun finishGoogleSignIn(data: Intent?) {
    try {
        val task = GoogleSignIn.getSignedInAccountFromIntent(data)
        val account = task.getResult(ApiException::class.java)
        val idToken = account.idToken
        if (idToken.isNullOrBlank()) {
            toast("Google did not return an ID token. Check Firebase Web Client ID.")
            return
        }
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnSuccessListener {
                // Pull the existing cloud profile first; never overwrite it with
                // this phone's empty/local profile during the sign-in transition.
                syncCloudData()
                onFirebaseUserReady()
                toast("Google Login successful.")
            }
            .addOnFailureListener { toast(it.message ?: "Firebase Google Login failed.") }
    } catch (e: ApiException) {
        if (e.statusCode == 12501) {
            toast("Google sign-in was cancelled. Please try again.")
        } else {
            toast((if ((prefs.getString("app_language", "bn") ?: "bn") == "en") "Google Login failed (" else "Google লগইন ব্যর্থ (") + e.statusCode + "): " + GoogleSignInStatusCodes.getStatusCodeString(e.statusCode))
        }
    } catch (e: Exception) {
        toast(e.message ?: "Google Login failed.")
    }
}

private fun signOutGoogleSession(onComplete: () -> Unit) {
    try {
        // Use the same GoogleSignInOptions as the sign-in flow so the
        // cached provider session is cleared for the exact client configuration.
        val webClientIdResource = resources.getIdentifier("default_web_client_id", "string", packageName)
        val optionsBuilder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
        if (webClientIdResource != 0) {
            optionsBuilder.requestIdToken(getString(webClientIdResource))
        }
        GoogleSignIn.getClient(this, optionsBuilder.build())
            .signOut()
            .addOnCompleteListener { onComplete() }
    } catch (e: Exception) {
        android.util.Log.w("AliJobmate", "Google session sign-out failed", e)
        onComplete()
    }
}

private fun completeLogout() {
    // Sign out of Firebase immediately and revoke the cached Google Sign-In session.
    auth.signOut()
    prefs.edit().putBoolean("remember_me", false).apply()

    sharedCircularListener?.remove()
    sharedCircularListener = null
    menuDialog?.dismiss()
    menuDialog = null

    // Keep encrypted profile, photo, signature, applications and other user data.
    showLogin()
    toast("Logged out successfully")
}

private fun showLogin() {
    // The old welcome/choice screen is retired. Open the approved clean login layout directly.
    showEmailLogin()
}

private fun showEmailLogin() {
    currentPage = "Login"
    val primary = Color.rgb(52, 120, 212)
    val pageBg = Color.rgb(244, 247, 251)
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(pageBg)
    }
    val scroll = ScrollView(this).apply { isFillViewport = true }
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding((20 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt())
    }

    val brand = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding((4 * resources.displayMetrics.density).toInt(), (2 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), (18 * resources.displayMetrics.density).toInt())
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    brand.addView(logo, LinearLayout.LayoutParams((42 * resources.displayMetrics.density).toInt(), (42 * resources.displayMetrics.density).toInt()))
    brand.addView(label("Ali Jobmate", 19f, ink, true).apply {
        setPadding((10 * resources.displayMetrics.density).toInt(), 0, 0, 0)
    }, LinearLayout.LayoutParams(0, -2, 1f))
    brand.addView(label(if ((prefs.getString("app_language", "bn") ?: "bn") == "bn") "English" else "বাংলা",
        12f, primary, true).apply {
        gravity = Gravity.CENTER
        setPadding((10 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(234, 242, 255), (16 * resources.displayMetrics.density).toInt())
        setOnClickListener {
            val next = if ((prefs.getString("app_language", "bn") ?: "bn") == "bn") "en" else "bn"
            prefs.edit().putString("app_language", next).apply()
            showEmailLogin()
        }
    })
    page.addView(brand)

    val card = verticalCard().apply {
        setPadding((20 * resources.displayMetrics.density).toInt(), (22 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt())
        background = rounded(Color.WHITE, (24 * resources.displayMetrics.density).toInt())
        elevation = (2 * resources.displayMetrics.density).toInt().toFloat()
    }
    val mark = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    card.addView(mark, LinearLayout.LayoutParams((58 * resources.displayMetrics.density).toInt(), (58 * resources.displayMetrics.density).toInt()).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        bottomMargin = (10 * resources.displayMetrics.density).toInt()
    })
    card.addView(centerLabel("স্বাগতম!", 24f, Color.rgb(23, 43, 69), true))
    card.addView(centerLabel("আপনার অ্যাকাউন্টে লগইন করুন", 13f, Color.rgb(104, 120, 140), false).apply {
        setPadding(0, 0, 0, (18 * resources.displayMetrics.density).toInt())
    })

    val email = authField("✉", "ইমেইল ঠিকানা")
    email.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    val password = authField("🔒", "পাসওয়ার্ড")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    card.addView(label("ইমেইল ঠিকানা", 13f, Color.rgb(39, 56, 77), true))
    card.addView(email)
    card.addView(label("পাসওয়ার্ড", 13f, Color.rgb(39, 56, 77), true))
    card.addView(password)

    val options = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val rememberMe = CheckBox(this).apply {
        text = appText("মনে রাখুন")
        textSize = 12f
        setTextColor(Color.rgb(83, 101, 122))
        isChecked = prefs.getBoolean("remember_me", true)
        buttonTintList = android.content.res.ColorStateList.valueOf(primary)
    }
    options.addView(rememberMe, LinearLayout.LayoutParams(0, -2, 1f))
    val forgot = label("পাসওয়ার্ড ভুলে গেছেন?", 12f, primary, true).apply {
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener {
            val e = email.text.toString().trim()
            if (e.isBlank()) toast("পাসওয়ার্ড রিসেট লিংক পেতে ইমেইল ঠিকানা লিখুন।")
            else auth.sendPasswordResetEmail(e)
                .addOnSuccessListener { toast("পাসওয়ার্ড রিসেট লিংক ইমেইলে পাঠানো হয়েছে।") }
                .addOnFailureListener { toast("রিসেট লিংক পাঠানো যায়নি। ইমেইল ঠিকানা যাচাই করুন।") }
        }
    }
    options.addView(forgot)
    card.addView(options)

    val showPassword = CheckBox(this).apply {
        text = appText("পাসওয়ার্ড দেখান")
        textSize = 12f
        setTextColor(Color.rgb(83, 101, 122))
        buttonTintList = android.content.res.ColorStateList.valueOf(primary)
        setOnCheckedChangeListener { _, checked ->
            val pos = password.selectionStart
            password.transformationMethod = if (checked)
                android.text.method.HideReturnsTransformationMethod.getInstance()
            else android.text.method.PasswordTransformationMethod.getInstance()
            password.setSelection(pos.coerceAtLeast(0))
        }
    }
    card.addView(showPassword)

    val loginAction = button("লগইন") {
        val e = email.text.toString().trim()
        val p = password.text.toString()
        if (e.isBlank() || p.isBlank()) {
            toast("ইমেইল ও পাসওয়ার্ড লিখুন।")
            return@button
        }
        prefs.edit().putBoolean("remember_me", rememberMe.isChecked).apply()
        auth.signInWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                val user = auth.currentUser
                user?.reload()
                    ?.addOnSuccessListener {
                        if (auth.currentUser?.isEmailVerified == true) {
                            syncCloudData()
                            onFirebaseUserReady()
                            showPage("Home")
                        } else showEmailVerificationDialog()
                    }
                    ?.addOnFailureListener { showEmailVerificationDialog() }
            }
            .addOnFailureListener { exception ->
                toast(when ((exception as? com.google.firebase.auth.FirebaseAuthException)?.errorCode) {
                    "ERROR_INVALID_EMAIL" -> "ইমেইল ঠিকানাটি সঠিক নয়।"
                    "ERROR_USER_NOT_FOUND", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" -> "ইমেইল বা পাসওয়ার্ড ভুল।"
                    "ERROR_TOO_MANY_REQUESTS" -> "অনেকবার চেষ্টা হয়েছে। কিছুক্ষণ পর আবার চেষ্টা করুন।"
                    else -> "লগইন হয়নি। ইন্টারনেট ও তথ্য যাচাই করুন।"
                })
            }
    }.apply {
        setTextColor(Color.WHITE)
        background = rounded(primary, (12 * resources.displayMetrics.density).toInt())
        minHeight = (50 * resources.displayMetrics.density).toInt()
    }
    card.addView(loginAction)

    if (FEATURE_GOOGLE_SIGN_IN) {
        card.addView(centerLabel("অথবা", 12f, Color.rgb(137, 149, 165), false).apply {
            setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
        })
        val google = button("Google দিয়ে লগইন") { startGoogleSignIn() }
        google.setTextColor(Color.rgb(52, 70, 92))
        google.background = rounded(Color.rgb(247, 249, 252), (12 * resources.displayMetrics.density).toInt())
        google.minHeight = (48 * resources.displayMetrics.density).toInt()
        card.addView(google)
    }

    card.addView(centerLabel("অ্যাকাউন্ট নেই?", 12f, Color.rgb(101, 117, 138), false).apply {
        setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0, (2 * resources.displayMetrics.density).toInt())
    })
    card.addView(centerLabel("নতুন অ্যাকাউন্ট তৈরি করুন", 13f, primary, true).apply {
        setOnClickListener { showCreateAccount() }
    })
    card.addView(centerLabel("ইমেইল যাচাইয়ের মাধ্যমে পূর্ণ সুবিধা ব্যবহার করুন", 11f,
        Color.rgb(137, 149, 165), false).apply { setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, 0) })

    page.addView(card)
    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}
private fun showEmailVerificationDialog() {
    val user = auth.currentUser
    if (user == null) {
        toast("Please login again.")
        return
    }

    AlertDialog.Builder(this)
        .setTitle("ইমেইল যাচাই প্রয়োজন")
        .setMessage("আপনার ইনবক্সে পাঠানো লিংক দিয়ে ইমেইল যাচাই করুন। এরপর “যাচাই করেছি” চাপুন।")
         .setPositiveButton("যাচাই করেছি") { _, _ ->
            user.reload()
                .addOnSuccessListener {
                    if (auth.currentUser?.isEmailVerified == true) {
                        syncCloudData()
                        showPage("Home")
                    } else {
                        toast("এখনো ইমেইল যাচাই হয়নি। ইনবক্স দেখুন।")
                    }
                }
                .addOnFailureListener {
                    toast("ইমেইল যাচাইয়ের অবস্থা দেখা যায়নি। আবার চেষ্টা করুন।")
                }
        }
        .setNeutralButton(appText("Resend email")) { _, _ ->
            user.sendEmailVerification()
                .addOnSuccessListener {
                    toast("যাচাইকরণ ইমেইল আবার পাঠানো হয়েছে।")
                }
                .addOnFailureListener {
                    toast("যাচাইকরণ ইমেইল আবার পাঠানো যায়নি।")
                }
        }
        .setNegativeButton("Later", null)
        .show()
}

private fun showCreateAccount() {
    currentPage = "Create Account"
    val primary = Color.rgb(52, 120, 212)
    val pageBg = Color.rgb(244, 247, 251)
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(pageBg)
    }
    val scroll = ScrollView(this).apply { isFillViewport = true }
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding((20 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt())
    }

    val brand = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding((4 * resources.displayMetrics.density).toInt(), (2 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), (18 * resources.displayMetrics.density).toInt())
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    brand.addView(logo, LinearLayout.LayoutParams((42 * resources.displayMetrics.density).toInt(), (42 * resources.displayMetrics.density).toInt()))
    brand.addView(label("Ali Jobmate", 19f, ink, true).apply {
        setPadding((10 * resources.displayMetrics.density).toInt(), 0, 0, 0)
    }, LinearLayout.LayoutParams(0, -2, 1f))
    brand.addView(label(if ((prefs.getString("app_language", "bn") ?: "bn") == "bn") "English" else "বাংলা",
        12f, primary, true).apply {
        gravity = Gravity.CENTER
        setPadding((10 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(234, 242, 255), (16 * resources.displayMetrics.density).toInt())
        setOnClickListener {
            val next = if ((prefs.getString("app_language", "bn") ?: "bn") == "bn") "en" else "bn"
            prefs.edit().putString("app_language", next).apply()
            showCreateAccount()
        }
    })
    page.addView(brand)

    val card = verticalCard().apply {
        setPadding((20 * resources.displayMetrics.density).toInt(), (22 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt())
        background = rounded(Color.WHITE, (24 * resources.displayMetrics.density).toInt())
        elevation = (2 * resources.displayMetrics.density).toInt().toFloat()
    }
    val mark = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    card.addView(mark, LinearLayout.LayoutParams((58 * resources.displayMetrics.density).toInt(), (58 * resources.displayMetrics.density).toInt()).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        bottomMargin = (10 * resources.displayMetrics.density).toInt()
    })
    card.addView(centerLabel("নতুন অ্যাকাউন্ট", 23f, Color.rgb(23, 43, 69), true))
    card.addView(centerLabel("Ali Jobmate-এ যোগ দিন", 13f, Color.rgb(104, 120, 140), false).apply {
        setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
    })

    val fullName = authField("👤", "আপনার পূর্ণ নাম")
    val email = authField("✉", "ইমেইল ঠিকানা")
    email.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    val password = authField("🔒", "পাসওয়ার্ড (কমপক্ষে ৬ অক্ষর)")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    val confirm = authField("🔒", "পাসওয়ার্ড নিশ্চিত করুন")
    confirm.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    card.addView(label("আপনার নাম", 13f, Color.rgb(39, 56, 77), true))
    card.addView(fullName)
    card.addView(label("ইমেইল ঠিকানা", 13f, Color.rgb(39, 56, 77), true))
    card.addView(email)
    card.addView(label("পাসওয়ার্ড", 13f, Color.rgb(39, 56, 77), true))
    card.addView(password)
    card.addView(label("পাসওয়ার্ড নিশ্চিত করুন", 13f, Color.rgb(39, 56, 77), true))
    card.addView(confirm)

    val createAction = button("অ্যাকাউন্ট তৈরি করুন") {
        val name = fullName.text.toString().trim()
        val e = email.text.toString().trim()
        val p = password.text.toString()
        val c = confirm.text.toString()
        if (name.isBlank()) { toast("আপনার নাম লিখুন।"); return@button }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(e).matches()) {
            toast("সঠিক ইমেইল ঠিকানা লিখুন।"); return@button
        }
        if (p.length < 6) { toast("পাসওয়ার্ড কমপক্ষে ৬ অক্ষরের হতে হবে।"); return@button }
        if (p != c) { toast("দুটি পাসওয়ার্ড এক হয়নি।"); return@button }
        auth.createUserWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                val createdUser = auth.currentUser
                val update = com.google.firebase.auth.UserProfileChangeRequest.Builder().setDisplayName(name).build()
                createdUser?.updateProfile(update)?.addOnCompleteListener {
                    onFirebaseUserReady()
                    saveProfile(JSONObject().put("name", name).put("email", e))
                    createdUser.sendEmailVerification()
                        .addOnSuccessListener {
                            toast("অ্যাকাউন্ট তৈরি হয়েছে। ইমেইলের লিংক দিয়ে যাচাই করুন।")
                            showEmailLogin()
                        }
                        .addOnFailureListener { toast("যাচাইকরণ ইমেইল পাঠানো যায়নি। আবার চেষ্টা করুন।") }
                }
            }
            .addOnFailureListener { exception ->
                toast(when ((exception as? com.google.firebase.auth.FirebaseAuthException)?.errorCode) {
                    "ERROR_EMAIL_ALREADY_IN_USE" -> "এই ইমেইলে আগে থেকেই অ্যাকাউন্ট আছে।"
                    "ERROR_INVALID_EMAIL" -> "ইমেইল ঠিকানাটি সঠিক নয়।"
                    "ERROR_WEAK_PASSWORD" -> "আরও শক্তিশালী পাসওয়ার্ড দিন।"
                    else -> "অ্যাকাউন্ট তৈরি হয়নি। ইন্টারনেট ও তথ্য যাচাই করুন।"
                })
            }
    }.apply {
        setTextColor(Color.WHITE)
        background = rounded(primary, (12 * resources.displayMetrics.density).toInt())
        minHeight = (50 * resources.displayMetrics.density).toInt()
    }
    card.addView(createAction)
    card.addView(centerLabel("আগে থেকেই অ্যাকাউন্ট আছে?", 12f, Color.rgb(101, 117, 138), false).apply {
        setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0, (2 * resources.displayMetrics.density).toInt())
    })
    card.addView(centerLabel("লগইন করুন", 13f, primary, true).apply {
        setOnClickListener { showEmailLogin() }
    })
    card.addView(centerLabel("ইমেইল যাচাই প্রয়োজন", 11f, Color.rgb(137, 149, 165), false).apply {
        setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, 0)
    })

    page.addView(card)
    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}

private fun centerAllNonButtonText(view: View) {
    when (view) {
        is Button, is EditText, is ImageView -> return
        is TextView -> {
            view.gravity = (view.gravity and Gravity.VERTICAL_GRAVITY_MASK) or Gravity.CENTER_HORIZONTAL
            view.textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        is ViewGroup -> {
            for (i in 0 until view.childCount) {
                centerAllNonButtonText(view.getChildAt(i))
            }
        }
    }
}

private fun authField(icon: String, hintText: String): EditText {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    return EditText(this).apply {
        hint = appText("$icon  $hintText")
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        setSingleLine(true)
        maxLines = 1
        // Give the input more usable width and height so long text scrolls less.
        setHorizontallyScrolling(true)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        includeFontPadding = true
        minHeight = (58 * resources.displayMetrics.density).toInt()
        setPadding((14 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(247, 249, 255), (14 * resources.displayMetrics.density).toInt())
        setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
        val params = LinearLayout.LayoutParams(-1, (58 * resources.displayMetrics.density).toInt())
        params.bottomMargin = (10 * resources.displayMetrics.density).toInt()
        layoutParams = params
    }
}

    // --------------------------------------------------
    // --------------------------------------------------
    // MAIN PAGE
    // --------------------------------------------------

    private fun requireLogin(action: () -> Unit) {
        val user = auth.currentUser
        if (user == null || !user.isEmailVerified) {
            showEmailLogin()
            toast("Please login and verify your email first.")
        } else {
            action()
        }
    }

    private fun showPage(page: String) {
        dashboardNoticeRunnable?.let { dashboardNoticeHandler.removeCallbacks(it) }
        dashboardNoticeRunnable = null
        noticePageRefreshRunnable?.let { dashboardNoticeHandler.removeCallbacks(it) }
        noticePageRefreshRunnable = null
        if (page != "Home" && page != "About" && page != "Job Circulars" && page != "Circular Details" && page != "Settings") {
            val user = auth.currentUser
            if (user == null || !user.isEmailVerified) {
                showLogin()
                toast("Login and verify your email first.")
                return
            }
        }
        currentPage = page
        if (::auth.isInitialized && auth.currentUser != null) startSharedCircularListener()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
setBackgroundColor(this@MainActivity.background)        }

val headerDensity = resources.displayMetrics.density
fun headerDp(value: Int) = (value * headerDensity).toInt()
val header = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(headerDp(18), headerDp(10), headerDp(14), headerDp(10))
    setBackgroundColor(navy)
    clipChildren = false
    clipToPadding = false
}

val menuButton = ImageView(this).apply {
    setImageDrawable(drawerIconDrawable("menu", navy))
    scaleType = ImageView.ScaleType.FIT_CENTER
    setPadding(headerDp(5), headerDp(5), headerDp(5), headerDp(5))
    background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    contentDescription = appText("Open menu")
    layoutParams = LinearLayout.LayoutParams(
        headerDp(34), headerDp(34)
    )

    setOnClickListener {
        if (menuDialog?.isShowing == true) {
            menuDialog?.dismiss()
            menuDialog = null
            return@setOnClickListener
        }

        val user = auth.currentUser
        val loggedIn = user != null && user.isEmailVerified
        val drawerDensity = resources.displayMetrics.density
        fun drawerDp(value: Int) = (value * drawerDensity).toInt()
        // Sidebar content follows the approved full-screen Ali Jobmate preview.
        val menuItems = if (loggedIn) {
            listOf(
                Triple("sync", "Data Sync", ""),
                Triple("storage", "Storage Management", ""),
                Triple("bell", "Notification", ""),
                Triple("settings", "Settings", ""),
                Triple("appearance", "Appearance & Dark Mode", ""),
                Triple("language", "Language / ভাষা", ""),
                Triple("privacy", "Privacy & Security", ""),
                Triple("help", "Help & Support", ""),
                Triple("feedback", "Send Feedback", ""),
                Triple("rate", "Rate App", ""),
                Triple("info", "About Ali Jobmate", ""),
                Triple("logout", "Logout", "")
            )
        } else {
            listOf(
                Triple("login", "Login", ""),
                Triple("user-plus", "Create Account", ""),
                Triple("bell", "Notification", ""),
                Triple("settings", "Settings", ""),
                Triple("appearance", "Appearance & Dark Mode", ""),
                Triple("language", "Language / ভাষা", ""),
                Triple("help", "Help & Support", ""),
                Triple("info", "About Ali Jobmate", "")
            )
        }

        val drawer = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(247, 248, 252))
        }
        val drawerHeader = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(drawerDp(12), drawerDp(12), drawerDp(12), drawerDp(12))
            setBackgroundColor(Color.rgb(73, 54, 165))
        }
        val drawerTop = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = ImageView(this@MainActivity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            clipToOutline = true
            val bitmap = profileImageBitmap(false)
            if (bitmap != null) setImageBitmap(bitmap)
            else setImageDrawable(drawerIconDrawable("profile", Color.rgb(73, 54, 165)))
        }
        drawerTop.addView(avatar, LinearLayout.LayoutParams(drawerDp(52), drawerDp(52)))
        val accountInfo = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(drawerDp(12), 0, 0, 0)
            minimumWidth = 0
        }
        val displayName = user?.displayName?.takeIf { it.isNotBlank() }
            ?: profile().optString("name").takeIf { it.isNotBlank() }
            ?: if (loggedIn) "Ali Jobmate User" else "Welcome to Ali Jobmate"
        accountInfo.addView(label(displayName, 15f, Color.WHITE, true).apply {
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP
            )
        })
        accountInfo.addView(label(user?.email ?: "Sign in to sync your account", 10f, Color.rgb(239, 231, 255), false).apply {
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 8, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP
            )
        })
        drawerTop.addView(accountInfo, LinearLayout.LayoutParams(0, -2, 1f))
        val closeButton = TextView(this@MainActivity).apply {
            text = "×"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { menuDialog?.dismiss() }
        }
        drawerTop.addView(closeButton, LinearLayout.LayoutParams(drawerDp(36), drawerDp(42)))
        drawerHeader.addView(drawerTop)
        drawerHeader.addView(label("Your Career Companion", 11f, Color.rgb(239, 231, 255), true).apply {
            setPadding(drawerDp(64), drawerDp(8), 0, 0)
        })
        drawer.addView(drawerHeader, LinearLayout.LayoutParams(-1, -2))

        val menuScroll = ScrollView(this@MainActivity)
        val menuList = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(drawerDp(12), drawerDp(14), drawerDp(12), drawerDp(12))
        }
        menuList.addView(label("ACCOUNT & APP", 10f, Color.rgb(129, 117, 183), true).apply {
            setPadding(drawerDp(8), 0, 0, drawerDp(8))
        })
        menuItems.forEach { item ->
            val menuRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(drawerDp(8), drawerDp(8), drawerDp(8), drawerDp(8))
                minimumHeight = drawerDp(40)
                background = rounded(
                    if (item.second == "Logout") Color.rgb(255, 245, 245)
                    else Color.WHITE, 12
                )
                isClickable = true
                isFocusable = true
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            val iconTint = if (item.second == "Logout") Color.rgb(210, 82, 96) else Color.rgb(91, 76, 196)
            val menuIcon = ImageView(this@MainActivity).apply {
                setImageDrawable(drawerIconDrawable(item.first, iconTint))
                scaleType = ImageView.ScaleType.FIT_CENTER
                isClickable = false
                isFocusable = false
            }
            menuRow.addView(menuIcon, LinearLayout.LayoutParams(drawerDp(20), drawerDp(20)))
            menuRow.addView(label(
                item.second, 14f,
                if (item.second == "Logout") Color.rgb(185, 82, 82) else Color.rgb(35, 55, 82), true
            ).apply {
                setPadding(drawerDp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            menuList.addView(menuRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = drawerDp(4) })

            val selectMenuItem = {
                menuDialog?.dismiss()
                when (item.second) {
                    "Notification" -> showPage("Notices")
                    "Settings", "Appearance & Dark Mode", "Privacy & Security" -> showPage("Settings")
                    "Login" -> showEmailLogin()
                    "Create Account" -> showCreateAccount()
                    "Data Sync" -> syncCloudData { toast("Data sync completed") }
                    "Storage Management" -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")))
                    "Notification Settings" -> {
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                        startActivity(intent)
                    }
                    "Language / ভাষা" -> showLanguageDialog()
                    "Help & Support" -> {
                        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                            .putExtra(Intent.EXTRA_SUBJECT, "Ali Jobmate Help & Support")
                        startActivity(Intent.createChooser(intent, "Contact support"))
                    }
                    "About Ali Jobmate", "About" -> showPage("About")
                    "Send Feedback" -> {
                        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                            .putExtra(Intent.EXTRA_SUBJECT, "Ali Jobmate Feedback")
                            .putExtra(Intent.EXTRA_TEXT, "App version: ${packageManager.getPackageInfo(packageName, 0).versionName}")
                        startActivity(Intent.createChooser(intent, "Send feedback"))
                    }
                    "Rate App" -> {
                        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
                        try { startActivity(market) } catch (_: Exception) {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName")))
                        }
                    }
                    "Logout" -> {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Logout")
                            .setMessage("Are you sure you want to logout?")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Logout") { _, _ ->
                                // Firebase auth is cleared synchronously; finish clearing
                                // the Google provider session before returning to Login.
                                auth.signOut()
                                signOutGoogleSession {
                                    runOnUiThread { completeLogout() }
                                }
                            }
                            .show()
                    }
                }
            }
            menuRow.setOnClickListener { selectMenuItem() }
        }

        val updateRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(drawerDp(8), drawerDp(8), drawerDp(8), drawerDp(8))
            minimumHeight = drawerDp(40)
            background = rounded(Color.rgb(238, 240, 248), 12)
            isClickable = true
            isFocusable = true
        }
        val updateIcon = ImageView(this@MainActivity).apply {
            setImageDrawable(drawerIconDrawable("update", Color.rgb(83, 137, 205)))
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
        }
        updateRow.addView(updateIcon, LinearLayout.LayoutParams(drawerDp(20), drawerDp(20)))
        updateRow.addView(label("Apps Update Now", 14f, Color.rgb(48, 75, 112), true).apply {
            setPadding(drawerDp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        updateRow.setOnClickListener {
            menuDialog?.dismiss()
            checkForAppUpdate(showNoUpdateMessage = true)
        }
        menuList.addView(updateRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4 })

        menuScroll.addView(menuList)
        drawer.addView(menuScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "2.2"
        } catch (_: Exception) { "2.2" }
        val footer = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(drawerDp(12), drawerDp(12), drawerDp(12), drawerDp(12))
            setBackgroundColor(Color.rgb(238, 240, 248))
        }
        footer.addView(label(appText("Version") + " $versionName", 10f, Color.rgb(150, 160, 175), false))
        drawer.addView(footer)

        menuDialog = Dialog(this@MainActivity)
        menuDialog?.setContentView(drawer)
        menuDialog?.setCanceledOnTouchOutside(true)
        menuDialog?.setCancelable(true)
        menuDialog?.setOnDismissListener { menuDialog = null }
        menuDialog?.show()
        menuDialog?.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.LEFT or Gravity.TOP)
            // The approved preview is a true full-screen sidebar, not a 240dp drawer.
            setLayout(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT
            )
            attributes = attributes.apply {
                dimAmount = 0.38f
                windowAnimations = android.R.style.Animation_Activity
            }
        }
    }
}
header.setPadding(headerDp(14), headerDp(9), headerDp(14), headerDp(9))
header.setBackgroundColor(white)

header.addView(menuButton, LinearLayout.LayoutParams(
    headerDp(36), headerDp(36)
).apply { marginEnd = headerDp(5) })

val titleBox = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}
val brandLogo = ImageView(this).apply {
    setImageResource(R.drawable.ic_launcher)
    scaleType = ImageView.ScaleType.FIT_CENTER
}
titleBox.addView(brandLogo, LinearLayout.LayoutParams(headerDp(30), headerDp(30)))
val brandText = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(headerDp(6), 0, 0, 0)
}
brandText.addView(label("Ali Jobmate", 16f, ink, true))
titleBox.addView(brandText, LinearLayout.LayoutParams(0, -2, 1f))
header.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))

// Language stays immediately to the left of the notification bell.
val languageSwitch = TextView(this).apply {
    text = if ((prefs.getString("app_language", "bn") ?: "bn") == "bn") "English" else "বাংলা"
    textSize = 11f
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(Color.rgb(49, 94, 170))
    gravity = Gravity.CENTER
    minWidth = headerDp(48)
    setPadding(headerDp(7), headerDp(7), headerDp(7), headerDp(7))
    background = rounded(Color.rgb(238, 244, 255), 10)
    isClickable = true
    isFocusable = true
    contentDescription = appText("Change language")
    setOnClickListener {
        val currentLanguage = prefs.getString("app_language", "bn") ?: "bn"
        val nextLanguage = if (currentLanguage == "en") "bn" else "en"
        prefs.edit()
            .putString("app_language", nextLanguage)
            .putString("language_restore_page", currentPage)
            .apply()
        menuDialog?.dismiss()
        recreate()
    }
}
header.addView(languageSwitch, LinearLayout.LayoutParams(-2, headerDp(34)).apply {
    marginStart = headerDp(5)
})

val notificationButton = ImageView(this).apply {
    setImageDrawable(drawerIconDrawable("bell", Color.rgb(49, 94, 170)))
    scaleType = ImageView.ScaleType.FIT_CENTER
    contentDescription = appText("Notifications")
    setPadding(headerDp(8), headerDp(8), headerDp(8), headerDp(8))
    background = rounded(Color.rgb(255, 240, 239), 11)
    isClickable = true
    isFocusable = true
    setOnClickListener { showPage("Notices") }
}
header.addView(notificationButton, LinearLayout.LayoutParams(
    headerDp(38), headerDp(38)
).apply { marginStart = headerDp(5) })

root.addView(header)

        val scroll = ScrollView(this).apply {
            // Notice Center actions stay at the top; the notice list scrolls below them.
            isFillViewport = false
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 18, 16, 20)
        }

        scroll.addView(
            content,
            android.widget.FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val swipeRefresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(navy, navyLight)
            setOnRefreshListener {
                if (page == "Job Circulars") {
                    loadJobCirculars(true)
                    isRefreshing = false
                } else if (page == "Notices") {
                    NoticeWorker.checkNow(this@MainActivity)
                    dashboardNoticeHandler.postDelayed({
                        isRefreshing = false
                        if (currentPage == "Notices") showPage("Notices")
                    }, 3000L)
                } else if (auth.currentUser != null && auth.currentUser?.isEmailVerified == true) {
                    syncCloudData {
                        isRefreshing = false
                        showPage(page)
                    }
                } else {
                    isRefreshing = false
                    showPage(page)
                }
            }
        }
        swipeRefresh.addView(
            scroll,
            android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            swipeRefresh,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        when (page) {
            "Home" -> showHome()
            "Settings" -> showSettings()
            "Profile" -> showProfile()
            "Congratulations" -> showCongratulations()
            "Jobs" -> showJobs()
            "Saved" -> showSaved()
            "Job Circulars" -> showJobCirculars()
            "Circular Details" -> showCircularDetails()
            "Notices" -> showNotices()
            "Exam Schedule" -> showExamSchedule()
            "Calendar" -> showCalendar()
            "Results" -> showResults()
            "Job Builder" -> showJobBuilder()
            "About" -> showAbout()
        }

        root.addView(bottomNavigation())
        setContentView(root)
    }

    // --------------------------------------------------
    // HOME DASHBOARD
    // --------------------------------------------------

    
private fun showAgeCheck(preselectedDate: String? = null) {
    content.removeAllViews()
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    header.addView(button("‹ Back") { showPage("Home") })
    header.addView(label("বয়স ও যোগ্যতা যাচাই", 18f, navy, true).apply {
        setPadding((12 * resources.displayMetrics.density).toInt(), 0, 0, 0)
    })
    content.addView(header)
    paragraph("প্রোফাইলে সংরক্ষিত জন্মতারিখ দিয়ে সার্কুলারের বয়স গণনার নির্দিষ্ট তারিখ অনুযায়ী বয়স হিসাব করুন।")

    val dob = profile().optString("dob").trim()
    val card = verticalCard().apply {
        setPadding((16 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt())
        background = rounded(Color.WHITE, 16).apply {
            setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(221, 231, 245))
        }
    }
    card.addView(label("জন্মতারিখ", 12f, muted, true))
    card.addView(label(if (dob.isBlank()) "প্রোফাইলে জন্মতারিখ দেওয়া নেই" else dob, 16f, ink, true))
    if (dob.isBlank()) {
        card.addView(button("প্রোফাইলে জন্মতারিখ যোগ করুন") { showPage("Profile") })
    }

    val referenceDate = editField("").apply {
        hint = appText("বয়স গণনার তারিখ (dd-MM-yyyy)")
        setSingleLine(true)
        val chosenDate = preselectedDate?.let { JobCircularFilters.parseCircularDate(it) }
        setText(chosenDate?.let { java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US).format(it) }
            ?: java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date()))
    }
    val generalLimitField = editField("").apply {
        hint = appText("সাধারণ বয়সসীমা (ডিফল্ট ৩০)")
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setText(prefs.getInt("general_age_limit", 30).toString())
    }
    val quotaLimitField = editField("").apply {
        hint = appText("কোটা বয়সসীমা (ডিফল্ট ৩২)")
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setText(prefs.getInt("quota_age_limit", 32).toString())
    }
    val quotaEligible = CheckBox(this).apply {
        text = appText("আমি বয়স ছাড় সুবিধার কোটার অন্তর্ভুক্ত")
        setTextColor(ink)
        isChecked = prefs.getBoolean("age_quota_eligible", false)
        setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("age_quota_eligible", checked).apply()
        }
    }
    val minimumAge = editField("").apply {
        hint = appText("সর্বনিম্ন বয়স (ঐচ্ছিক)")
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
    }
    val maximumAge = editField("").apply {
        hint = appText("সর্বোচ্চ বয়স (ঐচ্ছিক)")
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
    }
    val requiredEducation = editField("").apply {
        hint = appText("এসএসসি / এইচএসসি / স্নাতক / স্নাতকোত্তর (ঐচ্ছিক)")
        setSingleLine(true)
    }
    val requiredSubject = editField("").apply {
        hint = appText("বিভাগ / বিষয় (ঐচ্ছিক)")
        setSingleLine(true)
    }
    fun addField(title: String, field: EditText) {
        card.addView(label(title, 12f, muted, true).apply { setPadding(0, (10 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt()) })
        card.addView(field)
    }
    addField("বিজ্ঞপ্তিতে উল্লেখিত বয়স গণনার তারিখ", referenceDate)
    addField("সাধারণ বয়সসীমা", generalLimitField)
    addField("কোটা বয়সসীমা", quotaLimitField)
    card.addView(quotaEligible)
    addField("সর্বনিম্ন বয়স", minimumAge)
    addField("সর্বোচ্চ বয়স", maximumAge)
    addField("সর্বনিম্ন শিক্ষাগত যোগ্যতা", requiredEducation)
    addField("বিভাগ / বিষয় (ঐচ্ছিক)", requiredSubject)

    val result = label("তারিখ ও বয়সের সীমা দিয়ে হিসাব করুন।", 14f, ink, true).apply {
        setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
    }
    card.addView(button("বয়স হিসাব করুন") {
        val birthDate = JobCircularFilters.parseCircularDate(dob)
        val onDate = JobCircularFilters.parseCircularDate(referenceDate.text.toString().trim())
        if (birthDate == null) {
            toast("প্রোফাইলে সঠিক জন্মতারিখ যোগ করুন।")
            return@button
        }
        if (onDate == null) {
            toast("বয়স গণনার তারিখ dd-MM-yyyy ফরম্যাটে লিখুন।")
            return@button
        }
        val age = AgeCalculator.calculate(birthDate, onDate)
        if (age == null) {
            toast("বয়স গণনার তারিখ জন্মতারিখের আগে হতে পারবে না।")
            return@button
        }
        val generalLimit = generalLimitField.text.toString().trim().toIntOrNull()
        val quotaLimit = quotaLimitField.text.toString().trim().toIntOrNull()
        if (generalLimit == null || quotaLimit == null || generalLimit <= 0 || quotaLimit <= 0) {
            toast("সাধারণ ও কোটা বয়সসীমা সঠিকভাবে দিন।")
            return@button
        }
        prefs.edit().putInt("general_age_limit", generalLimit)
            .putInt("quota_age_limit", quotaLimit)
            .putBoolean("age_quota_eligible", quotaEligible.isChecked).apply()
        val min = minimumAge.text.toString().trim().toIntOrNull()
        val max = maximumAge.text.toString().trim().toIntOrNull()
        if ((min != null && min < 0) || (max != null && max < 0) || (min != null && max != null && min > max)) {
            toast("সর্বনিম্ন ও সর্বোচ্চ বয়সের সীমা সঠিকভাবে দিন।")
            return@button
        }
        val ageText = "বয়স: ${age.years} বছর, ${age.months} মাস, ${age.days} দিন"
        val eligibility = AgeCalculator.isWithinAgeLimit(age, min, max)
        val educationRecords = profile().optJSONArray("education") ?: JSONArray()
        val qualification = AgeCalculator.meetsMinimumEducation(
            educationRecords,
            requiredEducation.text.toString(),
            requiredSubject.text.toString()
        )
        val ageOutcome = when (eligibility) {
            true -> "\nবয়স: দেওয়া সীমার মধ্যে আছেন।"
            false -> "\nবয়স: দেওয়া সীমার বাইরে আছেন।"
            null -> "\nবয়সসীমা দেওয়া হয়নি।"
        }
        val qualificationOutcome = when {
            requiredEducation.text.isBlank() -> "\nশিক্ষাগত যোগ্যতার শর্ত দেওয়া হয়নি।"
            qualification == true -> "\nশিক্ষাগত যোগ্যতা: প্রোফাইলের তথ্য অনুযায়ী মিলে গেছে।"
            qualification == false -> "\nশিক্ষাগত যোগ্যতা: প্রোফাইলের তথ্য অনুযায়ী মেলেনি।"
            else -> "\nশিক্ষাগত যোগ্যতা: প্রোফাইলের তথ্য অসম্পূর্ণ বা শর্তটি বোঝা যায়নি; হাতে যাচাই করুন।"
        }
        val generalEligible = AgeCalculator.isWithinAgeLimit(age, null, generalLimit)
        val quotaEligibleResult = AgeCalculator.isWithinAgeLimit(age, null, quotaLimit)
        val standardText = if (generalEligible == true) "যোগ্য" else "অযোগ্য"
        val quotaText = if (quotaEligibleResult == true) "যোগ্য" else "অযোগ্য"
        result.text = ageText + ageOutcome +
            "\nসাধারণ বয়সসীমা ($generalLimit): $standardText" +
            "\nকোটা বয়সসীমা ($quotaLimit): $quotaText" + qualificationOutcome
        result.setTextColor(if (eligibility == false || qualification == false) Color.rgb(180, 55, 55) else Color.rgb(28, 110, 72))
    })
    card.addView(result)
    content.addView(card)
}

private fun showHome() {
    content.removeAllViews()
    val p = profile()
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = when {
        hour in 5..11 -> "Good Morning 👋"
        hour in 12..16 -> "Good Afternoon 👋"
        hour in 17..20 -> "Good Evening 👋"
        else -> "Good Night 👋"
    }
    val greetingCard = verticalCard().apply {
        setPadding((16 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(238, 244, 255), 16)
    }
    greetingCard.addView(label(greeting, 21f, ink, true).apply {
        maxLines = 1
        includeFontPadding = false
    })
    val name = p.optString("name").trim()
    if (name.isNotBlank()) greetingCard.addView(label(name, 14f, muted, true))
    greetingCard.addView(label("Find • Apply • Track", 11f, muted, false))
    content.addView(greetingCard)

    val circulars = try { JSONArray(prefs.getString("job_circulars_cache", "[]")) } catch (_: Exception) { JSONArray() }

    val searchCard = verticalCard().apply {
        setPadding((15 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (15 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(238, 244, 255), 16)
    }
    val searchTitle = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    searchTitle.addView(ImageView(this).apply {
        setImageDrawable(drawerIconDrawable("jobs", navy))
        scaleType = ImageView.ScaleType.FIT_CENTER
    }, LinearLayout.LayoutParams((25 * resources.displayMetrics.density).toInt(), (25 * resources.displayMetrics.density).toInt()))
    searchTitle.addView(label("চাকরির সার্কুলার খুঁজুন", 16f, ink, true).apply {
        setPadding((8 * resources.displayMetrics.density).toInt(), 0, 0, 0)
    })
    searchCard.addView(searchTitle)
    searchCard.addView(label("সরকারি, বেসরকারি ও অন্যান্য নিয়োগ বিজ্ঞপ্তি", 12f, muted, false).apply {
        setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
    })
    val searchButton = TextView(this).apply {
        text = appText("চাকরির সার্কুলার দেখুন  →")
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding((12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(49, 94, 170), 10)
        isClickable = true
        isFocusable = true
        setOnClickListener { showPage("Job Circulars") }
    }
    searchCard.addView(searchButton, LinearLayout.LayoutParams(-1, (42 * resources.displayMetrics.density).toInt()))
    content.addView(searchCard)

    val quickHeading = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    quickHeading.addView(label("Quick Access", 17f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
    content.addView(quickHeading)

    val shortcuts = listOf(
        Triple("jobs", "Job Circular", "Job Circulars"),
        Triple("saved", "Saved Jobs", "Saved"),
        Triple("calculator", "Age Check", "Age Check"),
        Triple("bell", "Notices", "Notices")
    )
    shortcuts.chunked(2).forEach { group ->
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        group.forEach { item ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((13 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt())
                background = rounded(Color.WHITE, 13).apply {
                    setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(225, 233, 245))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    when (item.third) {
                        "Age Check" -> showAgeCheck()
                        "Saved" -> { savedInitialTab = "saved"; showPage("Saved") }
                        else -> showPage(item.third)
                    }
                }
                addView(ImageView(this@MainActivity).apply {
                    setImageDrawable(drawerIconDrawable(item.first, navy))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams((25 * resources.displayMetrics.density).toInt(), (25 * resources.displayMetrics.density).toInt()))
                addView(label(item.second, 12f, ink, true).apply {
                    setPadding(0, (7 * resources.displayMetrics.density).toInt(), 0, 0)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            row.addView(tile, LinearLayout.LayoutParams(0, (82 * resources.displayMetrics.density).toInt(), 1f).apply {
                if (item != group.first()) marginStart = (5 * resources.displayMetrics.density).toInt()
                if (item != group.last()) marginEnd = (5 * resources.displayMetrics.density).toInt()
            })
        }
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * resources.displayMetrics.density).toInt() })
    }

    val latestHeader = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    latestHeader.addView(label("Latest Job Circulars", 17f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
    latestHeader.addView(label("See All  ›", 12f, navy, true).apply {
        setPadding((8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
        isClickable = true
        setOnClickListener { showPage("Job Circulars") }
    })
    content.addView(latestHeader)

    val latestContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    var shown = 0
    for (i in circulars.length() - 1 downTo 0) {
        if (shown >= 3) break
        val item = circulars.optJSONObject(i) ?: continue
        val deadline = item.optString("applyDeadline").trim()
        if (!isApplicationDeadlineActive(item.optString("applyDeadline"))) continue
        val openingDate = item.optString("applyStartDate")
        val notStarted = openingDate.isNotBlank() && (parseCircularDate(openingDate)?.after(Date()) == true)
        val title = listOf("title", "jobTitle", "postTitle", "designation", "post", "position", "name")
            .map { item.optString(it).trim() }
            .firstOrNull { it.isNotBlank() }
            ?: "চাকরির শিরোনাম পাওয়া যায়নি"

        val card = verticalCard().apply {
            setPadding((12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt())
            background = rounded(Color.WHITE, 13).apply {
                setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(225, 233, 245))
            }
        }
        card.addView(label(title, 14f, ink, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        meta.addView(label(if (notStarted) "আবেদন শুরুর অপেক্ষায়" else "চলমান", 11f, Color.rgb(35, 133, 87), true), LinearLayout.LayoutParams(0, -2, 1f))
        meta.addView(label((if (notStarted) "শুরু: $openingDate • " else "") + "শেষ: $deadline", 10f, muted, false).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.END
        })
        card.addView(meta)
        val applyButton = TextView(this).apply {
            text = appText("Details & Apply ↗")
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(49, 94, 170))
            background = rounded(Color.rgb(238, 244, 255), 9)
            setPadding((10 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { openCircularDetails(item, "Home") }
        }
        card.addView(applyButton, LinearLayout.LayoutParams(-1, (36 * resources.displayMetrics.density).toInt()).apply { topMargin = (7 * resources.displayMetrics.density).toInt() })
        latestContainer.addView(card)
        shown++
    }
    if (shown == 0) {
        latestContainer.addView(label(
            "এখনো কোনো চলমান সার্কুলার পাওয়া যায়নি।",
            12f, muted, false
        ).apply { setPadding(0, (5 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt()) })
    }
    content.addView(latestContainer)

    val noticeCard = verticalCard().apply {
        setPadding((13 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt())
        background = rounded(Color.rgb(246, 248, 251), 13)
        isClickable = true
        isFocusable = true
        setOnClickListener { showPage("Notices") }
    }
    val noticeHeading = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    noticeHeading.addView(label("গুরুত্বপূর্ণ নোটিশ", 15f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
    noticeHeading.addView(label("সব দেখুন  →", 11f, navy, true))
    noticeCard.addView(noticeHeading)
    noticeCard.addView(label("আপনার সংরক্ষিত চাকরির নতুন নোটিশ এখানে দেখা যাবে।", 11f, muted, false).apply {
        setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, 0)
    })
    content.addView(noticeCard)
}

    private fun checkForAppUpdate(showNoUpdateMessage: Boolean) {
        Thread {
            var latestVersion = ""
            var downloadUrl = ""
            var mandatory = false
            var releaseNotes = ""
            try {
                val connection = (URL("https://api.github.com/repos/alibd011/AliJobTrackerAndroid/releases/latest").openConnection() as HttpURLConnection)
                connection.requestMethod = "GET"
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "ALI-JOBMATE-Android")
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val release = JSONObject(response)
                latestVersion = release.optString("tag_name", "").removePrefix("v")
                releaseNotes = release.optString("body", "")
                mandatory = releaseNotes.contains("[mandatory]", true) ||
                    releaseNotes.contains("mandatory=true", true)
                val assets = release.optJSONArray("assets") ?: JSONArray()
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", true)) {
                        downloadUrl = asset.optString("browser_download_url", "")
                        break
                    }
                }
            } catch (_: Exception) {
                // No published release or network unavailable: keep the app quiet.
            }

            runOnUiThread {
                if (latestVersion.isBlank() || downloadUrl.isBlank()) {
                    if (showNoUpdateMessage) toast("No update available.")
                    return@runOnUiThread
                }
                val currentVersion = try {
                    packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                } catch (_: Exception) { "0" }
                if (!isNewerVersion(latestVersion, currentVersion)) {
                    if (showNoUpdateMessage) toast("Your app is up to date.")
                    return@runOnUiThread
                }
                if (updateDialogShowing || isFinishing) return@runOnUiThread
                updateDialogShowing = true
                val message = releaseNotes.substringBefore("\n\n").ifBlank {
                    "A new version of Ali Jobmate is available."
                }
                val dialog = AlertDialog.Builder(this)
                    .setTitle("Ali Jobmate Update")
                    .setMessage("${appText("Version")} $latestVersion ${appText("is available.")}\n\n$message")
                    .setPositiveButton("Update Now") { _, _ ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
                        } catch (_: Exception) {
                            toast("Unable to open the download link.")
                        }
                        updateDialogShowing = false
                    }
                    .setCancelable(!mandatory)
                    .create()
                if (!mandatory) {
                    dialog.setButton(AlertDialog.BUTTON_NEGATIVE, "×") { d, _ -> d.dismiss() }
                }
                dialog.setOnDismissListener { updateDialogShowing = false }
                dialog.show()
                dialog.setCancelable(!mandatory)
                dialog.setCanceledOnTouchOutside(!mandatory)
            }
        }.start()
    }

    private fun isNewerVersion(latest: String, current: String): Boolean {
        val latestParts = latest.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        val currentParts = current.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        val count = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until count) {
            val a = latestParts.getOrElse(i) { 0 }
            val b = currentParts.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    // --------------------------------------------------
    // ABOUT
    // --------------------------------------------------

    private fun showSettings() {
        heading("সেটিংস")
        paragraph("অ্যাপের প্রদর্শন ও নোটিফিকেশন পছন্দ নিয়ন্ত্রণ করুন।")
        val appearance = verticalCard().apply {
            setPadding(16, 16, 16, 16)
            background = rounded(white, 18)
        }
        appearance.addView(label("ডার্ক মোড", 16f, ink, true))
        appearance.addView(label("কম আলোতে আরামদায়ক গাঢ় রঙের থিম ব্যবহার করুন।", 12f, muted, false))
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(label("ডার্ক মোড চালু", 14f, ink, false), LinearLayout.LayoutParams(0, -2, 1f))
        val darkSwitch = Switch(this).apply {
            isChecked = isDarkMode
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean("dark_mode", enabled).apply()
                showPage("Settings")
                toast(if (enabled) "ডার্ক মোড চালু হয়েছে" else "লাইট মোড চালু হয়েছে")
            }
        }
        toggleRow.addView(darkSwitch)
        appearance.addView(toggleRow)
        content.addView(appearance)

        val security = verticalCard().apply {
            setPadding(16, 14, 16, 14)
            background = rounded(white, 18)
        }
        security.addView(label("অ্যাকাউন্ট ও নিরাপত্তা", 15f, ink, true))
        security.addView(label("অ্যাপের সংরক্ষিত স্থানীয় তথ্য Android Keystore-সুরক্ষিত এনক্রিপ্টেড স্টোরেজে রাখা হয়।", 12f, muted, false))
        val lockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lockRow.addView(label("অ্যাপ লক (PIN)", 14f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        val lockSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean("app_lock_enabled", false)
        }
        lockSwitch.setOnCheckedChangeListener { _, enabled ->
            if (enabled) showPinSetupDialog(lockSwitch) else showPinDisableDialog(lockSwitch)
        }
        lockRow.addView(lockSwitch)
        security.addView(lockRow)
        security.addView(label("ডিফল্টে বন্ধ। চালু করলে অ্যাপ খুলতে PIN লাগবে। PIN এনক্রিপ্টেড স্টোরেজে hash আকারে থাকে।", 11f, muted, false))
        content.addView(security)

        val soundSettings = verticalCard().apply {
            setPadding(16, 14, 16, 14)
            background = rounded(white, 18)
        }
        soundSettings.addView(label(appText("Sound & Vibration Settings"), 15f, ink, true))
        soundSettings.addView(label(appText("Choose notice alert sound and vibration preferences."), 12f, muted, false))
        soundSettings.addView(button(appText("Sound & Vibration Settings")) {
            showNotificationSettings()
        })
        content.addView(soundSettings)

        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
            content.addView(button("লগইন / অ্যাকাউন্ট তৈরি") { showLogin() })
        }
    }

    private fun deleteMyAccount() {
        val user = auth.currentUser ?: run { toast("আগে লগইন করুন।"); return }
        val providers = user.providerData.map { it.providerId }.toSet()
        if ("password" in providers) {
            val email = user.email
            if (email.isNullOrBlank()) {
                toast("এই অ্যাকাউন্টের ইমেইল পাওয়া যায়নি।")
                return
            }
            val password = authField("🔒", "বর্তমান পাসওয়ার্ড").apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(22, 8, 22, 4)
                addView(password)
            }
            val dialog = AlertDialog.Builder(this).setTitle("পরিচয় নিশ্চিত করুন")
                .setMessage("অ্যাকাউন্ট মুছতে আপনার বর্তমান পাসওয়ার্ড দিন।")
                .setView(panel).setNegativeButton("বাতিল", null)
                .setPositiveButton("যাচাই করুন", null).create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (password.text.isNullOrBlank()) {
                        toast("পাসওয়ার্ড লিখুন।")
                    } else {
                        val credential = com.google.firebase.auth.EmailAuthProvider.getCredential(email, password.text.toString())
                        user.reauthenticate(credential)
                            .addOnSuccessListener {
                                dialog.dismiss()
                                deleteAccountCloudDataAndUser(user)
                            }
                            .addOnFailureListener { toast("পাসওয়ার্ড সঠিক নয়। আবার চেষ্টা করুন।") }
                    }
                }
            }
            dialog.show()
        } else if ("google.com" in providers) {
            startGoogleReauthForDelete()
        } else {
            toast("এই লগইন পদ্ধতির জন্য পুনরায় যাচাই সমর্থিত নয়।")
        }
    }

    private fun startGoogleReauthForDelete() {
        val webClientIdResource = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (webClientIdResource == 0) {
            toast("Google পুনরায় যাচাইয়ের সেটআপ পাওয়া যায়নি।")
            return
        }
        try {
            val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .requestIdToken(getString(webClientIdResource))
                .build()
            startActivityForResult(
                GoogleSignIn.getClient(this, options).signInIntent,
                googleDeleteReauthRequestCode
            )
        } catch (e: Exception) {
            toast(e.message ?: "Google পুনরায় যাচাই শুরু করা যায়নি।")
        }
    }

    private fun finishGoogleReauthForDelete(data: Intent?) {
        try {
            val account = GoogleSignIn.getSignedInAccountFromIntent(data)
                .getResult(ApiException::class.java)
            val idToken = account.idToken
            if (idToken.isNullOrBlank()) {
                toast("Google ID token পাওয়া যায়নি।")
                return
            }
            val user = auth.currentUser ?: run { toast("আবার লগইন করুন।"); return }
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            user.reauthenticate(credential)
                .addOnSuccessListener { deleteAccountCloudDataAndUser(user) }
                .addOnFailureListener { toast("Google পরিচয় যাচাই হয়নি। আবার চেষ্টা করুন।") }
        } catch (e: ApiException) {
            if (e.statusCode == 12501) toast("Google যাচাই বাতিল হয়েছে।")
            else toast(appText("Google যাচাই ব্যর্থ (") + e.statusCode + ").")
        } catch (e: Exception) {
            toast(e.message ?: "Google যাচাই ব্যর্থ হয়েছে।")
        }
    }

    private fun deleteAccountCloudDataAndUser(user: com.google.firebase.auth.FirebaseUser) {
        val uid = user.uid
        val userDoc = db.collection("users").document(uid)
        val privateDocs = userDoc.collection("private")
        val batch = db.batch()
        listOf("data", "applications", "media_photo", "media_signature").forEach { id ->
            batch.delete(privateDocs.document(id))
        }
        batch.delete(userDoc)
        batch.commit().addOnSuccessListener {
            user.delete().addOnSuccessListener {
                auth.signOut()
                prefs.edit().clear().apply()
                showPage("Home")
                toast("আপনার অ্যাকাউন্ট মুছে ফেলা হয়েছে।")
            }.addOnFailureListener {
                toast("অ্যাকাউন্ট মুছতে আবার লগইন করে চেষ্টা করুন।")
            }
        }.addOnFailureListener { toast("ক্লাউড ডেটা মুছতে সমস্যা হয়েছে। আবার চেষ্টা করুন।") }
    }

    private fun pinHash(pin: String, salt: ByteArray): String {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120000, 256)
        val algorithm = if (Build.VERSION.SDK_INT >= 26) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        val bytes = javax.crypto.SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded
        spec.clearPassword()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun isValidPin(pin: String): Boolean {
        val saltText = prefs.getString("app_lock_salt", null) ?: return false
        val savedHash = prefs.getString("app_lock_hash", null) ?: return false
        return try {
            val salt = Base64.decode(saltText, Base64.DEFAULT)
            val actual = pinHash(pin, salt)
            java.security.MessageDigest.isEqual(
                actual.toByteArray(Charsets.UTF_8), savedHash.toByteArray(Charsets.UTF_8)
            )
        } catch (_: Exception) { false }
    }

    private fun showPinSetupDialog(lockSwitch: Switch) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 8, 22, 4)
        }
        val first = authField("•", "৪-৮ সংখ্যার PIN").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val second = authField("•", "PIN আবার লিখুন").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        panel.addView(first)
        panel.addView(second)
        val dialog = AlertDialog.Builder(this).setTitle("অ্যাপ লক চালু করুন")
            .setMessage("একটি PIN সেট করুন। PIN ভুলে গেলে অ্যাপের ডেটা মুছে পুনরায় সেটআপ করতে হবে।")
            .setView(panel).setNegativeButton("বাতিল") { _, _ -> showPage("Settings") }
            .setPositiveButton("চালু করুন", null).create()
        dialog.setOnCancelListener { showPage("Settings") }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = first.text.toString()
                if (!pin.matches(Regex("\\d{4,8}"))) {
                    toast("PIN ৪ থেকে ৮ সংখ্যার হতে হবে।")
                } else if (pin != second.text.toString()) {
                    toast("দুটি PIN এক হয়নি।")
                } else {
                    val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
                    prefs.edit().putString("app_lock_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                        .putString("app_lock_hash", pinHash(pin, salt))
                        .putBoolean("app_lock_enabled", true).apply()
                    appLockAuthenticated = true
                    lockSwitch.isChecked = true
                    dialog.dismiss()
                    toast("অ্যাপ লক চালু হয়েছে।")
                }
            }
        }
        dialog.show()
    }

    private fun showPinDisableDialog(lockSwitch: Switch) {
        val pinInput = authField("•", "বর্তমান PIN লিখুন").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val dialog = AlertDialog.Builder(this).setTitle("অ্যাপ লক বন্ধ করুন")
             .setView(pinInput).setNegativeButton("বাতিল") { _, _ -> showPage("Settings") }
            .setPositiveButton("বন্ধ করুন", null).create()
        dialog.setOnCancelListener { showPage("Settings") }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!isValidPin(pinInput.text.toString())) {
                    toast("PIN সঠিক নয়।")
                } else {
                    prefs.edit().remove("app_lock_salt").remove("app_lock_hash")
                        .putBoolean("app_lock_enabled", false).apply()
                    appLockAuthenticated = true
                    lockSwitch.isChecked = false
                    dialog.dismiss()
                    toast("অ্যাপ লক বন্ধ হয়েছে।")
                }
            }
        }
        dialog.show()
    }

    private fun showAppUnlockDialog() {
        if (appLockPromptVisible || isFinishing) return
        appLockPromptVisible = true
        val pinInput = authField("•", "PIN লিখুন").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val dialog = AlertDialog.Builder(this).setTitle("Ali Jobmate লক")
            .setMessage("অ্যাপ ব্যবহার করতে আপনার PIN লিখুন।")
            .setView(pinInput).setCancelable(false)
            .setPositiveButton("আনলক", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (isValidPin(pinInput.text.toString())) {
                    appLockAuthenticated = true
                    appLockPromptVisible = false
                    dialog.dismiss()
                } else {
                    toast("PIN সঠিক নয়। আবার চেষ্টা করুন।")
                    pinInput.text.clear()
                }
            }
        }
        dialog.setOnDismissListener { appLockPromptVisible = false }
        dialog.show()
    }

    private fun showAbout() {
        heading("About Ali Jobmate")
        paragraph("Ali Jobmate helps you organize job applications, track notices and prepare for your career.")

        val card = verticalCard()
        card.addView(centerLabel("Ali Jobmate", 23f, navy, true))
        card.addView(centerLabel("Find • Apply • Track", 15f, ink, true))
        card.addView(centerLabel("Keep your profile and application details together, view job-related notices, and use Job Builder tools.", 14f, muted, false))
        content.addView(card)
    }

    // --------------------------------------------------
    // BOTTOM NAVIGATION
    // --------------------------------------------------

    private fun bottomNavigation(): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((7 * resources.displayMetrics.density).toInt(), (6 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (6 * resources.displayMetrics.density).toInt())
            background = GradientDrawable().apply {
                setColor(white)
                cornerRadius = (22 * resources.displayMetrics.density).toInt().toFloat()
                setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), if (isDarkMode) Color.rgb(66, 67, 91) else Color.rgb(226, 234, 246))
            }
            elevation = (8 * resources.displayMetrics.density).toInt().toFloat()
        }
        data class NavItem(val page: String, val icon: String, val title: String, val active: Boolean)
        val pages = listOf(
            NavItem("Home", "🏠", "হোম", currentPage == "Home"),
            NavItem("Job Circulars", "💼", "চাকরি", currentPage == "Job Circulars"),
            NavItem("Saved", "🔖", "সেভড", currentPage == "Saved"),
            NavItem("Notices", "🔔", "নোটিশ", currentPage == "Notices"),
            NavItem("Profile", "👤", "প্রোফাইল", currentPage == "Profile")
        )
        pages.forEach { entry ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding((3 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (3 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt())
                background = if (entry.active) rounded(
                    if (isDarkMode) Color.rgb(70, 76, 126) else Color.rgb(23, 61, 112), 16
                ) else rounded(Color.TRANSPARENT, 16)
                isClickable = true
                isFocusable = true
                setOnClickListener { showPage(entry.page) }
            }
            item.addView(TextView(this).apply {
                text = entry.icon
                textSize = 19f
                includeFontPadding = false
                gravity = Gravity.CENTER
                contentDescription = appText(entry.title)
                isClickable = false
            }, LinearLayout.LayoutParams(-1, (24 * resources.displayMetrics.density).toInt()))
            item.addView(TextView(this).apply {
                text = appText(entry.title)
                textSize = 10f
                maxLines = 1
                includeFontPadding = false
                gravity = Gravity.CENTER
                typeface = if (entry.active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (entry.active) Color.WHITE else muted)
                setPadding(0, (3 * resources.displayMetrics.density).toInt(), 0, 0)
                isClickable = false
            }, LinearLayout.LayoutParams(-1, -2))
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = (2 * resources.displayMetrics.density).toInt()
                marginEnd = (2 * resources.displayMetrics.density).toInt()
            })
        }
        return nav
    }

    // --------------------------------------------------
    // PROFILE
    // --------------------------------------------------

    private fun showStudentVerification(p: JSONObject) {
        content.removeAllViews()
        content.setPadding(0, 0, 0, 0)
        val portalTitle = label("Official Education Board Result Portal", 16f, navy, true).apply {
            setPadding(16, 12, 16, 6)
        }
        content.addView(portalTitle)
        content.addView(label(
            "Select SSC, your examination year and Individual Result. Enter Roll, Registration and CAPTCHA, then Submit. Keep this page open while the result loads.",
            12f, muted, false
        ).apply { setPadding(16, 0, 16, 10) })

        val browser = WebView(this)
        webView?.destroy()
        webView = browser
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        browser.settings.databaseEnabled = true
        browser.settings.loadsImagesAutomatically = true
        browser.settings.blockNetworkImage = false
        browser.settings.useWideViewPort = true
        browser.settings.loadWithOverviewMode = true
        browser.settings.setSupportZoom(true)
        browser.settings.builtInZoomControls = true
        browser.settings.displayZoomControls = false
        browser.settings.javaScriptCanOpenWindowsAutomatically = false
        browser.settings.setSupportMultipleWindows(false)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, true)
        browser.addJavascriptInterface(EducationResultBridge(), "AliJobmateResult")
        browser.webChromeClient = WebChromeClient()
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                val host = request?.url?.host?.lowercase(Locale.ROOT) ?: return true
                return !(host == "educationboardresults.gov.bd" ||
                    host.endsWith(".educationboardresults.gov.bd"))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val host = Uri.parse(url ?: "").host?.lowercase(Locale.ROOT) ?: return
                if (host != "educationboardresults.gov.bd" &&
                    !host.endsWith(".educationboardresults.gov.bd")) return
                val monitorScript = """
                    (function() {
                      if (window.__aliJobmateObserver) return;
                      window.__aliJobmateObserver = true;
                      var last = '';
                      function report() {
                        try {
                          var body = document.body ? document.body.innerText : '';
                          var rows = Array.from(document.querySelectorAll('table tr')).map(function(r) {
                            return Array.from(r.querySelectorAll('th,td')).map(function(c) {
                              return (c.innerText || c.textContent || '').trim();
                            });
                          }).filter(function(r) { return r.length > 0; });
                          var controls = Array.from(document.querySelectorAll('input,select')).map(function(e) {
                            return {name:e.name || '', id:e.id || '', value:e.value || '', label:
                              (e.labels && e.labels.length ? e.labels[0].innerText : '')};
                          });
                          var payload = JSON.stringify({text:body, rows:rows, controls:controls, url:location.href});
                          if (payload !== last) {
                            last = payload;
                            AliJobmateResult.onPageContent(payload);
                          }
                        } catch(e) {}
                      }
                      report();
                      if (window.__aliJobmateTimer) clearInterval(window.__aliJobmateTimer);
                      window.__aliJobmateTimer = setInterval(report, 1200);
                      if (window.__aliJobmateMutation) window.__aliJobmateMutation.disconnect();
                      window.__aliJobmateMutation = new MutationObserver(report);
                      if (document.body) window.__aliJobmateMutation.observe(document.body, {childList:true,subtree:true,characterData:true});
                    })();
                """.trimIndent()
                view?.evaluateJavascript(monitorScript, null)
            }
        }
        content.addView(browser, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels - (210 * resources.displayMetrics.density)).toInt().coerceAtLeast(500)
        ))
        browser.loadUrl("https://www.educationboardresults.gov.bd/v2/home")
    }

    private inner class EducationResultBridge {
        @JavascriptInterface
        fun onPageContent(payload: String) {
            runOnUiThread {
                handleEducationBoardResult(payload)
            }
        }
    }

    private fun handleEducationBoardResult(payload: String) {
        // Ignore repeated DOM observer callbacks after the first successful capture.
        if (profile().optBoolean("studentVerified", false)) return
        val data = try { JSONObject(payload) } catch (_: Exception) { return }
        val pageText = data.optString("text")
        if (pageText.isBlank()) return
        val rows = data.optJSONArray("rows") ?: JSONArray()
        val resultFields = linkedMapOf<String, String>()
        fun normalizeKey(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
        fun addField(keyText: String, valueText: String) {
            val key = normalizeKey(keyText)
            val value = valueText.trim()
            if (key.isNotBlank() && value.isNotBlank() &&
                value.lowercase(Locale.ROOT) !in listOf("n/a", "na", "-", "not found")) {
                resultFields[key] = value
            }
        }
        // Education Board result pages may place several label/value pairs in one table row.
        for (i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            var j = 0
            while (j + 1 < row.length()) {
                addField(row.optString(j), row.optString(j + 1))
                j += 2
            }
        }
        // Fallback for layouts that render each label and value as separate text lines.
        val textLines = pageText.lines().map { it.trim() }.filter { it.isNotBlank() }
        for (i in 0 until textLines.size - 1) {
            val line = textLines[i].trimEnd(':', '：')
            if (normalizeKey(line) in setOf(
                    "name", "studentname", "fathername", "mothername", "roll", "rollno",
                    "rollnumber", "registration", "registrationno", "registrationnumber",
                    "gpa", "gradepointaverage", "board", "group", "year", "examination"
                )) {
                addField(line, textLines[i + 1])
            }
        }
        fun fieldValue(vararg keys: String): String =
            resultFields.entries.firstOrNull { entry -> keys.any { entry.key.contains(it) } }?.value.orEmpty()
        val resultName = fieldValue("studentname", "name")
        val resultFather = fieldValue("fathername", "father")
        val resultMother = fieldValue("mothername", "mother")
        val resultRoll = fieldValue("rollnumber", "rollno", "roll")
        val resultRegistration = fieldValue("registrationnumber", "registrationno", "registration")
        // The portal may show GPA as the value of the Result cell (GPA=4.39).
        val gpaMatch = Regex("(?i)\\bGPA\\s*[:=]\\s*([0-5](?:\\.\\d{1,2})?)").find(pageText)
        val resultGpa = fieldValue("gpa", "gradepointaverage")
            .ifBlank { gpaMatch?.groupValues?.getOrNull(1).orEmpty() }
        val resultBoard = fieldValue("board")
        val resultYear = fieldValue("year", "session")
        val resultGroup = fieldValue("group", "subject")
        val resultGender = fieldValue("gender").let {
            when {
                it.contains("male", true) && !it.contains("female", true) -> "Male"
                it.contains("female", true) -> "Female"
                else -> ""
            }
        }
        val dobMatch = Regex("(?i)\\b(\\d{2}-\\d{2}-\\d{4})\\b").find(
            resultFields.entries.firstOrNull { it.key.contains("dateofbirth") || it.key == "dob" }?.value.orEmpty()
                .ifBlank { pageText.substringAfter("Date of Birth", "").take(40) }
        )
        val resultDob = dobMatch?.groupValues?.getOrNull(1).orEmpty()
        val instituteMatch = Regex("(?im)Name\\s+of\\s+Institute\\s*[:：]?\\s*([^\\n]+)").find(pageText)
        val resultInstitute = instituteMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val hasSubjectGrades = pageText.contains("Subject-wise Grade", ignoreCase = true) ||
            pageText.contains("Subject-wise Grade/Marks", ignoreCase = true)
        // Validate the rendered official result table, not the input form. Some result
        // layouts do not repeat the submitted Roll/Registration on the result page.
        val hasResultLayout = rows.length() > 0 &&
            pageText.contains("Board", ignoreCase = true) &&
            pageText.contains("Result", ignoreCase = true) &&
            resultBoard.isNotBlank() && resultGpa.isNotBlank() &&
            resultInstitute.isNotBlank() && hasSubjectGrades
        if (!hasResultLayout) return

        val p = profile()
        val result = JSONObject().apply {
            put("rawText", pageText.take(18000))
            put("tableRows", rows)
            put("name", resultName)
            put("father", resultFather)
            put("mother", resultMother)
            put("gender", resultGender)
            put("dob", resultDob)
            put("roll", resultRoll)
            put("registration", resultRegistration)
            put("gpa", resultGpa)
            put("board", resultBoard)
            put("year", resultYear)
            put("group", resultGroup)
            put("institute", resultInstitute)
            put("capturedAt", System.currentTimeMillis())
            put("sourceUrl", data.optString("url"))
        }
        p.put("studentResultData", result)
        p.put("studentResultRaw", pageText.take(18000))
        p.put("studentResultRows", rows)
        p.put("studentResultCapturedAt", System.currentTimeMillis())
        p.put("studentVerified", true)
        p.put("studentVerifiedAt", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
        if (resultRoll.isNotBlank()) p.put("studentRoll", resultRoll)
        if (resultRegistration.isNotBlank()) p.put("studentRegistration", resultRegistration)
        if (resultBoard.isNotBlank()) p.put("studentBoard", resultBoard)
        if (resultYear.isNotBlank()) p.put("studentYear", resultYear)
        // Officially returned identity fields replace old profile values; absent fields are left untouched.
        if (resultName.isNotBlank()) p.put("name", resultName)
        if (resultFather.isNotBlank()) p.put("father", resultFather)
        if (resultMother.isNotBlank()) p.put("mother", resultMother)
        if (resultGender.isNotBlank()) p.put("gender", resultGender)
        if (resultDob.isNotBlank()) p.put("dob", resultDob)

        // Add the SSC result to the existing education list without deleting other qualifications.
        val education = p.optJSONArray("education") ?: JSONArray()
        val verifiedSsc = JSONObject().apply {
            put("degree", "SSC")
            put("institute", resultInstitute)
            put("board", resultBoard.ifBlank { p.optString("studentBoard") })
            put("subject", resultGroup)
            put("year", resultYear.ifBlank { p.optString("studentYear") })
            put("result", "GPA $resultGpa")
            put("roll", resultRoll)
            put("registration", resultRegistration)
        }
        val oldSscIndex = (0 until education.length()).firstOrNull { index ->
            education.optJSONObject(index)?.optString("degree").equals("SSC", ignoreCase = true)
        }
        if (oldSscIndex != null) education.put(oldSscIndex, verifiedSsc)
        else education.put(verifiedSsc)
        p.put("education", education)
        saveProfile(p)

        webView?.evaluateJavascript("if(window.__aliJobmateTimer) clearInterval(window.__aliJobmateTimer);", null)
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        showPage("Congratulations")
        Handler(Looper.getMainLooper()).postDelayed({
            if (currentPage == "Congratulations") showPage("Profile")
        }, 2200)
    }

    private fun showCongratulations() {
        content.gravity = Gravity.CENTER
        content.setPadding(22, 30, 22, 30)
        val card = verticalCard().apply {
            gravity = Gravity.CENTER
            setPadding(24, 34, 24, 30)
            background = rounded(Color.WHITE, 24)
            elevation = 5f
        }
        card.addView(label("✓", 58f, Color.rgb(38, 166, 111), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        })
        card.addView(label("Congratulations!", 25f, navy, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        })
        card.addView(label("অভিনন্দন!", 23f, Color.rgb(34, 133, 91), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        })
        card.addView(label("Your SSC result has been saved to your profile successfully.", 14f, muted, false).apply {
            gravity = Gravity.CENTER
        })
        content.addView(card, LinearLayout.LayoutParams(-1, -2))
        content.addView(label("Opening your Profile…", 12f, muted, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 0)
        })
    }

    private fun showProfile() {
        val p = profile()

        // Keep the profile usable without forcing an external Education Board WebView.
        // Verification is optional and is opened only when the user explicitly requests it.

        // Backfill identity fields from the official result rows already captured by
        // earlier app builds. Replace old values only when the official page supplied one.
        val savedRowsForProfile = p.optJSONArray("studentResultRows") ?: JSONArray()
        fun keyOf(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
        val officialFields = linkedMapOf<String, String>()
        for (i in 0 until savedRowsForProfile.length()) {
            val row = savedRowsForProfile.optJSONArray(i) ?: continue
            val cells = (0 until row.length()).map { row.optString(it).trim() }
                .filter { it.isNotBlank() }
            var j = 0
            while (j + 1 < cells.size) {
                val k = keyOf(cells[j].trimEnd(':', '：'))
                val v = cells[j + 1]
                if (k.isNotBlank() && v.isNotBlank()) officialFields[k] = v
                j += 2
            }
        }
        fun officialValue(vararg keys: String): String =
            officialFields.entries.firstOrNull { e -> keys.any { e.key.contains(it) } }?.value.orEmpty()
        var profileChanged = false
        fun replaceFromOfficial(profileKey: String, vararg labels: String) {
            val value = officialValue(*labels)
            if (value.isNotBlank() && p.optString(profileKey) != value) {
                p.put(profileKey, value)
                profileChanged = true
            }
        }
        replaceFromOfficial("name", "nameofstudent", "studentname", "name")
        replaceFromOfficial("father", "fathersname", "fathername", "father")
        replaceFromOfficial("mother", "mothersname", "mothername", "mother")
        replaceFromOfficial("dob", "dateofbirth", "dob")
        val officialGender = officialValue("gender")
        val normalizedGender = when {
            officialGender.equals("male", true) -> "Male"
            officialGender.equals("female", true) -> "Female"
            else -> ""
        }
        if (normalizedGender.isNotBlank() && p.optString("gender") != normalizedGender) {
            p.put("gender", normalizedGender)
            profileChanged = true
        }
        if (profileChanged) saveProfile(p)
        heading("Profile Information")

        val uploadRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        fun px(value: Int): Int = (value * resources.displayMetrics.density).toInt()

        fun uploadCard(
            title: String,
            key: String,
            requestCode: Int,
            isSignature: Boolean
        ): LinearLayout {
            val card = verticalCard().apply {
                setPadding(12, 14, 12, 12)
                background = rounded(Color.WHITE, 20).apply { setStroke(px(1), Color.rgb(220, 232, 248)) }
                gravity = Gravity.CENTER_HORIZONTAL
                elevation = px(2).toFloat()
            }
            val previewFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(if (isSignature) px(210) else px(112), if (isSignature) px(56) else px(112)).apply { bottomMargin = px(10) }
                background = rounded(Color.rgb(241, 247, 255), 16)
                clipToOutline = true
            }
            val preview = ImageView(this).apply {
                scaleType = if (isSignature) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
                setPadding(if (isSignature) px(8) else 0, px(5), if (isSignature) px(8) else 0, px(5))
            }
            previewFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
            var loaded = false
            profileImageBitmap(isSignature)?.let { bitmap ->
                preview.setImageBitmap(bitmap)
                loaded = true
            }
            if (!loaded && isSignature) {
                val defaultSignature = TextView(this).apply {
                    text = "Ali Jobmate"
                    textSize = 19f
                    typeface = Typeface.create("cursive", Typeface.BOLD_ITALIC)
                    gravity = Gravity.CENTER
                    setTextColor(Color.rgb(20, 79, 150))
                    letterSpacing = 0.04f
                }
                previewFrame.addView(defaultSignature, FrameLayout.LayoutParams(-1, -1))
                val underline = View(this).apply { setBackgroundColor(Color.rgb(74, 137, 207)) }
                val lineParams = FrameLayout.LayoutParams(px(82), px(1), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)
                lineParams.bottomMargin = px(13)
                previewFrame.addView(underline, lineParams)
            } else if (!loaded) {
                val genderIcon = when (p.optString("gender")) {
                    "Male" -> "👨"
                    "Female" -> "👩"
                    else -> "👤"
                }
                val avatar = TextView(this).apply {
                    text = genderIcon
                    textSize = 43f
                    gravity = Gravity.CENTER
                    setTextColor(navy)
                }
                previewFrame.addView(avatar, FrameLayout.LayoutParams(-1, -1))
            }
            val status = TextView(this).apply {
                textSize = 11f
                setTextColor(if (loaded) Color.rgb(32, 135, 91) else muted)
                gravity = Gravity.CENTER
                text = when {
                    loaded -> "Uploaded successfully"
                    isSignature -> "Default signature"
                    else -> "Default avatar"
                }
            }
            card.addView(previewFrame)
            card.addView(label(title, 14f, ink, true).apply { gravity = Gravity.CENTER })
            card.addView(status)
            card.addView(button(if (loaded) "↻ Change" else "＋ Upload") {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(intent, requestCode)
            }.apply {
                setTextColor(Color.rgb(35, 99, 173))
                background = rounded(Color.rgb(231, 242, 255), 12)
                textSize = 12f
                isAllCaps = false
                minHeight = px(42)
            })
            return card
        }
        uploadRow.addView(
            uploadCard("Profile Photo", "profilePictureUri", 703, false),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) }
        )
        uploadRow.addView(
            uploadCard("Signature", "signatureUri", 704, true),
            LinearLayout.LayoutParams(-1, -2)
        )
        uploadRow.visibility = View.GONE

        val profileBox = verticalCard().apply {
            setPadding(16, 18, 16, 12)
            background = rounded(Color.WHITE, 18)
            visibility = View.VISIBLE
        }

        fun field(key: String): EditText = editField("").apply {
            setText(p.optString(key))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            if (Build.VERSION.SDK_INT >= 24) {
                imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
            }
        }

        val name = field("name").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val banglaName = field("banglaName").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            if (Build.VERSION.SDK_INT >= 24) {
                imeHintLocales = android.os.LocaleList(Locale("bn", "BD"))
            }
        }
        val genderSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Select gender", "Male", "Female")
            )
            val savedGender = p.optString("gender")
            setSelection(when (savedGender) { "Male" -> 1; "Female" -> 2; else -> 0 })
        }
        val father = field("father")
        val mother = field("mother")
        val dob = field("dob").apply {
            isFocusable = false
            isClickable = true
            hint = appText("Select date of birth")
            setOnClickListener {
                val target = this
                val cal = java.util.Calendar.getInstance()
                val saved = target.text.toString().split("-")
                if (saved.size == 3) {
                    try {
                        cal.set(saved[2].toInt(), saved[1].toInt() - 1, saved[0].toInt())
                    } catch (_: Exception) { }
                }
                android.app.DatePickerDialog(
                    this@MainActivity,
                    { _, year, month, day ->
                        target.setText(String.format(Locale.US, "%02d-%02d-%04d", day, month + 1, year))
                    },
                    cal.get(java.util.Calendar.YEAR),
                    cal.get(java.util.Calendar.MONTH),
                    cal.get(java.util.Calendar.DAY_OF_MONTH)
                ).show()
            }
        }
        val mobile = field("mobile").apply { inputType = android.text.InputType.TYPE_CLASS_PHONE }
        val email = field("email").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        val nid = field("nid").apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val nationality = field("nationality")
        val religion = field("religion")
        val birthRegistration = field("birthRegistration").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val passport = field("passport")
        val maritalStatus = field("maritalStatus")
        val spouseName = field("spouseName")
        val placeOfBirth = field("placeOfBirth")
        val quota = field("quota")
        val departmentalStatus = field("departmentalStatus")
        val confirmMobile = field("confirmMobile").apply { inputType = android.text.InputType.TYPE_CLASS_PHONE }
        val presentCareOf = field("presentCareOf")
        val presentVillage = field("presentVillage")
        val presentDistrict = field("presentDistrict")
        val presentUpazila = field("presentUpazila")
        val presentPostOffice = field("presentPostOffice")
        val presentPostCode = field("presentPostCode").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val permanentCareOf = field("permanentCareOf")
        val permanentVillage = field("permanentVillage")
        val permanentDistrict = field("permanentDistrict")
        val permanentUpazila = field("permanentUpazila")
        val permanentPostOffice = field("permanentPostOffice")
        val permanentPostCode = field("permanentPostCode").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val computerSkills = field("computerSkills")
        val drivingLicense = field("drivingLicense")
        val training = field("training")
        val professionalQualification = field("professionalQualification")
        val organizationName = field("organizationName")
        val designation = field("designation")
        val employmentPeriod = field("employmentPeriod")
        val experienceDescription = field("experienceDescription").apply { minLines = 3; gravity = Gravity.TOP }
        val languages = field("languages")
        val emergencyContact = field("emergencyContact").apply { inputType = android.text.InputType.TYPE_CLASS_PHONE }
        val professionalExperience = field("professionalExperience").apply { minLines = 3; gravity = Gravity.TOP }
        val present = field("presentAddress").apply {
            minLines = 3
            gravity = Gravity.TOP
        }
        val permanent = field("permanentAddress").apply {
            minLines = 3
            gravity = Gravity.TOP
        }
        val sameAddress = CheckBox(this).apply {
            text = appText("Same as Present Address")
            textSize = 13f
            setTextColor(ink)
            isChecked = p.optString("presentAddress") == p.optString("permanentAddress") &&
                p.optString("presentAddress").isNotBlank()
            setOnCheckedChangeListener { _, checked ->
                if (checked) {
                    permanent.setText(present.text.toString())
                    permanentCareOf.setText(presentCareOf.text.toString())
                    permanentVillage.setText(presentVillage.text.toString())
                    permanentDistrict.setText(presentDistrict.text.toString())
                    permanentUpazila.setText(presentUpazila.text.toString())
                    permanentPostOffice.setText(presentPostOffice.text.toString())
                    permanentPostCode.setText(presentPostCode.text.toString())
                }
            }
        }
        present.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (sameAddress.isChecked) permanent.setText(s)
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        profileBox.addView(label("1. PERSONAL INFORMATION", 16f, navy, true).apply { setPadding(0, 12, 0, 8) })
        addLabeledField(profileBox, "Full Name (English)", name)
        addLabeledField(profileBox, "Full Name (Bangla)", banglaName)
        profileBox.addView(label("Gender", 13f, Color.rgb(55, 76, 105), true).apply {
            setPadding(2, 5, 2, 6)
        })
        profileBox.addView(genderSpinner, LinearLayout.LayoutParams(-1, (48 * resources.displayMetrics.density).toInt()))
        addLabeledField(profileBox, "Father's Name", father)
        addLabeledField(profileBox, "Mother's Name", mother)
        addLabeledField(profileBox, "Date of Birth", dob)
        // Identity details are grouped with Personal Information for Teletalk forms.
        profileBox.addView(label("3. IDENTITY INFORMATION", 16f, navy, true).apply { setPadding(0, 14, 0, 8) })
        addLabeledField(profileBox, "NID Number", nid)
        addLabeledField(profileBox, "Birth Registration Number", birthRegistration)
        addLabeledField(profileBox, "Passport Number", passport)
        addLabeledField(profileBox, "Place of Birth", placeOfBirth)
        addLabeledField(profileBox, "Nationality", nationality)
        addLabeledField(profileBox, "Religion", religion)
        addLabeledField(profileBox, "Marital Status", maritalStatus)
        addLabeledField(profileBox, "Spouse Name (if applicable)", spouseName)
        addLabeledField(profileBox, "Quota (if applicable)", quota)
        addLabeledField(profileBox, "Departmental Candidate Status", departmentalStatus)
        uploadRow.visibility = View.VISIBLE
        profileBox.addView(uploadRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
        profileBox.addView(label("2. CONTACT INFORMATION", 16f, navy, true).apply { setPadding(0, 14, 0, 8) })
        addLabeledField(profileBox, "Mobile Number", mobile)
        addLabeledField(profileBox, "Confirm Mobile Number", confirmMobile)
        addLabeledField(profileBox, "Emergency Contact Number", emergencyContact)
        addLabeledField(profileBox, "Email", email)
        profileBox.addView(label("Present Address Details", 15f, navy, true))
        addLabeledField(profileBox, "Care Of", presentCareOf)
        addLabeledField(profileBox, "Village / Road / House / Flat", presentVillage)
        addLabeledField(profileBox, "District", presentDistrict)
        addLabeledField(profileBox, "Upazila / Police Station", presentUpazila)
        addLabeledField(profileBox, "Post Office", presentPostOffice)
        addLabeledField(profileBox, "Post Code", presentPostCode)
        addLabeledField(profileBox, "Present Address (full, optional)", present)
        profileBox.addView(sameAddress)
        profileBox.addView(label("Permanent Address Details", 15f, navy, true))
        addLabeledField(profileBox, "Care Of", permanentCareOf)
        addLabeledField(profileBox, "Village / Road / House / Flat", permanentVillage)
        addLabeledField(profileBox, "District", permanentDistrict)
        addLabeledField(profileBox, "Upazila / Police Station", permanentUpazila)
        addLabeledField(profileBox, "Post Office", permanentPostOffice)
        addLabeledField(profileBox, "Post Code", permanentPostCode)
        addLabeledField(profileBox, "Permanent Address (full, optional)", permanent)
        profileBox.addView(label("4. EDUCATION INFORMATION", 16f, navy, true).apply { setPadding(0, 14, 0, 8) })
        addLabeledField(profileBox, "Organization / Employer Name", organizationName)
        addLabeledField(profileBox, "Professional Qualification", professionalQualification)
        addLabeledField(profileBox, "Designation / Job Title", designation)
        addLabeledField(profileBox, "Employment Period", employmentPeriod)
        addLabeledField(profileBox, "Work Experience Description", experienceDescription)
        addLabeledField(profileBox, "Computer Skills", computerSkills)
        addLabeledField(profileBox, "Driving License", drivingLicense)
        addLabeledField(profileBox, "Training / Certifications", training)
        addLabeledField(profileBox, "Languages", languages)
        addLabeledField(profileBox, "Additional Experience Details", professionalExperience)
        profileBox.addView(label("EDUCATION INFORMATION", 14f, navy, true).apply {
            setPadding(0, 8, 0, 6)
        })
        if (!p.optBoolean("studentVerified", false)) {
            profileBox.addView(button("Verify Education Result") {
                showStudentVerification(p)
            }.apply {
                setTextColor(Color.rgb(45, 102, 166))
                background = rounded(Color.rgb(229, 241, 255), 12)
            })
        }
        val educationContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val educationArray = p.optJSONArray("education") ?: JSONArray()
        for (i in 0 until educationArray.length()) {
            educationArray.optJSONObject(i)?.let { addEducationForm(educationContainer, it) }
        }
        profileBox.addView(educationContainer)
        profileBox.addView(button("+ Add Education") {
            showEducationEditor(educationContainer, JSONObject(), -1)
        }.apply {
            setTextColor(Color.rgb(45, 102, 166))
            background = rounded(Color.rgb(229, 241, 255), 12)
        })
        var saveProfileButton: Button? = null
        var profileDetailsDialog: AlertDialog? = null
        val popupSections = linkedMapOf<String, LinearLayout>()
        listOf("Personal Info", "Contact", "Address", "Education", "Experience").forEach { key ->
            popupSections[key] = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, 0)
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            }
        }
        // Build five genuinely separate popup content trees. Each field is moved once
        // into its own section root; no visibility slicing or shared form root is used.
        var activePopupSection = "Personal Info"
        val originalFormChildren = (0 until profileBox.childCount).map { profileBox.getChildAt(it) }
        originalFormChildren.forEach { child ->
            var isSectionHeading = false
            if (child is TextView) {
                val displayed = child.text.toString().trim()
                val fieldTitle = child.tag as? String
                when {
                    displayed == appText("2. CONTACT INFORMATION") -> { activePopupSection = "Contact"; isSectionHeading = true }
                    displayed == appText("Present Address Details") -> activePopupSection = "Address"
                    displayed == appText("4. EDUCATION INFORMATION") -> { activePopupSection = "Education"; isSectionHeading = true }
                    fieldTitle == "Organization / Employer Name" -> activePopupSection = "Experience"
                    fieldTitle != null && fieldTitle in setOf("Professional Qualification", "Designation / Job Title", "Employment Period",
                        "Work Experience Description", "Computer Skills", "Driving License",
                        "Training / Certifications", "Languages", "Additional Experience Details") ->
                        activePopupSection = "Experience"
                    displayed == appText("EDUCATION INFORMATION") -> { activePopupSection = "Education"; isSectionHeading = true }
                    displayed == appText("1. PERSONAL INFORMATION") ||
                        displayed == appText("3. IDENTITY INFORMATION") -> isSectionHeading = true
                }
            }
            (child.parent as? ViewGroup)?.removeView(child)
            if (!isSectionHeading) popupSections.getValue(activePopupSection).addView(child)
        }
        fun openProfileEditor(section: String) {
            val sectionRoot = popupSections[section] ?: return
            val saveButton = saveProfileButton ?: return
            (sectionRoot.parent as? ViewGroup)?.removeView(sectionRoot)
            (saveButton.parent as? ViewGroup)?.removeView(saveButton)

            val dialogTitle = when (section) {
                "Personal Info" -> "Personal Information"
                "Contact" -> "Contact Information"
                "Address" -> "Address Information"
                "Education" -> "Education"
                "Experience" -> "Work Experience"
                else -> "Profile Details"
            }
            val popupCard = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(16), px(16), px(16), px(14))
                background = rounded(Color.WHITE, 18).apply {
                    setStroke(px(1), Color.rgb(226, 232, 240))
                }
            }
            fun stylePopupViews(view: View) {
                when (view) {
                    is EditText -> {
                        view.textSize = 14f
                        view.setTextColor(Color.rgb(31, 41, 55))
                        view.setHintTextColor(Color.rgb(148, 163, 184))
                        if (view.hint.isNullOrBlank()) view.hint = "তথ্য লিখুন"
                        view.background = rounded(Color.WHITE, 12).apply {
                            setStroke(px(1), Color.rgb(220, 227, 237))
                        }
                    }
                    is TextView -> if (view.tag is String) {
                        view.textSize = 13f
                        view.setTextColor(Color.rgb(51, 65, 85))
                        view.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    }
                    is ViewGroup -> for (index in 0 until view.childCount) {
                        stylePopupViews(view.getChildAt(index))
                    }
                }
            }
            stylePopupViews(sectionRoot)
            val popupHeader = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val popupHeading = label(dialogTitle, 19f, Color.rgb(27, 43, 66), true)
            popupHeader.addView(popupHeading, LinearLayout.LayoutParams(0, -2, 1f))
            val popupBadge = TextView(this@MainActivity).apply {
                text = "Ali Jobmate"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(Color.rgb(22, 132, 82))
                gravity = Gravity.CENTER
                setPadding(px(10), px(6), px(10), px(6))
                background = rounded(Color.rgb(225, 247, 236), 30)
            }
            popupHeader.addView(popupBadge)
            popupCard.addView(popupHeader, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = px(14)
            })
            popupCard.addView(sectionRoot, LinearLayout.LayoutParams(-1, -2))
            saveButton.text = appText("Save")
            saveButton.textSize = 14f
            saveButton.isAllCaps = false
            saveButton.setTextColor(Color.WHITE)
            saveButton.background = rounded(Color.rgb(37, 99, 235), 12)
            saveButton.layoutParams = LinearLayout.LayoutParams(-1, px(50)).apply {
                topMargin = px(12)
            }
            popupCard.addView(saveButton)
            val cancelLabel = TextView(this@MainActivity).apply {
                text = appText("Cancel")
                textSize = 14f
                setTextColor(Color.rgb(90, 105, 125))
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(0, px(10), px(4), px(2))
                isClickable = true
                isFocusable = true
                setOnClickListener { profileDetailsDialog?.dismiss() }
            }
            popupCard.addView(cancelLabel, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = px(4)
            })

            val scroll = ScrollView(this@MainActivity).apply {
                isFillViewport = true
                clipToPadding = false
                setPadding(px(10), px(10), px(10), px(10))
                addView(popupCard, ViewGroup.LayoutParams(-1, -2))
            }
            profileDetailsDialog = AlertDialog.Builder(this@MainActivity)
                .setView(scroll)
                .create()
            profileDetailsDialog?.setOnDismissListener {
                (popupCard.parent as? ViewGroup)?.removeView(popupCard)
                (sectionRoot.parent as? ViewGroup)?.removeView(sectionRoot)
                (saveButton.parent as? ViewGroup)?.removeView(saveButton)
            }
            profileDetailsDialog?.show()
            profileDetailsDialog?.window?.setBackgroundDrawableResource(android.R.color.transparent)
            profileDetailsDialog?.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
            profileDetailsDialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
                setTextColor(Color.rgb(90, 105, 125))
                textSize = 14f
            }
        }
        // Required profile fields only; optional identity and work details do not lower completion.
        val completionKeys = listOf(
            "name", "banglaName", "father", "mother", "dob", "gender", "mobile",
            "email", "nationality", "religion", "presentDistrict", "presentUpazila",
            "presentPostOffice", "permanentDistrict", "permanentUpazila", "permanentPostOffice"
        )
        val completionLabels = mapOf(
            "name" to "Full Name (English)", "banglaName" to "Full Name (Bangla)",
            "father" to "Father's Name", "mother" to "Mother's Name", "dob" to "Date of Birth",
            "gender" to "Gender", "mobile" to "Mobile Number", "email" to "Email",
            "nationality" to "Nationality", "religion" to "Religion",
            "presentDistrict" to "Present District", "presentUpazila" to "Present Upazila",
            "presentPostOffice" to "Present Post Office", "permanentDistrict" to "Permanent District",
            "permanentUpazila" to "Permanent Upazila", "permanentPostOffice" to "Permanent Post Office"
        )
        val missingProfileItems = completionKeys.filter { p.optString(it).isBlank() }
            .mapNotNull { completionLabels[it] }.toMutableList()
        val hasProfilePhoto = p.optString("profilePictureUri").isNotBlank() ||
            !prefs.getString("profile_picture_cloud_b64", null).isNullOrBlank()
        val hasProfileSignature = p.optString("signatureUri").isNotBlank() ||
            !prefs.getString("signature_cloud_b64", null).isNullOrBlank()
        val educationRecords = p.optJSONArray("education") ?: JSONArray()
        val hasCompleteEducation = (0 until educationRecords.length()).any { index ->
            val education = educationRecords.optJSONObject(index) ?: return@any false
            val degree = education.optString("degree")
            val hasGroupRequirement = degree.startsWith("SSC", true) || degree.startsWith("HSC", true)
            degree.isNotBlank() && education.optString("institute").isNotBlank() &&
                education.optString("board").isNotBlank() &&
                (!hasGroupRequirement || education.optString("subject").isNotBlank()) &&
                education.optString("year").isNotBlank() && education.optString("result").isNotBlank()
        }
        val totalProfileItems = completionKeys.size + 3
        val completedFields = completionKeys.size - missingProfileItems.size +
            (if (hasProfilePhoto) 1 else 0) +
            (if (hasProfileSignature) 1 else 0) +
            (if (hasCompleteEducation) 1 else 0)
        if (!hasProfilePhoto) missingProfileItems.add("Profile Photo")
        if (!hasProfileSignature) missingProfileItems.add("Signature")
        if (!hasCompleteEducation) missingProfileItems.add("Education Information")
        val completionPercent = (completedFields * 100 / totalProfileItems).coerceIn(0, 100)

        val profileSectionCard = verticalCard().apply {
            setPadding(px(14), px(14), px(14), px(14))
            background = rounded(Color.WHITE, 20)
            elevation = px(1).toFloat()
        }
        val profileHero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(2), px(2), px(2), px(8))
        }
        val avatarFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(66), px(66))
            background = rounded(Color.rgb(235, 241, 247), 100)
            clipToOutline = true
        }
        val avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.rgb(235, 241, 247), 100)
        }
        profileImageBitmap(false)?.let { avatarImage.setImageBitmap(it) } ?: run {
            avatarImage.setImageResource(android.R.drawable.ic_menu_myplaces)
            avatarImage.setColorFilter(Color.rgb(91, 113, 137))
            avatarImage.setPadding(px(19), px(19), px(19), px(19))
            avatarImage.scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        avatarFrame.addView(avatarImage, FrameLayout.LayoutParams(-1, -1))
        val cameraButton = TextView(this).apply {
            text = "✎"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(83, 112, 143), 50)
            elevation = px(2).toFloat()
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(intent, 703)
            }
        }
        avatarFrame.addView(cameraButton, FrameLayout.LayoutParams(px(23), px(23), Gravity.BOTTOM or Gravity.END))
        profileHero.addView(avatarFrame)
        val heroDetails = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), 0, 0, 0)
        }
        heroDetails.addView(label(p.optString("name").ifBlank { "Your Profile" }, 16f, ink, true))
        heroDetails.addView(label(p.optString("email").ifBlank { "Complete your profile information" }, 11f, muted, false).apply {
            setPadding(0, px(3), 0, px(5))
        })
        heroDetails.addView(TextView(this).apply {
            text = "${completionPercent}% Complete"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(36, 126, 91))
            setPadding(px(9), px(5), px(9), px(5))
            background = rounded(Color.rgb(232, 246, 239), 20)
        })
        profileHero.addView(heroDetails, LinearLayout.LayoutParams(0, -2, 1f))
        profileSectionCard.addView(profileHero)

        val progressTrack = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = completionPercent
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(43, 145, 105))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(232, 237, 241))
            minimumHeight = px(7)
        }
        profileSectionCard.addView(progressTrack, LinearLayout.LayoutParams(-1, px(7)).apply {
            topMargin = px(5)
            bottomMargin = px(8)
        })
        profileSectionCard.addView(label("Profile completion", 11f, muted, false))
        content.addView(profileSectionCard, LinearLayout.LayoutParams(-1, -2))

        content.addView(label("Profile Information", 17f, ink, true).apply {
            setPadding(px(2), px(18), 0, px(4))
        })
        content.addView(label("Manage your personal and application details", 12f, muted, false).apply {
            setPadding(px(2), 0, 0, px(10))
        })

        fun profileShortcut(icon: String, title: String, subtitle: String, status: String, action: () -> Unit): LinearLayout {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(13), px(13), px(12), px(13))
                background = rounded(Color.WHITE, 16).apply {
                    setStroke(px(1), Color.rgb(232, 236, 241))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            val iconBox = TextView(this).apply {
                text = icon
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(83, 112, 143))
                background = rounded(Color.rgb(241, 245, 248), 13)
            }
            tile.addView(iconBox, LinearLayout.LayoutParams(px(46), px(46)))
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(12), 0, px(6), 0)
            }
            labels.addView(label(title, 14f, ink, true))
            labels.addView(label(subtitle, 11f, muted, false).apply { setPadding(0, px(3), 0, 0) })
            labels.addView(label(status, 10f, Color.rgb(47, 132, 96), false).apply { setPadding(0, px(5), 0, 0) })
            tile.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            tile.addView(label("›", 25f, muted, false))
            return tile
        }

        val profileSections = listOf(
            Triple("👤", "Personal Information", "Name, date of birth, identity, photo & signature") to "Personal Info",
            Triple("☎", "Contact Information", "Mobile number, email and emergency contact") to "Contact",
            Triple("⌖", "Address Information", "Present and permanent address") to "Address",
            Triple("🎓", "Education", "Academic qualifications and board results") to "Education",
            Triple("▣", "Work Experience", "Employment, skills and professional details") to "Experience"
        )
        profileSections.forEach { (item, section) ->
            val tile = profileShortcut(item.first, item.second, item.third, "View and edit details") {
                openProfileEditor(section)
            }
            content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = px(9)
            })
        }
        saveProfileButton = button("Save") {
            val englishPattern = Regex("^[A-Za-z][A-Za-z .'-]*$")
            val banglaPattern = Regex("^[\\u0980-\\u09FF\\s।.'-]+$")
            val digits = mobile.text.toString().filter { it.isDigit() }
            val nidDigits = nid.text.toString().filter { it.isDigit() }
            val emailValue = email.text.toString().trim()

            if (name.text.isNotBlank() && !englishPattern.matches(name.text.toString().trim())) {
                name.error = "Use English letters only"
                name.requestFocus()
                toast("Full Name (English) must contain English letters only")
                return@button
            }
            if (banglaName.text.isNotBlank() && !banglaPattern.matches(banglaName.text.toString().trim())) {
                banglaName.error = "শুধু বাংলা অক্ষর লিখুন"
                banglaName.requestFocus()
                toast("Full Name (Bangla) must contain Bangla letters only")
                return@button
            }
            if (father.text.isNotBlank() && !Regex("^[A-Za-z\\u0980-\\u09FF\\s।.'-]+$").matches(father.text.toString().trim())) {
                father.error = "Enter a valid name"
                father.requestFocus()
                toast("Father's name contains invalid characters")
                return@button
            }
            if (mother.text.isNotBlank() && !Regex("^[A-Za-z\\u0980-\\u09FF\\s।.'-]+$").matches(mother.text.toString().trim())) {
                mother.error = "Enter a valid name"
                mother.requestFocus()
                toast("Mother's name contains invalid characters")
                return@button
            }
            if (mobile.text.isNotBlank() && (digits.length !in 10..14 || !mobile.text.toString().all { it.isDigit() || it in "+ -()" })) {
                mobile.error = "Enter a valid phone number using digits"
                mobile.requestFocus()
                toast("Mobile number must contain numbers only")
                return@button
            }
            if (nid.text.isNotBlank() && (!nid.text.toString().all { it.isDigit() } || nidDigits.length !in 10..17)) {
                nid.error = "Enter a valid numeric NID"
                nid.requestFocus()
                toast("NID must contain 10 to 17 digits")
                return@button
            }
            if (emailValue.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS.matcher(emailValue).matches()) {
                email.error = "Enter a valid email address"
                email.requestFocus()
                toast("Please enter a valid email address")
                return@button
            }
            if (dob.text.isNotBlank() && !Regex("^\\d{2}-\\d{2}-\\d{4}$").matches(dob.text.toString())) {
                dob.error = "Select date, month and year"
                dob.requestFocus()
                toast("Please select a valid date of birth")
                return@button
            }

            val updated = JSONObject(p.toString())
            updated.put("name", name.text.toString().trim())
            updated.put("banglaName", banglaName.text.toString().trim())
            updated.put("gender", if (genderSpinner.selectedItemPosition == 1) "Male" else if (genderSpinner.selectedItemPosition == 2) "Female" else "")
            updated.put("father", father.text.toString().trim())
            updated.put("mother", mother.text.toString().trim())
            updated.put("dob", dob.text.toString().trim())
            updated.put("mobile", mobile.text.toString().trim())
            updated.put("email", emailValue)
            updated.put("nid", nid.text.toString().trim())
            updated.put("nationality", nationality.text.toString().trim())
            updated.put("religion", religion.text.toString().trim())
            updated.put("birthRegistration", birthRegistration.text.toString().trim())
            updated.put("passport", passport.text.toString().trim())
            updated.put("maritalStatus", maritalStatus.text.toString().trim())
            updated.put("spouseName", spouseName.text.toString().trim())
            updated.put("placeOfBirth", placeOfBirth.text.toString().trim())
            updated.put("quota", quota.text.toString().trim())
            updated.put("departmentalStatus", departmentalStatus.text.toString().trim())
            updated.put("confirmMobile", confirmMobile.text.toString().trim())
            updated.put("presentCareOf", presentCareOf.text.toString().trim())
            updated.put("presentVillage", presentVillage.text.toString().trim())
            updated.put("presentDistrict", presentDistrict.text.toString().trim())
            updated.put("presentUpazila", presentUpazila.text.toString().trim())
            updated.put("presentPostOffice", presentPostOffice.text.toString().trim())
            updated.put("presentPostCode", presentPostCode.text.toString().trim())
            updated.put("permanentCareOf", permanentCareOf.text.toString().trim())
            updated.put("permanentVillage", permanentVillage.text.toString().trim())
            updated.put("permanentDistrict", permanentDistrict.text.toString().trim())
            updated.put("permanentUpazila", permanentUpazila.text.toString().trim())
            updated.put("permanentPostOffice", permanentPostOffice.text.toString().trim())
            updated.put("permanentPostCode", permanentPostCode.text.toString().trim())
            updated.put("professionalQualification", professionalQualification.text.toString().trim())
            updated.put("organizationName", organizationName.text.toString().trim())
            updated.put("designation", designation.text.toString().trim())
            updated.put("employmentPeriod", employmentPeriod.text.toString().trim())
            updated.put("experienceDescription", experienceDescription.text.toString().trim())
            updated.put("computerSkills", computerSkills.text.toString().trim())
            updated.put("drivingLicense", drivingLicense.text.toString().trim())
            updated.put("training", training.text.toString().trim())
            updated.put("languages", languages.text.toString().trim())
            updated.put("emergencyContact", emergencyContact.text.toString().trim())
            updated.put("professionalExperience", professionalExperience.text.toString().trim())
            updated.put("presentAddress", present.text.toString().trim())
            updated.put("permanentAddress", permanent.text.toString().trim())
            updated.put("profilePictureUri", p.optString("profilePictureUri"))
            updated.put("signatureUri", p.optString("signatureUri"))
            listOf(
                "studentVerified", "studentBoard", "studentYear", "studentRoll",
                "studentRegistration", "studentVerifiedAt", "studentResultData",
                "studentResultRaw", "studentResultRows", "studentResultCapturedAt"
            ).forEach { key ->
                if (p.has(key)) updated.put(key, p.opt(key))
            }

            // The profile dialog may be opened from a section that does not
            // render education cards. Never replace existing education with an
            // empty array merely because that section's container is empty.
            val savedEducation = JSONArray()
            for (i in 0 until educationContainer.childCount) {
                val item = educationContainer.getChildAt(i) as? LinearLayout ?: continue
                val edu = item.tag as? JSONObject ?: continue
                if (edu.optString("degree").isNotBlank()) savedEducation.put(JSONObject(edu.toString()))
            }
            val existingEducation = p.optJSONArray("education") ?: JSONArray()
            updated.put(
                "education",
                if (savedEducation.length() > 0) savedEducation else JSONArray(existingEducation.toString())
            )
            saveProfile(updated)
            toast("Profile saved successfully")
            profileDetailsDialog?.dismiss()
            showPage("Profile")
        }.apply {
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(112, 166, 224), 12)
            textSize = 14f
            minHeight = (48 * resources.displayMetrics.density).toInt()
        }
    }

    private fun addEducationForm(container: LinearLayout, old: JSONObject) {
        val record = JSONObject(old.toString())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 14, 14, 12)
            background = rounded(Color.rgb(247, 250, 255), 16).apply {
                setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.rgb(218, 231, 247))
            }
            tag = record
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label(record.optString("degree").ifBlank { "Education record" }, 16f, navy, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(button("Edit") {
            val all = profile().optJSONArray("education") ?: JSONArray()
            val index = (0 until all.length()).firstOrNull {
                all.optJSONObject(it)?.toString() == record.toString()
            } ?: -1
            showEducationEditor(container, record, index)
        }.apply {
            setTextColor(Color.rgb(35, 99, 173))
            textSize = 11f
            minHeight = (32 * resources.displayMetrics.density).toInt()
            minimumHeight = (32 * resources.displayMetrics.density).toInt()
            setPadding((10 * resources.displayMetrics.density).toInt(), 0, (10 * resources.displayMetrics.density).toInt(), 0)
            background = rounded(Color.rgb(226, 239, 255), 9)
        }, LinearLayout.LayoutParams(-2, (34 * resources.displayMetrics.density).toInt()))
        box.addView(titleRow)
        val details = listOf(
            "Degree / সমমান" to "qualificationTitle",
            "Institute / University" to "institute", "Board / University" to "board",
            "Group / Subject" to "subject", "Passing Year" to "year",
            "GPA / Result" to "result", "Roll Number" to "roll",
            "Registration Number" to "registration"
        ).mapNotNull { (caption, key) ->
            record.optString(key).takeIf { it.isNotBlank() }?.let { "$caption: $it" }
        }
        val detailText = label(if (details.isEmpty()) "No details added yet" else details.joinToString("\n"), 14f, muted, false)
        detailText.setLineSpacing((5 * resources.displayMetrics.density), 1.0f)
        box.addView(detailText)
        container.addView(box, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (10 * resources.displayMetrics.density).toInt()
        })
    }

    private fun showEducationEditor(container: LinearLayout, old: JSONObject, editIndex: Int) {
        val record = JSONObject(old.toString())
        val density = resources.displayMetrics.density
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 8)
        }
        fun addTitle(text: String): TextView {
            return label(text, 13f, Color.rgb(55, 76, 105), true).also { panel.addView(it) }
        }
        fun styledSpinner(options: List<String>, saved: String, tint: Int): Spinner {
            val view = Spinner(this)
            val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, options) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(if (position == 0) Color.rgb(125, 135, 153) else ink)
                        textSize = 14f
                        setPadding(12, 8, 12, 8)
                        background = rounded(tint, 10)
                    }
                }
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        // Keep the placeholder at the top of the opened list visibly muted.
                        setTextColor(if (position == 0) Color.rgb(155, 163, 176) else ink)
                        textSize = 14f
                        setPadding(16, 12, 16, 12)
                        background = rounded(
                            if (position == 0) Color.rgb(246, 248, 251) else Color.WHITE,
                            8
                        )
                    }
                }
            }
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            view.adapter = adapter
            val index = options.indexOf(saved).let { if (it >= 0) it else 0 }
            view.setSelection(index)
            panel.addView(view, LinearLayout.LayoutParams(-1, (52 * density).toInt()).apply {
                bottomMargin = (10 * density).toInt()
            })
            return view
        }
        val degreeOptions = listOf("Select Examination", "JSC / সমমান", "SSC / সমমান", "HSC / সমমান", "Honours / সমমান", "Masters / সমমান", "Other")
        addTitle("Examination")
        val degree = styledSpinner(degreeOptions, record.optString("degree"), Color.rgb(237, 244, 255))

        val qualificationTitle = addTitle("Degree / সমমান")
        val qualificationOptions = listOf("Select Degree")
        val qualification = styledSpinner(qualificationOptions, record.optString("qualificationTitle"), Color.rgb(241, 246, 255))
        qualificationTitle.visibility = View.GONE
        qualification.visibility = View.GONE
        val customQualificationTitle = addTitle("Other Degree Name")
        val customQualification = editField("Write your degree name").apply {
            setText(record.optString("qualificationTitle").takeIf {
                it !in listOf("BA", "BSS", "BSc", "BBA", "BCom", "BSc Engineering", "LLB", "BFA", "MA", "MSS", "MSc", "MBA", "MCom", "MSc Engineering", "LLM", "M.Ed", "Other", "Select Degree")
            }.orEmpty())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            if (Build.VERSION.SDK_INT >= 24) imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
        }
        panel.addView(customQualification)
        customQualificationTitle.visibility = View.GONE
        customQualification.visibility = View.GONE

        addTitle("Institute")
        val institute = editField("School / College / University name").apply {
            setText(record.optString("institute"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            if (Build.VERSION.SDK_INT >= 24) imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
        }
        panel.addView(institute)

        val boardOptions = listOf(
            "Select Board", "Barishal", "Chattogram", "Cumilla", "Dhaka",
            "Dinajpur", "Jashore", "Mymensingh", "Rajshahi", "Sylhet",
            "Madrasah", "Technical"
        )
        val boardTitle = addTitle("Board Name")
        val board = styledSpinner(boardOptions, record.optString("board"), Color.rgb(235, 249, 241))
        val boardOtherTitle = addTitle("Board / University")
        val boardOther = editField("Board / University").apply {
            setText(record.optString("board"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            if (Build.VERSION.SDK_INT >= 24) imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
        }
        panel.addView(boardOther)

        fun isSchoolExam(value: String) = value.startsWith("JSC") || value.startsWith("SSC") || value.startsWith("HSC")
        val honoursDegrees = listOf("Select Degree", "BA", "BSS", "BSc", "BBA", "BCom", "BSc Engineering", "LLB", "BFA", "Other")
        val mastersDegrees = listOf("Select Degree", "MA", "MSS", "MSc", "MBA", "MCom", "MSc Engineering", "LLM", "M.Ed", "Other")
        fun setQualificationOptions(options: List<String>) {
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, options)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            qualification.adapter = adapter
            val saved = record.optString("qualificationTitle")
            val savedIndex = options.indexOf(saved)
            qualification.setSelection(if (savedIndex >= 0) savedIndex else options.indexOf("Other").takeIf { it >= 0 } ?: 0)
        }
        fun updateCustomQualification() {
            val showCustom = qualification.selectedItem?.toString() == "Other"
            customQualificationTitle.visibility = if (showCustom) View.VISIBLE else View.GONE
            customQualification.visibility = if (showCustom) View.VISIBLE else View.GONE
        }
        fun updateBoardInput(value: String) {
            val schoolExam = isSchoolExam(value)
            val isHonours = value.startsWith("Honours")
            val isMasters = value.startsWith("Masters")
            boardTitle.visibility = if (schoolExam) View.VISIBLE else View.GONE
            board.visibility = if (schoolExam) View.VISIBLE else View.GONE
            boardOtherTitle.text = if (isHonours || isMasters) "University Name" else "Board / University"
            boardOther.hint = if (isHonours || isMasters) "University name" else "Board / University"
            boardOtherTitle.visibility = if (schoolExam) View.GONE else View.VISIBLE
            boardOther.visibility = if (schoolExam) View.GONE else View.VISIBLE
            qualificationTitle.visibility = if (isHonours || isMasters) View.VISIBLE else View.GONE
            qualification.visibility = if (isHonours || isMasters) View.VISIBLE else View.GONE
            if (isHonours) setQualificationOptions(honoursDegrees)
            else if (isMasters) setQualificationOptions(mastersDegrees)
            updateCustomQualification()
        }
        qualification.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateCustomQualification()
            }
        }

        val groupOptions = listOf("Select Group", "Science", "Arts", "Commerce")
        val groupTitle = addTitle("Group")
        val group = styledSpinner(groupOptions, record.optString("subject"), Color.rgb(246, 240, 255))
        val subjectTitle = addTitle("Subject")
        val subject = editField("Subject").apply {
            setText(record.optString("subject"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            if (Build.VERSION.SDK_INT >= 24) imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
        }
        panel.addView(subject)

        fun updateGroupInput(value: String) {
            val isJsc = value.startsWith("JSC")
            val hasGroup = value.startsWith("SSC") || value.startsWith("HSC")
            group.visibility = if (hasGroup) View.VISIBLE else View.GONE
            // SSC/HSC use Group, JSC has neither Group nor Subject.
            subject.visibility = if (!isJsc && !hasGroup) View.VISIBLE else View.GONE
            groupTitle.visibility = if (hasGroup) View.VISIBLE else View.GONE
            subjectTitle.visibility = if (!isJsc && !hasGroup) View.VISIBLE else View.GONE
        }
        updateBoardInput(degree.selectedItem?.toString().orEmpty())
        updateGroupInput(degree.selectedItem?.toString().orEmpty())
        degree.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = degreeOptions[position]
                updateBoardInput(selected)
                updateGroupInput(selected)
            }
        }

        val years = listOf("Select Passing Year") + (2000..2050).map { it.toString() }
        addTitle("Passing Year")
        val year = styledSpinner(years, record.optString("year"), Color.rgb(255, 247, 231))

        addTitle("Result")
        val result = editField("GPA / CGPA / Result").apply {
            setText(record.optString("result"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            if (Build.VERSION.SDK_INT >= 24) imeHintLocales = android.os.LocaleList(Locale.ENGLISH)
        }
        panel.addView(result)
        addTitle("Roll")
        val roll = editField("Roll Number").apply {
            setText(record.optString("roll"))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        panel.addView(roll)
        addTitle("Registration")
        val registration = editField("Registration Number").apply {
            setText(record.optString("registration"))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        panel.addView(registration)

        val dialog = AlertDialog.Builder(this)
            .setTitle(appText(if (editIndex >= 0) "Edit Education Details" else "Add Education Details"))
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton(appText("Save"), null)
            .create()

        dialog.setOnShowListener {
            // Resize the education dialog when the soft keyboard opens so the
            // native Cancel/Save action row stays visible directly above it.
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selectedDegree = degree.selectedItem?.toString().orEmpty()
                val selectedYear = year.selectedItem?.toString().orEmpty()
                val selectedBoardValue = if (isSchoolExam(selectedDegree)) {
                    board.selectedItem?.toString().orEmpty().takeIf { it != boardOptions.first() }.orEmpty()
                } else boardOther.text.toString().trim()
                val selectedGroup = group.selectedItem?.toString().orEmpty()
                val selectedQualification = qualification.selectedItem?.toString().orEmpty()
                val isHigherDegree = selectedDegree.startsWith("Honours") || selectedDegree.startsWith("Masters")

                val requiredViews = mutableListOf<View>()
                fun mark(view: View, invalid: Boolean) {
                    val invalidBg = rounded(Color.rgb(255, 235, 236), 12).apply {
                        setStroke((2 * density).toInt(), Color.rgb(220, 55, 65))
                    }
                    val normalBg = rounded(Color.rgb(250, 252, 255), 12)
                    view.background = if (invalid) invalidBg else normalBg
                }
                val missingDegree = selectedDegree == degreeOptions.first()
                val missingInstitute = institute.text.toString().trim().isBlank()
                val missingBoard = selectedBoardValue.isBlank()
                val needsGroup = selectedDegree.startsWith("SSC") || selectedDegree.startsWith("HSC")
                val missingGroup = needsGroup && selectedGroup == groupOptions.first()
                val customDegreeName = customQualification.text.toString().trim()
                val usesCustomQualification = isHigherDegree && selectedQualification == "Other"
                val missingQualification = isHigherDegree && (selectedQualification == "Select Degree" || (usesCustomQualification && customDegreeName.isBlank()))
                val missingYear = selectedYear == years.first()
                val missingResult = result.text.toString().trim().isBlank()

                mark(degree, missingDegree)
                mark(institute, missingInstitute)
                if (isSchoolExam(selectedDegree)) mark(board, missingBoard)
                else mark(boardOther, missingBoard)
                if (needsGroup) mark(group, missingGroup)
                if (isHigherDegree) mark(qualification, selectedQualification == "Select Degree")
                if (usesCustomQualification) mark(customQualification, customDegreeName.isBlank())
                mark(year, missingYear)
                mark(result, missingResult)
                mark(roll, false)
                mark(registration, false)

                if (missingDegree || missingInstitute || missingBoard || missingGroup || missingQualification || missingYear || missingResult) {
                    toast("লাল চিহ্নিত ঘরগুলো পূরণ করুন")
                    return@setOnClickListener
                }
                if ((roll.text.toString().isNotBlank() && !roll.text.toString().all { it.isDigit() }) ||
                    (registration.text.toString().isNotBlank() && !registration.text.toString().all { it.isDigit() })) {
                    if (roll.text.toString().isNotBlank() && !roll.text.toString().all { it.isDigit() }) mark(roll, true)
                    if (registration.text.toString().isNotBlank() && !registration.text.toString().all { it.isDigit() }) mark(registration, true)
                    toast("Roll ও Registration শুধু সংখ্যা দিয়ে লিখুন")
                    return@setOnClickListener
                }

                record.put("degree", selectedDegree)
                record.put("qualificationTitle", if (isHigherDegree) {
                    if (usesCustomQualification) customDegreeName else selectedQualification
                } else "")
                record.put("institute", institute.text.toString().trim())
                record.put("board", selectedBoardValue)
                val savedSubjectOrGroup = when {
                    selectedDegree.startsWith("JSC") -> ""
                    needsGroup -> selectedGroup
                    else -> subject.text.toString().trim()
                }
                record.put("subject", savedSubjectOrGroup)
                record.put("year", selectedYear)
                record.put("result", result.text.toString().trim())
                record.put("roll", roll.text.toString().trim())
                record.put("registration", registration.text.toString().trim())

                val p = profile()
                val education = p.optJSONArray("education") ?: JSONArray()
                if (editIndex >= 0 && editIndex < education.length()) education.put(editIndex, record)
                else education.put(record)
                p.put("education", education)
                saveProfile(p)
                container.removeAllViews()
                val latestEducation = profile().optJSONArray("education") ?: JSONArray()
                for (i in 0 until latestEducation.length()) {
                    latestEducation.optJSONObject(i)?.let { addEducationForm(container, it) }
                }
                dialog.dismiss()
                toast("Education details saved")
            }
        }
        dialog.show()
    }

    // --------------------------------------------------
    // JOB APPLICATIONS
    // --------------------------------------------------

    private fun savedCirculars(): JSONArray {
        return try { JSONArray(prefs.getString("saved_jobs", "[]")) } catch (_: Exception) { JSONArray() }
    }

    private fun showSaved() {
        heading("সেভ")
        paragraph("আপনার সংরক্ষিত চাকরি ও আবেদন")

        val saved = savedCirculars()
        val apps = applications()
        val search = editField("").apply {
            hint = appText("Search") + "..."
            setSingleLine(true)
            textSize = 14f
            setPadding((12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt())
            background = rounded(Color.WHITE, 14).apply {
                setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(225, 233, 230))
            }
        }
        content.addView(search, LinearLayout.LayoutParams(-1, (48 * resources.displayMetrics.density).toInt()).apply {
            bottomMargin = (12 * resources.displayMetrics.density).toInt()
        })

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val savedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val appList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun styleTab(v: TextView, active: Boolean) {
            v.setTextColor(if (active) Color.rgb(43, 91, 72) else Color.rgb(76, 91, 105))
            v.background = rounded(if (active) Color.rgb(222, 239, 230) else Color.rgb(242, 245, 247), 14)
            v.elevation = if (active) 1.5f else 0f
        }
        val savedTab = button(appText("Saved Jobs") + "  (" + saved.length() + ")") {}.apply {
            setTextColor(Color.rgb(43, 91, 72)); background = rounded(Color.rgb(222, 239, 230), 14)
            minHeight = (48 * resources.displayMetrics.density).toInt()
        }
        val appliedTab = button(appText("My Applications") + "  (" + apps.length() + ")") {}.apply {
            setTextColor(Color.rgb(76, 91, 105)); background = rounded(Color.rgb(242, 245, 247), 14)
            minHeight = (48 * resources.displayMetrics.density).toInt()
        }
        var selected = savedInitialTab
        savedInitialTab = "saved"
        lateinit var addApplicationButton: Button
        fun render() {
            savedList.visibility = if (selected == "saved") View.VISIBLE else View.GONE
            appList.visibility = if (selected == "applied") View.VISIBLE else View.GONE
            styleTab(savedTab, selected == "saved")
            savedTab.textSize = 12f
            appliedTab.textSize = 12f
            styleTab(appliedTab, selected == "applied")
            addApplicationButton.visibility = if (selected == "applied") View.VISIBLE else View.GONE
            val query = search.text.toString().trim().lowercase(Locale.getDefault())
            listOf(savedList, appList).forEach { list ->
                for (index in 0 until list.childCount) {
                    val child = list.getChildAt(index)
                    val searchable = child.tag?.toString().orEmpty()
                    child.visibility = if (query.isBlank() || searchable.isBlank() || searchable.contains(query)) View.VISIBLE else View.GONE
                }
            }
        }
        savedTab.setOnClickListener { selected = "saved"; render() }
        appliedTab.setOnClickListener { selected = "applied"; render() }
        tabs.addView(savedTab, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5 })
        tabs.addView(appliedTab, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5 })
        content.addView(tabs)
        content.addView(savedList)
        content.addView(appList)

        if (saved.length() == 0) {
            savedList.addView(label("এখনো কোনো সার্কুলার সংরক্ষিত নেই। চাকরি পেজে ☆ সংরক্ষণ চাপুন।", 13f, muted, false).apply { setPadding(8, 20, 8, 20) })
        } else {
            for (i in saved.length() - 1 downTo 0) {
                val item = saved.optJSONObject(i) ?: continue
                val card = verticalCard().apply {
                    setPadding((14 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt())
                    background = rounded(Color.WHITE, 16).apply {
                        setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(235, 240, 237))
                    }
                    tag = listOf(item.optString("title"), item.optString("organization"), item.optString("source"), item.optString("applyDeadline"))
                        .joinToString(" ").lowercase(Locale.getDefault())
                }
                val org = item.optString("organization").ifBlank { item.optString("source") }
                card.addView(label(item.optString("title", "Job Circular"), 15f, ink, true))
                if (org.isNotBlank()) card.addView(label(org, 12f, muted, false))
                val deadline = item.optString("applyDeadline", "উল্লেখ নেই")
                card.addView(label("শেষ তারিখ: " + deadline, 12f, muted, false))
                card.addView(label("চলমান", 10f, Color.rgb(45, 125, 86), true).apply {
                    setPadding((8 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt())
                    background = rounded(Color.rgb(232, 245, 237), 20)
                })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(button("Details & Apply ↗") {
                    val link = item.optString("url")
                    if (link.startsWith("https://") || link.startsWith("http://")) openApplicationUrl(link)
                    else toast("Original circular link is unavailable.")
                }.apply {
                    setTextColor(Color.rgb(47, 105, 82)); background = rounded(Color.rgb(225, 241, 232), 10)
                    textSize = 12f
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5 })
                actions.addView(button("Remove") {
                    val updated = JSONArray()
                    for (j in 0 until saved.length()) if (j != i) updated.put(saved.optJSONObject(j))
                    prefs.edit().putString("saved_jobs", updated.toString()).apply()
                    showPage("Saved")
                }.apply { setTextColor(Color.rgb(185, 55, 65)); background = rounded(Color.rgb(255, 238, 239), 10) },
                    LinearLayout.LayoutParams(0, -2, 0.65f))
                card.addView(actions)
                savedList.addView(card)
            }
        }

        if (apps.length() == 0) {
            appList.addView(label("এখনো কোনো আবেদন যোগ করা হয়নি। My Applications থেকে Add Application করুন।", 13f, muted, false).apply { setPadding(8, 20, 8, 20) })
        } else {
            for (i in apps.length() - 1 downTo 0) {
                val job = apps.optJSONObject(i) ?: continue
                val card = verticalCard().apply {
                    setPadding((14 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt())
                    background = rounded(Color.WHITE, 16).apply {
                        setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(235, 240, 237))
                    }
                    tag = listOf(job.optString("post"), job.optString("organization"), job.optString("status"), job.optString("resultStatus"))
                        .joinToString(" ").lowercase(Locale.getDefault())
                }
                card.addView(label(job.optString("post", "Job Application"), 15f, ink, true))
                card.addView(label(job.optString("organization", "Organization"), 12f, muted, false))
                val status = job.optString("resultStatus", "Awaiting").takeIf { it != "Awaiting" }
                    ?: job.optString("status", "Applied")
                card.addView(label("অবস্থা: " + status, 12f, Color.rgb(30, 115, 80), true))
                card.addView(label("পরীক্ষা: " + job.optString("examDate").ifBlank { "তারিখ ঘোষণা হয়নি" }, 12f, muted, false))
                val fee = job.optString("feeAmount").ifBlank { "উল্লেখ নেই" }
                val feeStatus = job.optString("feeStatus").ifBlank { "Not set" }
                val feeStatusLabel = when (feeStatus) {
                    "Paid" -> "পরিশোধিত"
                    "Unpaid" -> "বাকি"
                    "Pending" -> "অপেক্ষমাণ"
                    else -> "নির্ধারিত নয়"
                }
                card.addView(label("আবেদন ফি: " + fee + "    •    পেমেন্ট: " + feeStatusLabel, 12f, ink, false))
                if (job.optString("paymentDate").isNotBlank()) {
                    card.addView(label("পরিশোধের তারিখ: " + job.optString("paymentDate"), 11f, muted, false))
                }
                card.addView(button("ফি ও পেমেন্ট পরিচালনা") {
                    val amount = editField("যেমন: ১১২").apply { setText(job.optString("feeAmount")) }
                    val transaction = editField(appText("Transaction ID")).apply { setText(job.optString("transactionId")) }
                    val paymentDate = editField("পেমেন্টের তারিখ (dd-MM-yyyy)").apply { setText(job.optString("paymentDate")) }
                    val statuses = arrayOf("Not set", "Unpaid", "Paid", "Pending")
                    val statusLabels = arrayOf("নির্ধারিত নয়", "বাকি", "পরিশোধিত", "অপেক্ষমাণ")
                    val spinner = Spinner(this)
                    spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, statusLabels)
                    val oldStatus = job.optString("feeStatus", "Not set")
                    spinner.setSelection(statuses.indexOf(oldStatus).takeIf { it >= 0 } ?: 0)
                    val panel = verticalCard().apply { setPadding(12, 8, 12, 8) }
                    panel.addView(label("আবেদন ফি (টাকা)", 13f, ink, true)); panel.addView(amount)
                    panel.addView(label("পেমেন্টের অবস্থা", 13f, ink, true)); panel.addView(spinner)
                    panel.addView(label("ট্রানজেকশন আইডি (ঐচ্ছিক)", 13f, ink, true)); panel.addView(transaction)
                    panel.addView(label("পেমেন্টের তারিখ", 13f, ink, true)); panel.addView(paymentDate)
                    AlertDialog.Builder(this).setTitle("ফি ট্র্যাকার").setView(panel)
                        .setNegativeButton("বাতিল", null)
                        .setPositiveButton(appText("সংরক্ষণ")) { _, _ ->
                            job.put("feeAmount", amount.text.toString().trim())
                            job.put("feeStatus", statuses.getOrNull(spinner.selectedItemPosition) ?: "Not set")
                            job.put("transactionId", transaction.text.toString().trim())
                            job.put("paymentDate", paymentDate.text.toString().trim().ifBlank {
                                if ((spinner.selectedItem?.toString() ?: "") == "Paid") today else ""
                            })
                            apps.put(i, job)
                            saveApplications(apps)
                            showPage("Saved")
                            toast("পেমেন্টের তথ্য সংরক্ষণ হয়েছে")
                        }.show()
                }.apply { textSize = 12f; setTextColor(Color.rgb(36, 98, 174)); background = rounded(Color.rgb(235, 244, 255), 10) })
                card.addView(button("রিমাইন্ডার সেট করুন") { showReminderDialog(job, i) }.apply {
                    textSize = 12f
                    setTextColor(Color.rgb(72, 68, 155))
                    background = rounded(Color.rgb(239, 238, 255), 10)
                })
                appList.addView(card)
            }
        }
        addApplicationButton = button("+ Add Application") { showPage("Jobs"); showAddJob() }.apply {
            setTextColor(Color.rgb(54, 82, 100)); background = rounded(Color.rgb(232, 239, 242), 12)
            textSize = 13f
        }
        content.addView(addApplicationButton)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = render()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        render()
    }

    private fun showJobs() {
        heading("Job Applications")
        paragraph("Manage your applications, exams and results in one place.")
        val array = applications()
        // Primary actions replace the old My Applications / Upcoming / Results counter strip.
        val applicationActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        applicationActions.addView(button("↗  Apply Now") {
            val googleSearchUrl = "https://www.google.com/search?q=" +
                Uri.encode("Bangladesh job circular online application Teletalk")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(googleSearchUrl)))
            } catch (_: Exception) {
                toast("Unable to open Google Search.")
            }
        }.apply {
            setTextColor(Color.rgb(28, 115, 76))
            background = rounded(Color.rgb(230, 247, 237), 16)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = (52 * resources.displayMetrics.density).toInt()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * resources.displayMetrics.density).toInt() })
        content.addView(applicationActions)

        // Keep Add Application directly below Apply Now as the next clear primary action.
        content.addView(button("+  Add Application") { showAddJob() }.apply {
            setTextColor(Color.rgb(15, 91, 190))
            background = rounded(Color.rgb(225, 238, 255), 14)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = (48 * resources.displayMetrics.density).toInt()
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = (8 * resources.displayMetrics.density).toInt()
        })

        // Compact search field with only the search icon; no duplicate Search heading.
        val search = editField("").apply {
            hint = appText("Search by job")
            setSingleLine(true)
            textSize = 18f
            background = null
            setPadding(8, 0, 8, 0)
        }
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.WHITE, 16).apply {
                setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.rgb(202, 216, 238))
            }
            setPadding(10, 2, 12, 2)
            elevation = 1.5f
        }
        searchBox.addView(centerLabel("⌕", 28f, navy, true), LinearLayout.LayoutParams(44, (52 * resources.displayMetrics.density).toInt()))
        searchBox.addView(search, LinearLayout.LayoutParams(0, (52 * resources.displayMetrics.density).toInt(), 1f))
        content.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = (14 * resources.displayMetrics.density).toInt()
            bottomMargin = (8 * resources.displayMetrics.density).toInt()
        })
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var selectedFilter = "All"
        val tabs = mutableMapOf<String, TextView>()
        fun drawCards(query: String = "") {
            cards.removeAllViews()
            var count = 0
            for (i in array.length() - 1 downTo 0) {
                val job = array.optJSONObject(i) ?: continue
                val organization = job.optString("organization", "Organization")
                val post = job.optString("post")
                val status = job.optString("status", "Applied")
                val result = job.optString("resultStatus", "Awaiting")
                val examDate = job.optString("examDate")
                val hasExam = examDate.isNotBlank() && examDate != "Not announced"
                val filterMatch = when (selectedFilter) {
                    "Applied" -> status.equals("Applied", true)
                    "Exam" -> hasExam
                    "Result" -> result != "Awaiting"
                    else -> true
                }
                val q = query.trim().lowercase(Locale.getDefault())
                val searchMatch = q.isBlank() || organization.lowercase(Locale.getDefault()).contains(q) || post.lowercase(Locale.getDefault()).contains(q)
                if (!filterMatch || !searchMatch) continue
                count++
                val card = verticalCard().apply { setPadding(15, 14, 15, 14); background = rounded(Color.WHITE, 17) }
                val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(label(organization, 16f, navy, true), LinearLayout.LayoutParams(0, -2, 1f))
                val badgeText = if (result != "Awaiting") result else if (hasExam) "Exam Scheduled" else status
                val badgeColor = if (result != "Awaiting" || hasExam) Color.rgb(25, 125, 83) else Color.rgb(20, 91, 205)
                top.addView(label(badgeText, 11f, badgeColor, true).apply { setPadding(9, 6, 9, 6); background = rounded(if (badgeColor == Color.rgb(25, 125, 83)) Color.rgb(224, 246, 235) else Color.rgb(225, 238, 255), 20) })
                card.addView(top)
                card.addView(label("▣  $post", 14f, ink, true).apply { setPadding(0, 10, 0, 3) })
                card.addView(label("＃  Roll: ${job.optString("roll").ifBlank { "Not added" }}", 13f, muted, false))
                card.addView(label("▦  Exam: ${examDate.ifBlank { "Not announced" }}", 13f, muted, false).apply { setPadding(0, 3, 0, 10) })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val edit = button("✎ Edit") { showAddJob(i) }.apply { setTextColor(Color.rgb(15, 91, 220)); background = rounded(Color.rgb(235, 243, 255), 10); textSize = 12f; minHeight = (42 * resources.displayMetrics.density).toInt(); layoutParams = LinearLayout.LayoutParams(0, -2, 0.85f).apply { marginEnd = 4 } }
                val website = button("↗ Website") { val link = job.optString("url"); if (link.startsWith("https://")) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) else toast(appText("Invalid official website URL")) }.apply { setTextColor(Color.rgb(28, 115, 76)); background = rounded(Color.rgb(230, 247, 237), 10); textSize = 12f; minHeight = (42 * resources.displayMetrics.density).toInt(); layoutParams = LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = 4 } }
                val delete = button("Delete") {
                    AlertDialog.Builder(this).setTitle(appText("Delete application?")).setMessage(appText("This application will be removed from this device.")).setNegativeButton("Cancel", null).setPositiveButton(appText("Delete")) { _, _ ->
                        val updated = JSONArray()
                        for (j in 0 until array.length()) if (j != i) updated.put(array.optJSONObject(j))
                        saveApplications(updated)
                        showPage("Jobs")
                    }.show()
                }.apply { setTextColor(Color.rgb(185, 55, 65)); background = rounded(Color.rgb(255, 237, 238), 10); textSize = 12f; minHeight = (42 * resources.displayMetrics.density).toInt(); layoutParams = LinearLayout.LayoutParams(0, -2, 0.75f) }
                actions.addView(edit); actions.addView(website); actions.addView(delete)
                card.addView(actions)
                cards.addView(card)
            }
            if (count == 0) cards.addView(label(if (array.length() == 0) "No job applications yet. Tap Add Application to get started." else "No applications match this search or filter.", 13f, muted, false).apply { setPadding(8, 20, 8, 20) })
        }
        listOf("All", "Applied", "Exam", "Result").forEach { name ->
            val tab = TextView(this).apply {
                text = appText(name); gravity = Gravity.CENTER; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setPadding(12, 14, 12, 14); minHeight = (50 * resources.displayMetrics.density).toInt(); isClickable = true; isFocusable = true
                setOnClickListener {
                    selectedFilter = name
                    tabs.forEach { (key, view) -> view.setTextColor(if (key == selectedFilter) Color.WHITE else navy); view.background = rounded(if (key == selectedFilter) Color.rgb(15, 103, 242) else Color.rgb(235, 241, 250), 20) }
                    drawCards(search.text.toString())
                }
            }
            tabs[name] = tab
            filters.addView(tab, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 4 })
        }
        tabs.forEach { (key, view) -> view.setTextColor(if (key == selectedFilter) Color.WHITE else navy); view.background = rounded(if (key == selectedFilter) Color.rgb(15, 103, 242) else Color.rgb(235, 241, 250), 20) }
        content.addView(filters)
        content.addView(cards)
        drawCards()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) { drawCards(text?.toString() ?: "") }
            override fun afterTextChanged(editable: android.text.Editable?) {}
        })
    }

    private fun showAddJob(editIndex: Int? = null) {
        // Open the editor as its own page instead of appending it below the job list.
        content.removeAllViews()
        val existingArray = applications()
        val existingJob = editIndex?.let { existingArray.optJSONObject(it) }
        // Existing values must be placed in the editable text, not only used as hints.
        fun savedField(key: String, hintText: String, defaultValue: String = ""): EditText {
            return editField("").apply {
                hint = appText(hintText)
                setText(existingJob?.optString(key, defaultValue) ?: defaultValue)
            }
        }
        val organization = savedField("organization", "Organization / Department")
        val post = savedField("post", "Post Name")
        val url = savedField("url", "https://...")
        val noticeUrl = savedField("noticeUrl", "Optional notice/result link")
        val roll = savedField("roll", "Applicant roll number")
        val userId = savedField("userId", "User ID")
        val examDate = savedField("examDate", "Exam date")
        val applicationDeadline = savedField("applicationDeadline", "Application deadline (dd-MM-yyyy)")
        val paymentDeadline = savedField("paymentDeadline", "Fee payment deadline (dd-MM-yyyy)")
        val admitCardDate = savedField("admitCardDate", "Admit card download date (dd-MM-yyyy)")
        val applicationStatus = savedField("status", "Applied / Exam / Completed", "Applied")
        val resultStatus = savedField("resultStatus", "Awaiting / Passed / Failed / Published", "Awaiting")

        // Shared card layout for both Add Application and Edit Application.
        // Keep the form inside one clear white card, matching the Education Details card style.
        val density = resources.displayMetrics.density
        val box = verticalCard().apply {
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (12 * density).toInt())
            background = rounded(Color.WHITE, 18).apply {
                setStroke((density).toInt().coerceAtLeast(1), Color.rgb(218, 228, 242))
            }
            elevation = 2f * density
        }

        val formHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2, 4, 2, 12)
        }
        val formTitle = label(if (editIndex == null) "New Job Application" else "Edit Job Application", 19f, navy, true)
        formHeader.addView(formTitle, LinearLayout.LayoutParams(0, -2, 1f))
        val closeButton = TextView(this).apply {
            text = "✕"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(navy)
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(235, 241, 249), 12)
            isClickable = true
            isFocusable = true
            setPadding(12, 6, 12, 6)
            setOnClickListener { showPage("Jobs") }
        }
        formHeader.addView(closeButton, LinearLayout.LayoutParams(
            (44 * resources.displayMetrics.density).toInt(),
            (44 * resources.displayMetrics.density).toInt()
        ))
        box.addView(formHeader)

        fun addLabeledField(title: String, field: EditText) {
            val fieldLabel = label(title, 13f, Color.rgb(55, 76, 105), true)
            fieldLabel.tag = title
        fieldLabel.setPadding(2, 5, 2, 6)
            box.addView(fieldLabel, LinearLayout.LayoutParams(
                -1, -2
            ).apply {
                bottomMargin = (2 * resources.displayMetrics.density).toInt()
            })
            box.addView(field)
        }

        addLabeledField("Organization / Department", organization)
        addLabeledField("Post Name", post)
        addLabeledField("Official Application Website", url)
        addLabeledField("Notice / Result Website (Optional)", noticeUrl)
        addLabeledField("Applicant Roll Number", roll)
        addLabeledField("User ID", userId)
        addLabeledField("আবেদনের শেষ তারিখ", applicationDeadline)
        addLabeledField("ফি জমার শেষ তারিখ", paymentDeadline)
        addLabeledField("প্রবেশপত্র ডাউনলোডের তারিখ", admitCardDate)
        addLabeledField("পরীক্ষার তারিখ", examDate)
        addLabeledField("Application Status", applicationStatus)
        addLabeledField("Result Status", resultStatus)

        box.addView(button(if (editIndex == null) "Save Application" else "Update Application") {
            if (
                organization.text.isBlank() ||
                post.text.isBlank() ||
                url.text.isBlank()
            ) {
                toast("Organization, post and website are required")
                return@button
            }

            val website = url.text.toString().trim()

            if (!website.startsWith("https://")) {
                toast("Please enter a secure HTTPS website")
                return@button
            }

            val noticeWebsite = noticeUrl.text.toString().trim()
            if (noticeWebsite.isNotBlank() && !noticeWebsite.startsWith("https://")) {
                toast("Notice website must use HTTPS")
                return@button
            }

            // Start from the saved record so any additional stored fields are preserved.
            val job = if (existingJob != null) JSONObject(existingJob.toString()) else JSONObject()

            if (job.optString("applicationId").isBlank()) job.put("applicationId", java.util.UUID.randomUUID().toString())
            if (existingJob == null) job.put("trackingClosed", false)
            job.put("organization", organization.text.toString().trim())
            job.put("post", post.text.toString().trim())
            job.put("url", website)
            job.put("noticeUrl", noticeWebsite)
            job.put("roll", roll.text.toString().trim())
            job.put("userId", userId.text.toString().trim())
            job.put("applicationDeadline", applicationDeadline.text.toString().trim())
            job.put("paymentDeadline", paymentDeadline.text.toString().trim())
            job.put("admitCardDate", admitCardDate.text.toString().trim())
            job.put("examDate", examDate.text.toString().trim())
            job.put("status", applicationStatus.text.toString().trim().ifBlank { "Applied" })
            job.put("resultStatus", resultStatus.text.toString().trim().ifBlank { "Awaiting" })
            job.put("applicationDate", existingJob?.optString("applicationDate", today) ?: today)
            job.put("createdAt", existingJob?.optLong("createdAt", System.currentTimeMillis()) ?: System.currentTimeMillis())

            val updatedArray = applications()
            if (editIndex != null && editIndex in 0 until updatedArray.length()) {
                updatedArray.put(editIndex, job)
            } else {
                updatedArray.put(job)
            }
            saveApplications(updatedArray)
            scheduleRemindersForJob(job)
            // Immediately scan the saved institution for exam and result updates.
            NoticeWorker.checkNow(this)

            toast(if (editIndex == null) "Job application saved" else "Application updated")
            showPage("Jobs")
        })

        content.addView(box, LinearLayout.LayoutParams(-1, -2).apply {
            val sideSpace = (4 * resources.displayMetrics.density).toInt()
            leftMargin = sideSpace
            rightMargin = sideSpace
            topMargin = (8 * resources.displayMetrics.density).toInt()
            bottomMargin = (12 * resources.displayMetrics.density).toInt()
        })
    }
        // --------------------------------------------------
    // PUBLIC JOB CIRCULARS
    // --------------------------------------------------

    private fun showJobCirculars() {
        content.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        // Clean Demo A: compact header, search, four category filters and simple circular cards.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerText.addView(label("চাকরি", 23f, ink, true))
        headerText.addView(label("আপনার পছন্দের চাকরি খুঁজুন", 12f, muted, false))
        header.addView(headerText, LinearLayout.LayoutParams(0, -2, 1f))
        val filterButton = TextView(this).apply {
            text = "☷"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(navy)
            background = rounded(Color.rgb(241, 243, 250), 12)
            setPadding((12 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt())
            isClickable = true
            isFocusable = true
            contentDescription = appText("Filter jobs")
        }
        header.addView(filterButton, LinearLayout.LayoutParams((44 * resources.displayMetrics.density).toInt(), (44 * resources.displayMetrics.density).toInt()))
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (14 * resources.displayMetrics.density).toInt()
        })

        val search = editField("").apply {
            hint = appText("চাকরি বা প্রতিষ্ঠানের নাম লিখুন")
            setSingleLine(true)
            textSize = 14f
            background = null
            setPadding((8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt(), 0)
        }
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.WHITE, 14).apply {
                setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(226, 231, 240))
            }
            setPadding((10 * resources.displayMetrics.density).toInt(), (2 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (2 * resources.displayMetrics.density).toInt())
        }
        searchBox.addView(centerLabel("⌕", 24f, muted, true),
            LinearLayout.LayoutParams((34 * resources.displayMetrics.density).toInt(), (48 * resources.displayMetrics.density).toInt()))
        searchBox.addView(search, LinearLayout.LayoutParams(0, (48 * resources.displayMetrics.density).toInt(), 1f))
        content.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (14 * resources.displayMetrics.density).toInt()
        })

        val categories = listOf("সব চাকরি", "সরকারি", "বেসরকারি", "ব্যাংক")
        var selectedCategory = categories.first()
        var sortByDeadline = false
        val categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryRow)
        }
        val categoryViews = linkedMapOf<String, TextView>()
        val status = label("সার্কুলার লোড হচ্ছে...", 11f, muted, false)
        val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun styleCategory(view: TextView, selected: Boolean) {
            view.setTextColor(if (selected) Color.WHITE else Color.rgb(82, 87, 105))
            view.background = rounded(
                if (selected) Color.rgb(91, 105, 190) else Color.rgb(244, 245, 249), 18
            )
        }

        fun renderFromCache() {
            cards.removeAllViews()
            val items = try {
                JSONArray(prefs.getString("job_circulars_cache", "[]"))
            } catch (_: Exception) { JSONArray() }
            val query = search.text.toString().trim().lowercase(Locale.ROOT)
            val filtered = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                .filter { item ->
                    val deadline = item.optString("applyDeadline")
                    if (!JobCircularFilters.isApplicationDeadlineActive(deadline)) return@filter false
                    val type = JobCircularFilters.categoryOf(item)
                    val categoryMatch = when (selectedCategory) {
                        "সব চাকরি" -> true
                        "সরকারি" -> type.contains("সরকারি") && !type.contains("বেসরকারি")
                        "বেসরকারি" -> type.contains("বেসরকারি")
                        "ব্যাংক" -> type.contains("ব্যাংক") ||
                            (item.optString("title") + " " + item.optString("source")).contains("bank", true)
                        else -> true
                    }
                    val searchable = (item.optString("title") + " " +
                        item.optString("details") + " " + item.optString("source"))
                        .lowercase(Locale.ROOT)
                    categoryMatch && (query.isBlank() || searchable.contains(query))
                }.sortedWith(
                    compareBy<JSONObject> { item ->
                        when {
                            item.optString("source").contains("teletalk", ignoreCase = true) -> 0
                            JobCircularFilters.categoryOf(item) == "ব্যাংক" -> 2
                            JobCircularFilters.categoryOf(item) != "বেসরকারি" -> 1
                            else -> 3
                        }
                    }.thenBy { item ->
                        if (sortByDeadline) {
                            parseCircularDate(item.optString("applyDeadline"))?.time ?: Long.MAX_VALUE
                        } else {
                            -(parseCircularDate(item.optString("publishedDate"))?.time ?: 0L)
                        }
                    }
                )

            val activeCount = (0 until items.length()).count { index ->
                items.optJSONObject(index)?.let {
                    isApplicationDeadlineActive(it.optString("applyDeadline"))
                } == true
            }
            status.text = appText("মোট " + filtered.size + "টি • চলমান " + activeCount + "টি")

            if (filtered.isEmpty()) {
                cards.addView(label(
                    if (items.length() == 0) "এখনো কোনো চলমান সার্কুলার পাওয়া যায়নি।"
                    else "এই অনুসন্ধান বা ক্যাটাগরিতে কোনো চাকরি পাওয়া যায়নি।",
                    13f, muted, false
                ).apply { setPadding((8 * resources.displayMetrics.density).toInt(), (22 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (22 * resources.displayMetrics.density).toInt()) })
                return
            }

            filtered.forEach { item ->
                val title = item.optString("title", "চাকরির বিজ্ঞপ্তি")
                val deadline = item.optString("applyDeadline", "উল্লেখ নেই")
                val card = verticalCard().apply {
                    setPadding((13 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt())
                    background = rounded(Color.WHITE, 15).apply {
                        setStroke((1 * resources.displayMetrics.density).toInt(), Color.rgb(232, 234, 241))
                    }
                    elevation = (1 * resources.displayMetrics.density).toInt().toFloat()
                }
                card.addView(label(title, 14f, ink, true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val openingDate = item.optString("applyStartDate")
                val notStarted = openingDate.isNotBlank() && (parseCircularDate(openingDate)?.after(Date()) == true)
                meta.addView(label(if (notStarted) "আবেদন শুরুর অপেক্ষায়" else "চলমান", 11f, Color.rgb(38, 133, 91), true),
                    LinearLayout.LayoutParams(0, -2, 1f))
                meta.addView(label("শেষ তারিখ: $deadline", 10f, muted, false).apply {
                    maxLines = 1
                    gravity = Gravity.END
                })
                card.addView(meta)
                val apply = button("বিস্তারিত ও আবেদন ↗") {
                    openCircularDetails(item, "Job Circulars")
                }.apply {
                    textSize = 11f
                    minHeight = (38 * resources.displayMetrics.density).toInt()
                    setTextColor(Color.rgb(70, 85, 151))
                    background = rounded(Color.rgb(241, 243, 250), 10)
                    layoutParams = LinearLayout.LayoutParams(-1, (38 * resources.displayMetrics.density).toInt()).apply {
                        topMargin = (8 * resources.displayMetrics.density).toInt()
                    }
                }
                card.addView(apply)
                cards.addView(card)
            }
        }

        categories.forEach { category ->
            val chip = TextView(this).apply {
                text = appText(category)
                gravity = Gravity.CENTER
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setPadding((13 * resources.displayMetrics.density).toInt(), (9 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt(), (9 * resources.displayMetrics.density).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedCategory = category
                    categoryViews.forEach { (name, view) ->
                        styleCategory(view, name == selectedCategory)
                    }
                    renderFromCache()
                }
            }
            categoryViews[category] = chip
            categoryRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = (7 * resources.displayMetrics.density).toInt()
            })
            styleCategory(chip, category == selectedCategory)
        }
        content.addView(categoryScroll, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (18 * resources.displayMetrics.density).toInt()
        })

        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listHeader.addView(label("সর্বশেষ চাকরি", 16f, ink, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        listHeader.addView(TextView(this).apply {
            text = appText("তারিখ অনুযায়ী")
            textSize = 11f
            setTextColor(navy)
            gravity = Gravity.CENTER
            setPadding((8 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (7 * resources.displayMetrics.density).toInt())
            background = rounded(Color.rgb(244, 245, 249), 9)
            isClickable = true
            setOnClickListener {
                sortByDeadline = !sortByDeadline
                text = appText(if (sortByDeadline) "শেষ তারিখ আগে" else "তারিখ অনুযায়ী")
                renderFromCache()
            }
        })
        content.addView(listHeader, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (8 * resources.displayMetrics.density).toInt()
        })
        content.addView(status)
        content.addView(cards)
        renderFromCache()
        filterButton.setOnClickListener {
            val choices = arrayOf(appText("সর্বশেষ আগে"), appText("শেষ তারিখ আগে"))
            AlertDialog.Builder(this@MainActivity)
                .setTitle(appText("চাকরি সাজান"))
                .setItems(choices) { _, which ->
                    sortByDeadline = which == 1
                    renderFromCache()
                }.show()
        }

        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderFromCache()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // Collect directly from Teletalk. Circular discovery must not depend on Firebase.
        Thread {
            val fresh = fetchLatestJobCirculars()
            runOnUiThread {
                if (currentPage != "Job Circulars" || !status.isAttachedToWindow) return@runOnUiThread
                val cached = try {
                    JSONArray(prefs.getString("job_circulars_cache", "[]"))
                } catch (_: Exception) { JSONArray() }
                if (fresh.length() > 0) {
                    prefs.edit().putString(
                        "job_circulars_cache", mergeCircularArrays(cached, fresh).toString()
                    ).putLong("last_circular_sync_time", System.currentTimeMillis()).apply()
                }
                renderFromCache()
                status.text = if (fresh.length() > 0) {
                    val current = try {
                        JSONArray(prefs.getString("job_circulars_cache", "[]"))
                    } catch (_: Exception) { JSONArray() }
                    val count = (0 until current.length()).count { index ->
                        current.optJSONObject(index)?.let {
                            isApplicationDeadlineActive(it.optString("applyDeadline"))
                        } == true
                    }
                    appText("আপডেট হয়েছে • চলমান " + count + "টি সার্কুলার")
                } else if (cached.length() > 0) {
                    appText("সেভ করা সার্কুলার দেখানো হচ্ছে • নতুন উৎসে আপডেট পাওয়া যায়নি")
                } else {
                    appText("সার্কুলার লোড হয়নি। ইন্টারনেট বা অফিসিয়াল উৎস পরীক্ষা করুন।")
                }
            }
        }.start()
    }

    private fun normalizeCircularDate(rawDate: String): String =
        JobCircularFilters.normalizeCircularDate(rawDate)

    private fun parseCircularDate(rawDate: String): Date? =
        JobCircularFilters.parseCircularDate(rawDate)

    private fun isApplicationDeadlineActive(rawDate: String): Boolean =
        JobCircularFilters.isApplicationDeadlineActive(rawDate)

    private fun isCircularRecent(rawDate: String): Boolean =
        JobCircularFilters.isCircularRecent(rawDate)

    private fun loadJobCirculars(force: Boolean) {
        if (currentPage == "Job Circulars") showPage("Job Circulars")
        refreshCircularCacheIfDue(force = force)
    }

    private fun fetchLatestJobCirculars(): JSONArray {
        val collected = mutableListOf<JSONObject>()
        val seenUrls = mutableSetOf<String>()
        val seenVacancies = mutableSetOf<String>()

        val allowedDomains = setOf(
            "teletalk.com.bd",
            "alljobs.teletalk.com.bd",
            "bdjobs.com",
            "chakri.com",
            "skill.jobs",
            "jobs.com.bd",
            "brac.net",
            "aci-bd.com",
            "grameenphone.com",
            "robi.com.bd",
            "squaregroup.com",
            "jobsbangladesh.gov.bd",
            "bpsc.gov.bd",
            "notices.bpsc.gov.bd",
            "circulars.bpsc.gov.bd",
            "erecruitment.bb.org.bd",
            "erecruitment.bcc.gov.bd",
            "notices.ntrca.gov.bd",
            "dpe.gov.bd",
            "bjsc.gov.bd",
            "bankasia-bd.com",
            "pubalibangla.com",
            "citybankplc.com",
            "ebl.bdjobs.com",
            "bracbank.com",
            "ucb.com.bd"
        )

        fun isOfficialUrl(raw: String): Boolean {
            return try {
                val parsed = URL(raw)
                val host = parsed.host.lowercase(Locale.ROOT)
                parsed.protocol.equals("https", true) &&
                    allowedDomains.any { host == it || host.endsWith(".$it") }
            } catch (_: Exception) { false }
        }

        fun add(source: String, title: String, publishedDate: String, applyDeadline: String,
                details: String, url: String, applyStartDate: String = "") {
            val titleAlreadyBangla = title.any { it.code in 0x0980..0x09FF }
            val banglaTitle = if (titleAlreadyBangla) title.trim() else {
                Regex("""[\u0980-\u09FF][^.!?।\n]{3,180}""")
                    .findAll(details)
                    .map { it.value.trim().replace(Regex("\\s+"), " ") }
                    .firstOrNull { candidate ->
                        candidate.any { it.code in 0x0980..0x09FF } &&
                            Regex("""(নিয়োগ|নিয়োগ|চাকরি|সার্কুলার|আবেদন|পদে|শিক্ষক|কর্মকর্তা|কর্মচারী)""").containsMatchIn(candidate)
                    }
            }
            val cleanTitle = (banglaTitle ?: title).trim().replace(Regex("\\s+"), " ")
            // Teletalk's live-jobs table still publishes some organisation links as HTTP.
            // Accept only our allow-listed official domains, then upgrade those links to HTTPS.
            val cleanUrl = url.trim().let { raw ->
                try {
                    val parsed = URL(raw)
                    val host = parsed.host.lowercase(Locale.ROOT)
                    val approvedHost = allowedDomains.any { host == it || host.endsWith(".$it") }
                    if (approvedHost && parsed.protocol.equals("http", true)) {
                        "https://" + raw.substringAfter("://")
                    } else raw
                } catch (_: Exception) { raw }
            }
            val cleanPublished = publishedDate.trim()
            val cleanDeadline = applyDeadline.trim()
            val deadlineDate = parseCircularDate(cleanDeadline)
            val startDate = parseCircularDate(applyStartDate)
            val deadlineIsOpen = deadlineDate != null && isApplicationDeadlineActive(cleanDeadline)
            val announcedBeforeOpening = startDate != null && startDate.after(Date()) && deadlineDate != null && deadlineDate.after(startDate)
            if (cleanTitle.length < 4 || !isOfficialUrl(cleanUrl) || (!deadlineIsOpen && !announcedBeforeOpening)) return

            val normalizedUrl = cleanUrl.substringBefore("#").trimEnd('/')
            val vacancyKey = cleanTitle.lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}]"), "") + "|" +
                (parseCircularDate(cleanDeadline)?.time ?: cleanDeadline.lowercase(Locale.ROOT))
            if (normalizedUrl in seenUrls || vacancyKey in seenVacancies) return
            seenUrls.add(normalizedUrl)
            seenVacancies.add(vacancyKey)
            collected.add(JSONObject().apply {
                put("source", source)
                put("title", cleanTitle.take(180))
                put("publishedDate", cleanPublished)
                put("applyDeadline", cleanDeadline)
                if (applyStartDate.isNotBlank()) put("applyStartDate", applyStartDate.trim())
                put("applicationStatus", if (announcedBeforeOpening) "upcoming" else "live")
                put("details", details.trim().take(500))
                put("url", cleanUrl)
            })
        }

        // Teletalk VAS live-application register. Parse every table and infer
        // dates/status/link from each row instead of relying on one table's fixed
        // header order. This is the primary Teletalk source.
        try {
            val vasUrl = "https://vas.teletalk.com.bd/clientLivejobs.php"
            val doc = org.jsoup.Jsoup.connect(vasUrl)
                .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9,bn;q=0.8")
                .timeout(25000)
                .maxBodySize(5 * 1024 * 1024)
                .get()

            val dateToken = Regex(
                """(?i)(?:\d{1,2}[-/. ]+[\p{L}]{3,12}[-/. ]+\d{4}|\d{1,2}\s+[\p{L}]{3,12}\s+\d{4}|[\p{L}]{3,12}\s+\d{1,2},?\s+\d{4}|\d{1,4}[-/. ]\d{1,2}[-/. ]\d{2,4}|[০-৯]{1,4}[-/. ]+[০-৯]{1,2}[-/. ]+[০-৯]{2,4})"""
            )
            var scannedRows = 0
            var liveRows = 0
            var acceptedRows = 0
            var rejectedRows = 0
            val tables = doc.select("table")
            android.util.Log.i(
                "AliJobTracker",
                "Teletalk VAS response: title=${doc.title()}, tables=${tables.size}, url=${doc.location()}"
            )

            for (table in tables) {
                val rows = table.select("tr")
                val header = rows.firstOrNull()?.select("th,td")
                    ?.map { it.text().replace(Regex("\\s+"), " ").trim().lowercase(Locale.ROOT) }
                    .orEmpty()

                fun headerIndex(vararg terms: String): Int =
                    header.indexOfFirst { cell -> terms.any { cell.contains(it) } }

                val orgIndex = headerIndex("organization name", "organisation name", "organization", "organisation")
                val shortIndex = headerIndex("short name", "short")
                val startIndex = headerIndex("start date", "application start", "start")
                val endIndex = headerIndex("end date", "application end", "deadline", "end")

                for (row in rows) {
                    val cells = row.select("th,td")
                    if (cells.isEmpty()) continue
                    scannedRows++
                    val texts = cells.map { it.text().replace(Regex("\\s+"), " ").trim() }
                            val statusIndex = texts.indexOfFirst { value ->
                        Regex("""(?i)\b(live|running|open|active)\b|চলমান|আবেদন\s*চলছে""").containsMatchIn(value)
                    }
                    val rowText = row.text().replace(Regex("\\s+"), " ").trim()
                    val hasLiveStatus = statusIndex >= 0 ||
                        Regex("""(?i)\b(live|running|open|active)\b|চলমান|আবেদন\s*চলছে""").containsMatchIn(rowText)
                    // clientLivejobs.php is already the official LIVE register. Some
                    // rows render the status as an image/icon, so text-only status
                    // detection must not discard a valid Teletalk application row.
                    val hasTeletalkApplyLink = row.select("a[href], [data-href], [data-url]").any { element ->
                        listOf("href", "data-href", "data-url").any { attribute ->
                            val raw = element.attr(attribute).trim()
                            try {
                                val resolved = if (raw.startsWith("http", true)) URL(raw)
                                    else URL(URL(element.baseUri()), raw)
                                val host = resolved.host.lowercase(Locale.ROOT)
                                host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd")
                            } catch (_: Exception) { false }
                        }
                    }
                    if (!hasLiveStatus && !hasTeletalkApplyLink) continue
                    liveRows++

                    val dates = (texts + rowText).mapNotNull { value ->
                        val token = dateToken.find(value)?.value ?: return@mapNotNull null
                        val parsed = parseCircularDate(token) ?: return@mapNotNull null
                        token to parsed
                    }.distinctBy { it.second.time }.sortedBy { it.second.time }

                    val startDate = texts.getOrNull(startIndex)?.takeIf { parseCircularDate(it) != null }
                        ?: dates.firstOrNull()?.first.orEmpty()
                    val endDate = texts.getOrNull(endIndex)?.takeIf { parseCircularDate(it) != null }
                        ?: dates.lastOrNull()?.first.orEmpty()

                    val linkCandidates = buildList {
                        row.select("a[href], [data-href], [data-url]").forEach { element ->
                            listOf("href", "data-href", "data-url").forEach { attribute ->
                                val raw = element.attr(attribute).trim()
                                if (raw.isNotBlank()) add(if (raw.startsWith("http", true)) raw else try {
                                    URL(URL(element.baseUri()), raw).toString()
                                } catch (_: Exception) { raw })
                            }
                        }
                        Regex("""https?://[^\s"'<>]+""").findAll(rowText)
                            .forEach { add(it.value.trimEnd('.', ',', ')', ']')) }
                    }
                    val link = linkCandidates.map { it.trim() }
                        .firstOrNull { candidate ->
                            try {
                                val parsed = URL(candidate)
                                val host = parsed.host.lowercase(Locale.ROOT)
                                (host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd")) &&
                                    host != "vas.teletalk.com.bd" &&
                                    parsed.protocol in setOf("http", "https")
                            } catch (_: Exception) { false }
                        }.orEmpty()

                    fun usableName(value: String): Boolean {
                        val clean = value.trim()
                        if (clean.length < 3 || clean.equals("logo", true)) return false
                        if (parseCircularDate(clean) != null) return false
                        if (Regex("""(?i)^(live|running|open|status|organization|organisation|short name|start date|end date|weblink|website|চলমান)$""").matches(clean)) return false
                        return true
                    }

                    val beforeStatus = texts.indices
                        .filter { statusIndex < 0 || it < statusIndex }
                        .map { texts[it] }
                    val organization = texts.getOrNull(orgIndex)?.takeIf { usableName(it) }
                        ?: beforeStatus.firstOrNull { usableName(it) }
                        ?: row.select("a").firstOrNull()?.text()?.takeIf { usableName(it) }
                        .orEmpty()
                    val shortName = texts.getOrNull(shortIndex)?.takeIf { usableName(it) }
                        ?: beforeStatus.firstOrNull { it != organization && usableName(it) }
                        .orEmpty()

                    if (endDate.isBlank() || link.isBlank()) {
                        rejectedRows++
                        android.util.Log.w(
                            "AliJobTracker",
                            "Teletalk VAS row rejected: org='${organization}', start='${startDate}', end='${endDate}', link='${link}', cells=${texts.joinToString(" | ")}"
                        )
                        continue
                    }

                    val title = when {
                        organization.isNotBlank() && shortName.isNotBlank() -> "$organization ($shortName)"
                        organization.isNotBlank() -> organization
                        else -> row.select("a").firstOrNull()?.text()?.takeIf { it.length >= 4 }
                            ?: "Teletalk Live Circular"
                    }
                    val before = collected.size
                    add(
                        "Teletalk Live Application",
                        title,
                        startDate,
                        endDate,
                        "Teletalk official live application portal. Application window: $startDate - $endDate. Status: Live.",
                        link
                    )
                    if (collected.size > before) {
                        acceptedRows++
                    } else {
                        rejectedRows++
                        android.util.Log.w(
                            "AliJobTracker",
                            "Teletalk VAS row not added after validation: title='${title}', deadline='${endDate}', link='${link}'"
                        )
                    }
                }
            }

            android.util.Log.i(
                "AliJobTracker",
                "Teletalk VAS summary: tables=${tables.size}, scannedRows=${scannedRows}, liveRows=${liveRows}, accepted=${acceptedRows}, rejected=${rejectedRows}"
            )
            if (tables.isEmpty() || liveRows == 0) {
                android.util.Log.w(
                    "AliJobTracker",
                    "Teletalk VAS page returned no parseable Live rows. HTML length=${doc.html().length}"
                )
            }
        } catch (e: Exception) {
            android.util.Log.e("AliJobTracker", "Teletalk VAS primary source failed", e)
        }

        // AllJobs by Teletalk: collect the complete Government Jobs live listing,
        // following pagination instead of scraping only the portal homepage.
        val allJobsDeadlineLabel = Regex("""(?i)(?:application\s+end\s+date|শেষ\s+তারিখ|আবেদনের\s+শেষ\s+তারিখ)\s*:?\s*(\d{1,2}[./ -](?:\d{1,2}|[A-Za-z]{3,9})[./ ,-]\d{2,4}|\d{4}-\d{2}-\d{2})""")
        try {
            val base = "https://alljobs.teletalk.com.bd/jobs?orgid=1&keyword=&posted=YES"
            val maxPages = 12
            for (page in 1..maxPages) {
                val pageUrl = if (page == 1) base else "$base&page=$page"
                val doc = org.jsoup.Jsoup.connect(pageUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                    .timeout(6500)
                    .maxBodySize(4 * 1024 * 1024)
                    .get()

                val jobLinks = doc.select("a[href]")
                    .map { it to it.absUrl("href").substringBefore("#").substringBefore("?").trimEnd('/') }
                    .filter { (_, href) ->
                        try {
                            val parsed = URL(href)
                            val path = parsed.path.lowercase(Locale.ROOT)
                            (parsed.host.equals("alljobs.teletalk.com.bd", true) ||
                                parsed.host.equals("teletalk.com.bd", true) ||
                                parsed.host.lowercase(Locale.ROOT).endsWith(".teletalk.com.bd")) &&
                                path.contains("job") &&
                                Regex("""(?i)(?:^|/)(?:gjob)?\d{3,}(?:/|$)""").containsMatchIn(path)
                        } catch (_: Exception) { false }
                    }
                    .distinctBy { it.second }

                android.util.Log.i("AliJobTracker", "AllJobs page=$page links=${jobLinks.size} title='${doc.title()}'")
                if (jobLinks.isEmpty()) {
                    if (page == 1) {
                        val sampleLinks = doc.select("a[href]").map { it.absUrl("href") }
                            .filter { it.contains("job", true) }.take(12)
                        android.util.Log.w("AliJobTracker", "AllJobs listing has no recognized job links; samples=$sampleLinks; htmlLength=${doc.html().length}")
                    }
                    break
                }

                for ((anchor, detailUrl) in jobLinks) {
                    try {
                        var card: org.jsoup.nodes.Element? = anchor
                        var cardText = anchor.text()
                        repeat(6) {
                            val parent = card?.parent() ?: return@repeat
                            val candidate = parent.text().replace(Regex("\\s+"), " ").trim()
                            if (candidate.length > cardText.length && candidate.length <= 2500) {
                                card = parent
                                cardText = candidate
                            }
                        }
                        val title = sequenceOf(
                            anchor.text().trim(),
                            card?.select("h1,h2,h3,h4,.job-title,.title")?.firstOrNull()?.text()?.trim().orEmpty()
                        ).firstOrNull { it.length in 4..180 &&
                            !Regex("""(?i)^(details?|view|apply(?: now)?|read more)$""").matches(it) }
                            ?: cardText.take(180)

                        var deadline = allJobsDeadlineLabel.find(cardText)?.groupValues?.getOrNull(1).orEmpty()
                        if (deadline.isBlank()) {
                            val daysLeft = Regex("""(?i)(\d{1,3})\s+days?\s+left""")
                                .find(cardText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                            if (daysLeft != null) {
                                deadline = SimpleDateFormat("dd MMM yyyy", Locale.US).format(
                                    java.util.Calendar.getInstance().apply {
                                        add(java.util.Calendar.DAY_OF_YEAR, daysLeft)
                                    }.time
                                )
                            }
                        }

                        var details = cardText
                        if (deadline.isBlank()) {
                            val detailDoc = org.jsoup.Jsoup.connect(detailUrl)
                                .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                                .timeout(7000).maxBodySize(2 * 1024 * 1024).get()
                            details = detailDoc.text().replace(Regex("\\s+"), " ").take(2500)
                            deadline = Regex("""(?i)Application End Date\s*:?\s*(\d{4}-\d{2}-\d{2}(?:\s+\d{1,2}:\d{2}\s*[AP]M)?)""")
                                .find(details)?.groupValues?.getOrNull(1).orEmpty()
                            if (deadline.isBlank()) {
                                deadline = allJobsDeadlineLabel.find(details)?.groupValues?.getOrNull(1).orEmpty()
                            }
                        }

                        val published = Regex("""\d{4}-\d{2}-\d{2}""")
                            .find(cardText)?.value.orEmpty()
                        add("AllJobs by Teletalk", title, published, deadline, details, detailUrl)
                    } catch (e: Exception) {
                        android.util.Log.w("AliJobTracker", "Could not read AllJobs item: $detailUrl", e)
                    }
                }

                // Stop when the portal's pagination has no next page.
                val hasNext = doc.select("a[rel=next], .pagination a, nav a")
                    .any { link ->
                        val text = link.text().trim().lowercase(Locale.ROOT)
                        val href = link.absUrl("href")
                        (text == "next" || text == "›" || text == "»" ||
                            (href.contains("page=") && (href.substringAfter("page=").substringBefore("&").toIntOrNull() ?: 0) > page))
                    }
                if (!hasNext) break
            }
        } catch (e: Exception) {
            android.util.Log.w("AliJobTracker", "AllJobs live jobs listing unavailable", e)
        }

        // Temporary Teletalk-only mode: keep the direct VAS live register and
        // AllJobs by Teletalk, but do not crawl any other government, bank or job source.
        // No organization/category/title cap: show every active record collected
        // from Teletalk-hosted application pages.
        val teletalkOnly = collected.filter { isTeletalkCircular(it) }
        android.util.Log.i(
            "AliJobTracker",
            "Teletalk-only feed: totalCollected=${collected.size}, accepted=${teletalkOnly.size}; other sources skipped"
        )
        return JSONArray().also { result -> teletalkOnly.forEach { result.put(it) } }

        // Verified official portals. Each is isolated: one failed website cannot stop
        // the remaining sources or erase the last successful cache.
        val officialSources = listOf(
            Triple("AllJobs by Teletalk", "https://alljobs.teletalk.com.bd/", setOf("alljobs.teletalk.com.bd", "teletalk.com.bd")),
            Triple("Bdjobs", "https://www.bdjobs.com/", setOf("bdjobs.com")),
            Triple("Chakri.com", "https://chakri.com/", setOf("chakri.com")),
            Triple("Skill Jobs", "https://skill.jobs/", setOf("skill.jobs")),
            Triple("Jobs.com.bd", "https://jobs.com.bd/", setOf("jobs.com.bd")),
            Triple("Teletalk Jobs", "https://jobs.teletalk.com.bd/", setOf("teletalk.com.bd")),
            Triple("BPSC Notices", "https://notices.bpsc.gov.bd/", setOf("bpsc.gov.bd")),
            Triple("BPSC Circulars", "https://circulars.bpsc.gov.bd/", setOf("bpsc.gov.bd")),
            Triple("Bangladesh Government Jobs Portal", "https://jobsbangladesh.gov.bd/", setOf("jobsbangladesh.gov.bd")),
            Triple("Bangladesh Bank e-Recruitment", "https://erecruitment.bb.org.bd/", setOf("erecruitment.bb.org.bd")),
            Triple("Bangladesh Computer Council e-Recruitment", "https://erecruitment.bcc.gov.bd/", setOf("erecruitment.bcc.gov.bd")),
            Triple("NTRCA Notices", "https://notices.ntrca.gov.bd/", setOf("ntrca.gov.bd")),
            Triple("Directorate of Primary Education", "https://www.dpe.gov.bd/", setOf("dpe.gov.bd")),
            Triple("Bangladesh Judicial Service Commission", "https://bjsc.gov.bd/", setOf("bjsc.gov.bd")),
            Triple("Bank Asia Careers", "https://www.bankasia-bd.com/career/", setOf("bankasia-bd.com")),
            Triple("Pubali Bank Careers", "https://www.pubalibangla.com/CAREER", setOf("pubalibangla.com")),
            Triple("City Bank Careers", "https://www.citybankplc.com/life-at-city-evp/propositions/city-careers", setOf("citybankplc.com")),
            Triple("Eastern Bank Careers", "https://ebl.bdjobs.com/", setOf("ebl.bdjobs.com")),
            Triple("BRAC Bank Careers", "https://bracbank.com/en/career", setOf("bracbank.com")),
            Triple("BRAC Careers", "https://careers.brac.net/", setOf("brac.net")),
            Triple("ACI Careers", "https://www.aci-bd.com/", setOf("aci-bd.com")),
            Triple("Grameenphone Careers", "https://www.grameenphone.com/", setOf("grameenphone.com")),
            Triple("Robi Careers", "https://www.robi.com.bd/", setOf("robi.com.bd")),
            Triple("Square Group Careers", "https://www.squaregroup.com/", setOf("squaregroup.com")),
            Triple("United Commercial Bank Careers", "https://www.ucb.com.bd/career/opportunity-details", setOf("ucb.com.bd"))
        )

        val datePattern = """(?:\d{1,2}[-/. ]+[A-Za-z]{3,9}[-/. ]+\d{4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{4}|[A-Za-z]{3,9}\s+\d{1,2},?\s+\d{4}|\d{1,4}[-/. ]\d{1,2}[-/. ]\d{2,4}|[০-৯]{1,4}[-/. ]+[০-৯]{1,2}[-/. ]+[০-৯]{2,4}|[০-৯]{1,2}\s+[\p{L}]{2,20}\s+[০-৯]{4})"""
        val deadlineLabel = Regex(
            """(?i)(?:last\s*date(?:\s*of\s*application)?|application\s*deadline|apply\s*(?:before|by|till|until)|closing\s*date|deadline|আবেদনের\s*শেষ\s*তারিখ|আবেদনের\s*শেষ|শেষ\s*তারিখ|আবেদনের\s*সময়সীমা)\s*[:：\-]?\s*($datePattern)"""
        )
        val startDateLabel = Regex(
            """(?i)(?:application\s*(?:start|opening)\s*date|apply\s*from|starting\s*date|আবেদন\s*শুরুর\s*তারিখ|আবেদন\s*শুরু|আবেদন\s*গ্রহণ\s*শুরু)\s*[:：\-]?\s*($datePattern)"""
        )
        val jobWords = Regex(
            """(?i)(job|career|recruit|vacan|circular|application|নিয়োগ|নিয়োগ|চাকরি|সার্কুলার|আবেদন|পদে)"""
        )

        for ((sourceName, pageUrl, sourceDomains) in officialSources) {
            try {
                val doc = org.jsoup.Jsoup.connect(pageUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                    .timeout(6500)
                    .maxBodySize(3 * 1024 * 1024)
                    .get()

                // Inspect official listing links and their nearby table/card text.
                for (link in doc.select("a[href]")) {
                    val target = link.absUrl("href").trim()
                    if (target.isBlank()) continue
                    val host = try { URL(target).host.lowercase(Locale.ROOT) } catch (_: Exception) { "" }
                    // The listing page itself is an approved official source. If its
                    // application button points to an external ATS, keep the official
                    // listing URL rather than exposing an unverified third-party target.
                    val permitted = sourceDomains.any { host == it || host.endsWith(".$it") } ||
                        isOfficialUrl(target) || target.startsWith("https://")
                    if (!permitted || !target.startsWith("https://")) continue
                    val circularLink = if (isOfficialUrl(target)) target else pageUrl

                    val anchorText = link.text().trim()
                    val context = buildString {
                        append(anchorText)
                        var parent = link.parent()
                        var depth = 0
                        while (parent != null && depth < 4) {
                            val parentText = parent.text().trim()
                            if (parentText.length > length) append(" ").append(parentText)
                            parent = parent.parent()
                            depth++
                        }
                    }.replace(Regex("\\s+"), " ").take(1800)

                    if (!jobWords.containsMatchIn(context)) continue
                    val deadline = deadlineLabel.find(context)?.groupValues?.getOrNull(1).orEmpty()
                    val applyStart = startDateLabel.find(context)?.groupValues?.getOrNull(1).orEmpty()
                    val futureOpening = parseCircularDate(applyStart)?.after(Date()) == true
                    if (deadline.isBlank() || (!isApplicationDeadlineActive(deadline) && !futureOpening)) continue

                    val genericLinkLabel = Regex(
                        """(?i)^(details?|view|download|apply(?: now)?|read more|click here|বিস্তারিত|ডাউনলোড|আবেদন)$"""
                    )
                    val rowTitle = link.parents()
                        .firstOrNull { it.tagName().equals("tr", true) }
                        ?.select("td,th")?.firstOrNull()?.text().orEmpty()
                    val title = when {
                        anchorText.length in 4..180 && !genericLinkLabel.matches(anchorText) -> anchorText
                        rowTitle.length in 4..180 && !genericLinkLabel.matches(rowTitle) -> rowTitle
                        else -> context.split(" | ", " • ", " - ")
                            .firstOrNull { it.length in 4..180 && jobWords.containsMatchIn(it) &&
                                !genericLinkLabel.matches(it) }
                            ?: ""
                    }
                    if (title.isBlank()) continue
                    val published = Regex(datePattern).findAll(context)
                        .map { it.value }.firstOrNull { it != deadline }.orEmpty()
                    add(sourceName, title, published, deadline, context, circularLink, applyStart)
                }

                // Some portals publish circulars as table rows with a separate
                // "Apply" link. Parse row context as a second, deduplicated pass.
                for (row in doc.select("table tr")) {
                    val context = row.text().replace(Regex("\\s+"), " ").trim()
                    if (!jobWords.containsMatchIn(context)) continue
                    val deadline = deadlineLabel.find(context)?.groupValues?.getOrNull(1).orEmpty()
                    val applyStart = startDateLabel.find(context)?.groupValues?.getOrNull(1).orEmpty()
                    val futureOpening = parseCircularDate(applyStart)?.after(Date()) == true
                    if (deadline.isBlank() || (!isApplicationDeadlineActive(deadline) && !futureOpening)) continue
                    val link = row.select("a[href]").firstOrNull()?.absUrl("href").orEmpty()
                    if (link.isBlank()) continue
                    val title = row.select("th,td").firstOrNull()?.text()?.takeIf { it.length >= 4 }
                        ?: context.take(180)
                    val published = Regex(datePattern).findAll(context)
                        .map { it.value }.firstOrNull { it != deadline }.orEmpty()
                    add(sourceName, title, published, deadline, context, link, applyStart)
                }

                // Fallback for official portals whose listing page links to a
                // detail page where the vacancy dates and designation are shown.
                // The previous pass only inspected listing-card text, so these
                // vacancies were silently skipped when dates lived on the detail page.
                val sourceCountBeforeDetailScan = collected.size
                val detailCandidates = doc.select("a[href]")
                    .map { link ->
                        val target = link.absUrl("href").trim()
                        val anchor = link.text().trim()
                        val host = try { URL(target).host.lowercase(Locale.ROOT) } catch (_: Exception) { "" }
                        Triple(target, anchor, host)
                    }
                    .filter { (target, anchor, host) ->
                        target.startsWith("https://") &&
                            (sourceDomains.any { host == it || host.endsWith(".$it") } || isOfficialUrl(target)) &&
                            (jobWords.containsMatchIn(anchor) ||
                                Regex("""(?i)(job|career|recruit|vacan|circular|notice|opportun|position|apply)""")
                                    .containsMatchIn(target))
                    }
                    .distinctBy { it.first.substringBefore("#").trimEnd('/') }
                    .take(12)

                for ((detailUrl, anchorText, _) in detailCandidates) {
                    if (detailUrl == pageUrl) continue
                    try {
                        val detailDoc = org.jsoup.Jsoup.connect(detailUrl)
                            .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                            .timeout(4000)
                            .maxBodySize(2 * 1024 * 1024)
                            .get()
                        val detailText = detailDoc.text().replace(Regex("\\s+"), " ").trim().take(5000)
                        if (!jobWords.containsMatchIn(anchorText + " " + detailText)) continue

                        val deadline = deadlineLabel.find(detailText)?.groupValues?.getOrNull(1).orEmpty()
                        val applyStart = startDateLabel.find(detailText)?.groupValues?.getOrNull(1).orEmpty()
                        val futureOpening = parseCircularDate(applyStart)?.after(Date()) == true
                        if (deadline.isBlank() || (!isApplicationDeadlineActive(deadline) && !futureOpening)) continue

                        val pageTitle = detailDoc.select("h1,h2,h3").firstOrNull()?.text()?.trim().orEmpty()
                        val documentTitle = detailDoc.title().trim()
                        val title = sequenceOf(pageTitle, anchorText, documentTitle)
                            .firstOrNull { candidate ->
                                candidate.length in 4..180 && jobWords.containsMatchIn(candidate)
                            } ?: continue
                        val published = Regex(datePattern).findAll(detailText)
                            .map { it.value }.firstOrNull { it != deadline && it != applyStart }.orEmpty()
                        add(sourceName, title, published, deadline, detailText, detailUrl, applyStart)
                    } catch (detailError: Exception) {
                        android.util.Log.w("AliJobTracker", "Official vacancy detail page unavailable: $detailUrl", detailError)
                    }
                }
                android.util.Log.i(
                    "AliJobTracker",
                    "$sourceName: listing/detail scan added ${collected.size - sourceCountBeforeDetailScan} detail-page circulars"
                )
            } catch (e: Exception) {
                android.util.Log.w("AliJobTracker", "Official source unavailable: $sourceName", e)
            }
        }

        // Stable feed priority: Teletalk first, then other government/
        // autonomous/semi-government vacancies, then banks, then other sources.
        val sorted = collected.sortedWith(
            compareBy<JSONObject> { item ->
                when {
                    item.optString("source").contains("teletalk", ignoreCase = true) -> 0
                    JobCircularFilters.categoryOf(item) == "ব্যাংক" -> 2
                    JobCircularFilters.categoryOf(item) != "বেসরকারি" -> 1
                    else -> 3
                }
            }.thenByDescending { item ->
                parseCircularDate(item.optString("applyDeadline"))?.time ?: 0L
            }
        ).take(100)
        return JSONArray().also { result -> sorted.forEach { result.put(it) } }
    }

    private fun circularDocumentId(item: JSONObject): String {
        val rawUrl = item.optString("url").trim().substringBefore("#").trimEnd('/')
        val identity = if (rawUrl.isNotBlank()) rawUrl else item.optString("title").trim().lowercase(Locale.ROOT) + "|" + item.optString("applyDeadline").trim()
        return android.util.Base64.encodeToString(identity.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    }

    private fun isTeletalkCircular(item: JSONObject): Boolean {
        // Source labels can vary between portals; the official Teletalk-hosted
        // application URL is the only source check. Do not filter by organization,
        // designation, category, or source-label wording.
        val url = item.optString("url").trim()
        return try {
            val host = URL(url).host.lowercase(Locale.ROOT)
            host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd")
        } catch (_: Exception) { false }
    }

    private fun mergeCircularArrays(first: JSONArray, second: JSONArray): JSONArray {
        val unique = linkedMapOf<String, JSONObject>()
        fun collect(array: JSONArray) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (!isTeletalkCircular(item)) continue
                unique[circularDocumentId(item)] = JSONObject(item.toString())
            }
        }
        collect(first); collect(second)

        val active = unique.values.filter { isApplicationDeadlineActive(it.optString("applyDeadline")) }
        val byDeadline: (JSONObject) -> Long = {
            parseCircularDate(it.optString("applyDeadline"))?.time ?: 0L
        }
        // Keep the shared government/bank catalogue separate from locally collected private posts.
        // This prevents 200 local posts from pushing Firebase records out of the app cache.
        val shared = active.filter { JobCircularFilters.categoryOf(it) != "বেসরকারি" }
            .sortedByDescending(byDeadline).take(200)
        val localPrivate = active.filter { JobCircularFilters.categoryOf(it) == "বেসরকারি" }
            .sortedByDescending(byDeadline).take(200)
        return JSONArray().also { out ->
            (shared + localPrivate).forEach { out.put(it) }
        }
    }

    // Start shared-feed listening and website collection only after Firebase Auth
    // has a signed-in user. onCreate can run before login, in which case the old
    // startup scrape was local-only and its result was never contributed to Firestore.
    private fun onFirebaseUserReady() {
        // Firebase remains responsible for account/profile sync only.
        // Public circulars are fetched directly from Teletalk.
        refreshCircularCacheIfDue(force = true)
    }

    private fun startSharedCircularListener() {
        if (auth.currentUser == null || sharedCircularListener != null) return
        sharedCircularListener = db.collection("public_job_circulars")
            .orderBy("collectedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("AliJobTracker", "Live shared circular listener failed", error)
                    runOnUiThread {
                        if (currentPage == "Job Circulars") {
                            toast("Firebase থেকে সার্কুলার লোড হয়নি। Firestore Rules প্রকাশিত আছে কি না যাচাই করুন।")
                        }
                    }
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                val shared = JSONArray()
                snapshot.documents.forEach { doc ->
                    val item = JSONObject()
                    (doc.data ?: return@forEach).forEach { (key, value) -> item.put(key, value) }
                    shared.put(item)
                }
                val local = try {
                    JSONArray(prefs.getString("job_circulars_cache", "[]"))
                } catch (_: Exception) { JSONArray() }
                // Keep locally collected private posts while refreshing shared records.
                val merged = mergeCircularArrays(shared, local)
                prefs.edit().putString("job_circulars_cache", merged.toString()).apply()
                if (currentPage == "Job Circulars" || currentPage == "Home") {
                    val pageToRefresh = currentPage
                    runOnUiThread {
                        if (currentPage == pageToRefresh) showPage(pageToRefresh)
                    }
                }
            }
    }

    private fun loadSharedCirculars(onComplete: (() -> Unit)? = null) {
        db.collection("public_job_circulars")
            .orderBy("collectedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(200).get()
            .addOnSuccessListener { snapshot ->
                val shared = JSONArray()
                snapshot.documents.forEach { doc ->
                    val item = JSONObject()
                    (doc.data ?: return@forEach).forEach { (key, value) -> item.put(key, value) }
                    shared.put(item)
                }
                val local = try { JSONArray(prefs.getString("job_circulars_cache", "[]")) } catch (_: Exception) { JSONArray() }
                prefs.edit().putString("job_circulars_cache", mergeCircularArrays(shared, local).toString()).apply()
                onComplete?.invoke()
            }.addOnFailureListener {
                android.util.Log.w("AliJobTracker", "Shared circular download failed", it)
                onComplete?.invoke()
            }
    }

    private fun isSharedCircularEligible(item: JSONObject): Boolean {
        val title = item.optString("title").trim()
        val url = item.optString("url").trim()
        val category = JobCircularFilters.categoryOf(item)
        val status = item.optString("applicationStatus", "live")
        val deadline = item.optString("applyDeadline")
        val startDate = item.optString("applyStartDate")
        if (title.length !in 4..300 || url.length !in 1..2048 ||
            !isTeletalkCircular(item) || status !in setOf("live", "upcoming")) return false
        val trustedDomains = setOf(
            "teletalk.com.bd", "jobsbangladesh.gov.bd", "bpsc.gov.bd",
            "ntrca.gov.bd", "dpe.gov.bd", "bjsc.gov.bd", "bb.org.bd",
            "bcc.gov.bd", "bankasia-bd.com", "pubalibangla.com",
            "citybankplc.com", "bracbank.com", "ucb.com.bd",
            "bdjobs.com", "chakri.com", "skill.jobs", "jobs.com.bd"
        )
        val trustedUrl = try {
            val parsed = URL(url)
            parsed.protocol.equals("https", true) &&
                trustedDomains.any { parsed.host.equals(it, true) || parsed.host.lowercase(Locale.ROOT).endsWith(".$it") }
        } catch (_: Exception) { false }
        if (!trustedUrl) return false
        val deadlineValid = isApplicationDeadlineActive(deadline)
        val futureOpening = parseCircularDate(startDate)?.after(Date()) == true &&
            parseCircularDate(deadline)?.after(parseCircularDate(startDate)) == true
        return deadlineValid || futureOpening
    }

    private fun publishCircularsToFirebase(circulars: JSONArray) {
        if (circulars.length() == 0) return
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        val collection = db.collection("public_job_circulars")
        val eligible = (0 until circulars.length())
            .mapNotNull { circulars.optJSONObject(it) }
            .filter { isSharedCircularEligible(it) }
            .take(100)

        // Any signed-in user may contribute a new validated record. A transaction
        // checks for an existing URL-derived document first, so ordinary users can
        // never overwrite an existing shared circular.
        eligible.forEach { item ->
            val data = hashMapOf<String, Any>(
                "source" to item.optString("source").take(100),
                "category" to JobCircularFilters.categoryOf(item),
                "title" to item.optString("title").trim().take(300),
                "publishedDate" to item.optString("publishedDate").take(80),
                "applyStartDate" to item.optString("applyStartDate").take(80),
                "applyDeadline" to item.optString("applyDeadline").take(80),
                "applicationStatus" to item.optString("applicationStatus", "live"),
                "details" to item.optString("details").take(500),
                "url" to item.optString("url").trim(),
                "collectedAt" to System.currentTimeMillis()
            )
            val reference = collection.document(circularDocumentId(item))
            db.runTransaction { transaction ->
                val existing = transaction.get(reference)
                if (!existing.exists()) transaction.set(reference, data)
                null
            }.addOnFailureListener {
                android.util.Log.w("AliJobTracker", "Shared circular contribution failed", it)
            }
        }
    }

    private fun refreshCircularCacheIfDue(force: Boolean = false) {
        val last = prefs.getLong("last_circular_sync_time", 0L)
        if (!force && System.currentTimeMillis() - last < 30 * 60 * 1000L) return
        Thread {
            val fresh = fetchLatestJobCirculars()
            val previous = try { JSONArray(prefs.getString("job_circulars_cache", "[]")) } catch (_: Exception) { JSONArray() }
            // Sanitize old cache entries too: only direct Teletalk live circulars remain visible.
            val merged = mergeCircularArrays(previous, fresh)
            prefs.edit().putString("job_circulars_cache", merged.toString()).apply()
            if (fresh.length() > 0) {
                prefs.edit().putLong("last_circular_sync_time", System.currentTimeMillis()).apply()
            } else {
                // Retain previously known Teletalk records, but never show cached non-Teletalk jobs.
                android.util.Log.w("AliJobTracker", "Teletalk refresh returned 0 items; retained only cached Teletalk circulars")
            }
            runOnUiThread {
                if (currentPage == "Job Circulars" || currentPage == "Home") showPage(currentPage)
            }
        }.start()
    }

    // --------------------------------------------------
    // NOTICE CENTER
    // --------------------------------------------------

    private fun openCircularDetails(item: JSONObject, fromPage: String) {
        selectedCircular = JSONObject(item.toString())
        previousPageForDetails = fromPage
        showPage("Circular Details")
    }

    private fun showCircularDetails() {
        val item = selectedCircular
        val title = listOf("title", "jobTitle", "postTitle", "designation", "post", "position", "name")
            .map { item.optString(it).trim() }.firstOrNull { it.isNotBlank() }
            ?: "চাকরির বিজ্ঞপ্তি"
        val organization = listOf("organization", "company", "department", "employer", "source")
            .map { item.optString(it).trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        val deadline = item.optString("applyDeadline").ifBlank { "উল্লেখ নেই" }
        val url = item.optString("url").trim()
        val active = isApplicationDeadlineActive(deadline)
        val startDate = item.optString("applyStartDate")
        val applicationStarted = startDate.isBlank() || (parseCircularDate(startDate)?.let { !it.after(Date()) } ?: true)
        heading("Circular Details")
        val card = verticalCard().apply {
            setPadding(16, 16, 16, 14)
            background = rounded(white, 18)
        }
        card.addView(label(title, 19f, ink, true))
        if (organization.isNotBlank()) card.addView(label("প্রতিষ্ঠান: $organization", 13f, muted, false))
        card.addView(label(when { !active -> "অবস্থা: মেয়াদ শেষ"; !applicationStarted -> "অবস্থা: আবেদন শিগগির শুরু হবে"; else -> "অবস্থা: আবেদন চলছে" }, 12f,
            if (active) Color.rgb(25, 125, 83) else Color.rgb(175, 75, 75), true))
        card.addView(label("ধরন: " + JobCircularFilters.categoryOf(item), 12f, muted, false))
        card.addView(label("প্রকাশের তারিখ: " + item.optString("publishedDate").ifBlank { "উল্লেখ নেই" }, 12f, muted, false))
        if (startDate.isNotBlank()) card.addView(label("আবেদন শুরুর তারিখ: $startDate", 12f, muted, false))
        card.addView(label("আবেদনের শেষ তারিখ: $deadline", 12f, muted, false))
        card.addView(label("বিজ্ঞপ্তির বিস্তারিত", 14f, navy, true).apply { setPadding(0, 12, 0, 4) })
        card.addView(label(item.optString("details").ifBlank { "অফিসিয়াল বিজ্ঞপ্তিতে বিস্তারিত দেখুন।" }, 13f, ink, false))
        content.addView(card)
        content.addView(button("বয়স ও যোগ্যতা যাচাই") {
            showAgeCheck(item.optString("ageCalculationDate").ifBlank { deadline })
        })
        content.addView(button(if (active && applicationStarted) "Apply Now ↗" else if (active) "আবেদন শুরু হলে Apply করুন" else "অফিসিয়াল বিজ্ঞপ্তি খুলুন ↗") {
            if (!applicationStarted && active) { toast("আবেদন শুরুর তারিখ এখনো আসেনি।"); return@button }
            if (url.startsWith("https://") || url.startsWith("http://")) {
                openApplicationUrl(url)
            } else toast("অফিসিয়াল লিংক পাওয়া যায়নি।")
        }.apply { isEnabled = (active && applicationStarted || !active) && (url.startsWith("https://") || url.startsWith("http://")) })
        content.addView(button("ফিরে যান") { showPage(previousPageForDetails) })
    }

    private fun showNotices() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        heading("নোটিশ")
        content.addView(label("আপনার সংরক্ষিত চাকরির গুরুত্বপূর্ণ আপডেট", 12f, muted, false))

        val array = notices()
        val apps = applications()
        val lastCheckMillis = prefs.getLong("last_notice_check_time", 0L)
        val lastCheckText = if (lastCheckMillis > 0L) {
            SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(lastCheckMillis))
        } else appText("এখনো চেক করা হয়নি")

        val totalNew = (0 until array.length()).count { array.optJSONObject(it)?.optString("read") != "true" }
        val examCount = (0 until array.length()).count { array.optJSONObject(it)?.optString("type") == "EXAM" }
        val resultCount = (0 until array.length()).count { array.optJSONObject(it)?.optString("type") == "RESULT" }

        val summary = verticalCard().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Color.rgb(248, 249, 253), 16)
        }
        summary.addView(label("নোটিশ আপডেট", 14f, ink, true))
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(6))
        }
        listOf(totalNew.toString() to "নতুন", array.length().toString() to "মোট নোটিশ",
            (examCount + resultCount).toString() to "গুরুত্বপূর্ণ").forEach { item ->
            stats.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(centerLabel(item.first, 22f, navy, true))
                addView(centerLabel(item.second, 11f, muted, false))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        summary.addView(stats)
        summary.addView(label("শেষ চেক: $lastCheckText", 10f, muted, false))
        content.addView(summary)

        val search = EditText(this).apply {
            hint = appText("নোটিশ বা পদের নাম খুঁজুন")
            textSize = 13f
            isSingleLine = true
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(white, 12)
        }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(5)
            bottomMargin = dp(10)
        })

        val filterNames = listOf("সব", "নতুন", "পরীক্ষা", "ফলাফল")
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val noticeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var selectedFilter = "সব"
        lateinit var renderNotices: () -> Unit
        val filterViews = filterNames.associateWith { name ->
            TextView(this).apply {
                text = appText(name)
                gravity = Gravity.CENTER
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isClickable = true
                setOnClickListener {
                    selectedFilter = name
                    renderNotices.invoke()
                }
            }
        }
        filterViews.values.forEach { filters.addView(it, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginEnd = dp(5)
        }) }
        content.addView(filters)
        content.addView(noticeList)

        renderNotices = render@ {
            filterViews.forEach { (name, view) ->
                val active = name == selectedFilter
                view.setTextColor(if (active) Color.WHITE else muted)
                view.background = rounded(if (active) navy else Color.rgb(240, 239, 248), 12)
            }
            noticeList.removeAllViews()
            val query = search.text.toString().trim().lowercase()
            val matching = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                .filter { item ->
                    val type = item.optString("type")
                    val typeMatches = when (selectedFilter) {
                        "নতুন" -> item.optString("read") != "true"
                        "পরীক্ষা" -> type == "EXAM"
                        "ফলাফল" -> type == "RESULT"
                        else -> true
                    }
                    val searchable = listOf(item.optString("title"), item.optString("post"),
                        item.optString("organization")).joinToString(" ").lowercase()
                    typeMatches && (query.isBlank() || searchable.contains(query))
                }
                .sortedByDescending { it.optString("publishedDate", it.optString("date")) }

            if (matching.isEmpty()) {
                noticeList.addView(label(
                    if (apps.length() == 0) "প্রথমে আমার আবেদনসমূহে আবেদন যোগ করুন এবং সংশ্লিষ্ট নোটিশের লিংক দিন।"
                    else "কোনো নোটিশ পাওয়া যায়নি। নতুন আপডেট এলে এখানে দেখা যাবে।",
                    13f, muted, false
                ).apply { setPadding(dp(8), dp(24), dp(8), dp(24)) })
                return@render
            }

            matching.forEach { obj ->
                val card = verticalCard().apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = rounded(white, 14)
                }
                val type = obj.optString("type")
                val typeLabel = when (type) {
                    "EXAM" -> "পরীক্ষা / প্রবেশপত্র"
                    "RESULT" -> "ফলাফল / মেধাতালিকা"
                    "APPLICATION" -> "আবেদন সংক্রান্ত"
                    else -> "গুরুত্বপূর্ণ নোটিশ"
                }
                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val isNew = obj.optString("read") != "true"
                val pill = TextView(this).apply {
                    text = appText(if (isNew) "নতুন" else typeLabel)
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (isNew) Color.rgb(35, 130, 91) else muted)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = rounded(if (isNew) Color.rgb(232, 247, 239) else Color.rgb(242, 242, 247), 8)
                }
                meta.addView(pill)
                val dateText = obj.optString("publishedDate", obj.optString("date"))
                meta.addView(label(dateText, 10f, muted, false).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, 0, 0)
                })
                card.addView(meta)
                card.addView(label(obj.optString("title", "Job Notice"), 14f, ink, true).apply {
                    setPadding(0, dp(7), 0, dp(3))
                })
                val details = listOf(obj.optString("organization"), obj.optString("post"))
                    .filter { it.isNotBlank() }.joinToString(" • ")
                if (details.isNotBlank()) card.addView(label(details, 11f, muted, false))
                val link = obj.optString("url").trim()
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                val openButton = button("বিস্তারিত দেখুন ↗") {
                    if (link.startsWith("https://") || link.startsWith("http://")) {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                        catch (_: Exception) { toast("নোটিশ লিংক খোলা যাচ্ছে না।") }
                    } else toast("নোটিশ লিংক পাওয়া যায়নি।")
                }.apply {
                    textSize = 11f
                    setTextColor(navy)
                    background = rounded(Color.rgb(239, 237, 250), 10)
                    minHeight = dp(40)
                }
                actions.addView(openButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    marginEnd = dp(7)
                })
                val readButton = button(if (isNew) "পড়া হয়েছে" else "পড়া হয়েছে ✓") {
                    for (i in 0 until array.length()) {
                        val current = array.optJSONObject(i) ?: continue
                        if (current.optString("url") == link &&
                            current.optString("applicationId") == obj.optString("applicationId")) {
                            current.put("read", "true")
                        }
                    }
                    saveNotices(array)
                    showPage("Notices")
                }.apply {
                    textSize = 10f
                    setTextColor(muted)
                    background = rounded(Color.rgb(245, 245, 249), 10)
                    minHeight = dp(40)
                }
                actions.addView(readButton, LinearLayout.LayoutParams(0, dp(40), 0.85f))
                card.addView(actions)
                noticeList.addView(card)
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderNotices.invoke()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        renderNotices.invoke()

        NoticeWorker.checkNow(this)
        val refreshRunnable = object : Runnable {
            override fun run() {
                if (currentPage != "Notices") return
                NoticeWorker.checkNow(this@MainActivity)
                noticePageRefreshRunnable = this
                dashboardNoticeHandler.postDelayed(this, 5 * 60 * 1000L)
                dashboardNoticeHandler.postDelayed({
                    if (currentPage == "Notices") showPage("Notices")
                }, 45 * 1000L)
            }
        }
        noticePageRefreshRunnable = refreshRunnable
        dashboardNoticeHandler.postDelayed(refreshRunnable, 5 * 60 * 1000L)
    }

    private fun showNotificationSettings() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val soundItems = mutableListOf<Pair<String, String>>()
        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        soundItems.add("Phone default sound" to (defaultUri?.toString() ?: ""))
        try {
            val manager = RingtoneManager(this).apply {
                setType(RingtoneManager.TYPE_NOTIFICATION)
            }
            val cursor = manager.cursor
            if (cursor != null) {
                var position = 0
                while (cursor.moveToPosition(position)) {
                    val uri = manager.getRingtoneUri(position)
                    val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                    if (uri != null && uri.toString() != defaultUri?.toString()) {
                        soundItems.add(appText(title ?: "Notification sound") to uri.toString())
                    }
                    position++
                }
                cursor.close()
            }
        } catch (_: Exception) { }

        val savedSound = prefs.getString("notice_sound_uri", defaultUri?.toString() ?: "") ?: ""
        val selectedIndex = soundItems.indexOfFirst { it.second == savedSound }.let {
            if (it >= 0) it else 0
        }
        val labels = soundItems.map { it.first }.toTypedArray()
        val soundSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            setSelection(selectedIndex)
        }
        val vibration = CheckBox(this).apply {
            text = appText("Vibration on new notice")
            textSize = 14f
            setTextColor(ink)
            isChecked = prefs.getBoolean("notice_vibration_enabled", true)
        }
        val silentOverride = CheckBox(this).apply {
            text = appText("Play sound in Silent / Do Not Disturb mode")
            textSize = 14f
            setTextColor(ink)
            isChecked = prefs.getBoolean("notice_silent_override", false)
        }
        val note = TextView(this).apply {
            text = appText("Default: follow your phone's sound mode. If enabled, alerts use the phone's alarm volume. Android may still restrict sound; Do Not Disturb access may be needed.")
            textSize = 12f
            setTextColor(muted)
            setPadding((4 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt())
            addView(TextView(this@MainActivity).apply {
                text = appText("Choose notification sound")
                textSize = 14f
                setTextColor(ink)
                setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
            })
            addView(soundSpinner)
            addView(vibration)
            addView(silentOverride)
            addView(note)
        }
        AlertDialog.Builder(this)
            .setTitle(appText("Sound & Vibration Settings"))
            .setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val chosen = soundItems.getOrNull(soundSpinner.selectedItemPosition) ?: soundItems[0]
                prefs.edit()
                    .putString("notice_sound_uri", chosen.second)
                    .putBoolean("notice_vibration_enabled", vibration.isChecked)
                    .putBoolean("notice_silent_override", silentOverride.isChecked)
                    .apply()
                NoticeWorker.createNotificationChannel(this)
                if (silentOverride.isChecked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (!manager.isNotificationPolicyAccessGranted) {
                        toast("Allow Ali Jobmate on the next screen if you want DND bypass.")
                        try {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        } catch (_: Exception) {
                            toast("Open phone Settings and allow Do Not Disturb access for Ali Jobmate.")
                        }
                    }
                }
                toast(appText("Notification settings saved."))
            }
            .show()
    }


    private fun scheduleRemindersForJob(job: JSONObject) {
        val id = job.optString("applicationId").ifBlank { return }
        val title = job.optString("organization") + " • " + job.optString("post")
        LocalReminderScheduler.schedule(this, id, "deadline", "আবেদনের শেষ তারিখ: " + title,
            job.optString("applicationDeadline"), job.optBoolean("reminderDeadlineEnabled", false), prefs.getString("app_language", "bn") ?: "bn")
        LocalReminderScheduler.schedule(this, id, "fee", "ফি জমার শেষ তারিখ: " + title,
            job.optString("paymentDeadline"), job.optBoolean("reminderFeeEnabled", false), prefs.getString("app_language", "bn") ?: "bn")
        LocalReminderScheduler.schedule(this, id, "admit", "প্রবেশপত্র ডাউনলোড: " + title,
            job.optString("admitCardDate"), job.optBoolean("reminderAdmitEnabled", false), prefs.getString("app_language", "bn") ?: "bn")
        LocalReminderScheduler.schedule(this, id, "exam", "পরীক্ষার তারিখ: " + title,
            job.optString("examDate"), job.optBoolean("reminderExamEnabled", false), prefs.getString("app_language", "bn") ?: "bn")
    }

    private fun rescheduleSavedReminders() {
        val saved = applications()
        for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { scheduleRemindersForJob(it) }
    }

    private fun showReminderDialog(job: JSONObject, index: Int) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 8, 18, 4)
        }
        fun reminderCheck(text: String, key: String) = CheckBox(this).apply {
            this.text = text
            setTextColor(ink)
            isChecked = job.optBoolean(key, false)
        }
        val deadline = reminderCheck(appText("আবেদনের শেষ তারিখ"), "reminderDeadlineEnabled")
        val fee = reminderCheck(appText("ফি জমার শেষ তারিখ"), "reminderFeeEnabled")
        val admit = reminderCheck(appText("প্রবেশপত্র ডাউনলোড"), "reminderAdmitEnabled")
        val exam = reminderCheck(appText("পরীক্ষার তারিখ"), "reminderExamEnabled")
        listOf(deadline, fee, admit, exam).forEach { panel.addView(it) }
        AlertDialog.Builder(this)
            .setTitle(appText("রিমাইন্ডার সেটিংস"))
            .setMessage(appText("তারিখের দিন সকাল ৯টায় ফোনে নোটিফিকেশন আসবে।"))
            .setView(panel)
            .setNegativeButton("বাতিল", null)
            .setPositiveButton("সংরক্ষণ") { _, _ ->
                if (deadline.isChecked && JobCircularFilters.parseCircularDate(job.optString("applicationDeadline")) == null) {
                    toast(appText("আবেদনের শেষ তারিখ আগে যোগ করুন।"))
                    showAddJob(index)
                    return@setPositiveButton
                }
                if (fee.isChecked && JobCircularFilters.parseCircularDate(job.optString("paymentDeadline")) == null) {
                    toast(appText("ফি জমার শেষ তারিখ আগে যোগ করুন।"))
                    showAddJob(index)
                    return@setPositiveButton
                }
                if (admit.isChecked && JobCircularFilters.parseCircularDate(job.optString("admitCardDate")) == null) {
                    toast(appText("প্রবেশপত্রের তারিখ আগে যোগ করুন।"))
                    showAddJob(index)
                    return@setPositiveButton
                }
                if (exam.isChecked && JobCircularFilters.parseCircularDate(job.optString("examDate")) == null) {
                    toast(appText("পরীক্ষার তারিখ আগে যোগ করুন。"))
                    showAddJob(index)
                    return@setPositiveButton
                }
                if (job.optString("applicationId").isBlank()) {
                    job.put("applicationId", java.util.UUID.randomUUID().toString())
                }
                job.put("reminderDeadlineEnabled", deadline.isChecked)
                job.put("reminderFeeEnabled", fee.isChecked)
                job.put("reminderAdmitEnabled", admit.isChecked)
                job.put("reminderExamEnabled", exam.isChecked)
                val all = applications()
                all.put(index, job)
                saveApplications(all)
                scheduleRemindersForJob(job)
                toast(appText("রিমাইন্ডার সংরক্ষণ হয়েছে"))
                showPage("Saved")
            }.show()
    }

    private fun showCalendar() {
        heading("ক্যালেন্ডার")
        paragraph("আপনার আবেদন, ফি, প্রবেশপত্র ও পরীক্ষার আসন্ন তারিখ এক জায়গায় দেখুন।")
        data class CalendarEntry(val date: Date, val label: String, val job: String)
        val entries = mutableListOf<CalendarEntry>()
        val all = applications()
        for (i in 0 until all.length()) {
            val job = all.optJSONObject(i) ?: continue
            val title = job.optString("organization") + " • " + job.optString("post")
            val fields = listOf(
                Triple("applicationDeadline", "আবেদনের শেষ তারিখ", "reminderDeadlineEnabled"),
                Triple("paymentDeadline", "ফি জমার শেষ তারিখ", "reminderFeeEnabled"),
                Triple("admitCardDate", "প্রবেশপত্র ডাউনলোড", "reminderAdmitEnabled"),
                Triple("examDate", "পরীক্ষার তারিখ", "reminderExamEnabled")
            )
            fields.forEach { (key, labelText, enabledKey) ->
                run {
                    val date = JobCircularFilters.parseCircularDate(job.optString(key))
                    if (date != null && date.time >= System.currentTimeMillis() - 86400000L) {
                        entries.add(CalendarEntry(date, labelText, title))
                    }
                }
            }
        }
        entries.sortBy { it.date.time }
        if (entries.isEmpty()) {
            content.addView(label("এখনো কোনো আসন্ন রিমাইন্ডার নেই। আমার আবেদনসমূহ থেকে রিমাইন্ডার সেট করুন।", 13f, muted, false))
            content.addView(button("আবেদনসমূহ দেখুন") { showPage("Saved") })
            return
        }
        val format = SimpleDateFormat("dd MMM yyyy", Locale("bn", "BD"))
        entries.forEach { entry ->
            val card = verticalCard().apply { setPadding(13, 12, 13, 12) }
            card.addView(label(format.format(entry.date), 15f, navy, true))
            card.addView(label(entry.label, 13f, ink, true))
            card.addView(label(entry.job, 12f, muted, false))
            content.addView(card)
        }
    }

    // --------------------------------------------------
    // EXAM SCHEDULE
    // --------------------------------------------------

    private fun showExamSchedule() {
        heading("Exam Schedule")
        paragraph("See announced exam dates for your saved job applications. You can add or update a date at any time.")

        val array = applications()
        var scheduledCount = 0
        for (i in 0 until array.length()) {
            val job = array.optJSONObject(i) ?: continue
            if (job.optString("examDate").isNotBlank()) scheduledCount++
        }

        content.addView(label(
            "Scheduled exams: $scheduledCount",
            15f,
            navy,
            true
        ))

        if (array.length() == 0) {
            paragraph("No job applications yet. Add an application first.")
            content.addView(button("+ Add Job Application") { showAddJob() })
            return
        }

        var shown = false
        for (i in array.length() - 1 downTo 0) {
            val job = array.optJSONObject(i) ?: continue
            val examDate = job.optString("examDate").trim()
            if (examDate.isBlank()) continue
            shown = true

            val card = verticalCard()
            card.addView(label(job.optString("organization", "Organization"), 17f, ink, true))
            card.addView(label(appText("Post:") + " ${job.optString("post")}", 14f, muted, false))
            card.addView(label(appText("Exam date:") + " $examDate", 15f, navy, true))
            card.addView(label(appText("Roll:") + " ${job.optString("roll", "Not added")}", 13f, muted, false))
            card.addView(button("Update Exam Date") {
                val input = EditText(this).apply {
                    setSingleLine(true)
                    hint = appText("e.g. 25-12-2026, 10:00 AM")
                    setText(examDate)
                    setSelection(text.length)
                }
                AlertDialog.Builder(this)
                    .setTitle(appText("Update Exam Date"))
                    .setView(input)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        val updated = applications()
                        val target = updated.optJSONObject(i)
                        if (target != null) {
                            target.put("examDate", input.text.toString().trim())
                            saveApplications(updated)
                            showPage("Exam Schedule")
                        }
                    }
                    .show()
            })
            content.addView(card)
        }

        if (!shown) {
            paragraph("No exam dates announced yet. Open Job Applications and add an exam date, or use Update Exam Date after adding one.")
            content.addView(button("Open Job Applications") { showPage("Jobs") })
        }
    }

    // --------------------------------------------------
    // RESULTS
    // --------------------------------------------------

    private fun showResults() {
        heading("Results")
        paragraph("Track the result status of each saved job application. Update a status when a result is published.")

        val array = applications()
        var publishedCount = 0
        for (i in 0 until array.length()) {
            val job = array.optJSONObject(i) ?: continue
            val resultStatus = job.optString("resultStatus", "Awaiting")
            if (resultStatus.isNotBlank() && resultStatus != "Awaiting") publishedCount++
        }
        content.addView(label(appText("Results updated:") + " $publishedCount", 15f, navy, true))

        if (array.length() == 0) {
            paragraph("No job applications yet. Add an application first.")
            content.addView(button("+ Add Job Application") { showAddJob() })
            return
        }

        val resultOptions = arrayOf("Awaiting", "Passed", "Selected", "Waiting List", "Not Selected")
        for (i in array.length() - 1 downTo 0) {
            val job = array.optJSONObject(i) ?: continue
            val currentStatus = job.optString("resultStatus", "Awaiting").ifBlank { "Awaiting" }
            val card = verticalCard()
            card.addView(label(job.optString("organization", "Organization"), 17f, ink, true))
            card.addView(label("Post: ${job.optString("post")}", 14f, muted, false))
            card.addView(label("Roll: ${job.optString("roll", "Not added")}", 13f, muted, false))
            card.addView(label(appText("Result:") + " $currentStatus", 15f, teal, true))
            card.addView(button("Update Result Status") {
                val selected = resultOptions.indexOf(currentStatus).coerceAtLeast(0)
                AlertDialog.Builder(this)
                    .setTitle(appText("Update Result Status"))
                    .setSingleChoiceItems(resultOptions, selected) { dialog, which ->
                        val updated = applications()
                        val target = updated.optJSONObject(i)
                        if (target != null) {
                            target.put("resultStatus", resultOptions[which])
                            saveApplications(updated)
                            dialog.dismiss()
                            showPage("Results")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            content.addView(card)
        }
    }

    // --------------------------------------------------
    // TELETALK AUTO FILL
    // --------------------------------------------------

    private fun showTeletalk() {
        heading("Teletalk Auto Fill")

        paragraph(
            "Open your Teletalk application website and fill available fields using your saved profile."
        )

        val urlField = editField(
            "Teletalk HTTPS Application URL"
        )

        content.addView(urlField)

        content.addView(button("Open Website") {
            val url = urlField.text.toString().trim()

            if (
                !url.startsWith("https://") ||
                !url.contains("teletalk.com.bd")
            ) {
                toast("Only official HTTPS Teletalk URLs are allowed")
                return@button
            }

            openTeletalk(url)
        })
    }

    private fun openApplicationUrl(url: String) {
        val parsed = try { Uri.parse(url) } catch (_: Exception) { null }
        val host = parsed?.host?.lowercase(Locale.ROOT).orEmpty()
        val isTeletalk = (parsed?.scheme.equals("https", ignoreCase = true) ||
            parsed?.scheme.equals("http", ignoreCase = true)) &&
            (host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd"))
        if (isTeletalk && parsed != null) {
            // Switch to the browser screen first so the WebView replaces the job list.
            showPage("Teletalk")
            content.removeAllViews()
            val secureUrl = parsed.buildUpon().scheme("https").build().toString()
            openTeletalk(secureUrl)
        } else {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            catch (_: Exception) { toast("অফিসিয়াল লিংক খোলা যাচ্ছে না।") }
        }
    }

    private fun openTeletalk(url: String) {
        // Keep one saved applicant profile; do not ask for separate Teletalk details.
        val browserHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 10, 4, 10)
        }
        browserHeader.addView(
            label("Teletalk Application", 16f, Color.rgb(49, 82, 68), true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val externalButton = TextView(this).apply {
            text = appText("Browser ↗"); textSize = 12f; setTextColor(Color.rgb(49, 82, 68))
            gravity = Gravity.CENTER; background = rounded(Color.rgb(226, 239, 231), 10)
            setPadding(10, 8, 10, 8)
            setOnClickListener { openInExternalBrowser(url) }
        }
        browserHeader.addView(externalButton)
        val closeButton = TextView(this).apply {
            text = "✕"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(navy)
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(235, 241, 249), 12)
            isClickable = true
            isFocusable = true
            setPadding(12, 6, 12, 6)
            setOnClickListener {
                webView?.stopLoading()
                webView?.destroy()
                webView = null
                showPage("Teletalk")
            }
        }
        browserHeader.addView(
            closeButton,
            LinearLayout.LayoutParams(
                (44 * resources.displayMetrics.density).toInt(),
                (44 * resources.displayMetrics.density).toInt()
            )
        )
        content.addView(browserHeader)

        val browser = WebView(this)
        webView = browser

        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        browser.settings.useWideViewPort = true
        browser.settings.loadWithOverviewMode = true
        browser.settings.setSupportZoom(true)
        browser.settings.builtInZoomControls = true
        browser.settings.displayZoomControls = false

        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                val target = request?.url ?: return true
                val host = target.host?.lowercase(Locale.ROOT).orEmpty()
                val allowed = host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd")
                if (!allowed && (target.scheme == "https" || target.scheme == "http")) {
                    openInExternalBrowser(target.toString())
                    return true
                }
                return !allowed
            }

            override fun onPageFinished(
                view: WebView?,
                url: String?
            ) {
                fillTeletalkFields()
            }
        }

        val availableHeightDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt() - 190
        content.addView(browser, LinearLayout.LayoutParams(
            -1, (availableHeightDp.coerceIn(420, 760) * resources.displayMetrics.density).toInt()
        ))
        browser.loadUrl(url)
    }

    private fun openInExternalBrowser(url: String) {
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Open application with"))
        } catch (_: Exception) {
            toast("কোনো Browser পাওয়া যায়নি।")
        }
    }

    private fun fillTeletalkFields() {
        // Keep Teletalk form filling local; the applicant still reviews all values and submits manually.
        val p = profile()
        val values = JSONObject()
        val profileKeys = listOf(
            "name", "banglaName", "gender", "father", "mother", "dob",
            "mobile", "confirmMobile", "emergencyContact", "email", "nid",
            "birthRegistration", "passport", "placeOfBirth", "nationality",
            "religion", "maritalStatus", "spouseName", "quota", "departmentalStatus",
            "presentCareOf", "presentVillage", "presentDistrict", "presentUpazila",
            "presentPostOffice", "presentPostCode", "presentAddress",
            "permanentCareOf", "permanentVillage", "permanentDistrict",
            "permanentUpazila", "permanentPostOffice", "permanentPostCode",
            "permanentAddress", "professionalQualification", "organizationName",
            "designation", "employmentPeriod", "experienceDescription",
            "computerSkills", "drivingLicense", "training", "languages",
            "professionalExperience"
        )
        profileKeys.forEach { key -> values.put(key, p.optString(key)) }
        values.put("education", p.optJSONArray("education") ?: JSONArray())

        val script = """
            (function() {
                const data = ${values.toString()};
                window.__aliJobmateFill = function() {
                    const norm = value => String(value || '').toLowerCase()
                        .replace(/[^\p{L}\p{N}]/gu, '');
                    const readText = el => {
                        const parts = [
                            el.name, el.id, el.getAttribute('placeholder'),
                            el.getAttribute('aria-label'), el.getAttribute('title'),
                            el.getAttribute('autocomplete')
                        ];
                        if (el.labels) Array.from(el.labels).forEach(x => parts.push(x.innerText));
                        const label = el.closest('label');
                        if (label) parts.push(label.innerText);
                        const prev = el.previousElementSibling;
                        if (prev) parts.push(prev.innerText);
                        const parent = el.parentElement;
                        if (parent && parent.children.length <= 3) parts.push((parent.innerText || '').slice(0, 100));
                        return norm(parts.filter(Boolean).join(' '));
                    };
                    const profileMap = [
                        [['fathersname','fathername','father','পিতারনাম','পিতার'], 'father'],
                        [['mothersname','mothername','mother','মাতারনাম','মাতার'], 'mother'],
                        [['birthregistration','birthreg','জন্মনিবন্ধন'], 'birthRegistration'],
                        [['passport'], 'passport'],
                        [['emergencycontact'], 'emergencyContact'],
                        [['confirmmobile','confirmmobilenumber','retypemobile'], 'confirmMobile'],
                        [['mobile','mobileno','phone','contactnumber','মোবাইল','ফোন'], 'mobile'],
                        [['email','ইমেইল'], 'email'],
                        [['dateofbirth','birthdate','dob','জন্মতারিখ'], 'dob'],
                        [['nationalid','nid','জাতীয়পরিচয়','জাতীয়পরিচয়'], 'nid'],
                        [['banglaname','namebangla','নামবাংলা'], 'banglaName'],
                        [['gender','লিঙ্গ'], 'gender'],
                        [['nationality','জাতীয়তা','জাতীয়তা'], 'nationality'],
                        [['religion','ধর্ম'], 'religion'],
                        [['maritalstatus','বৈবাহিক'], 'maritalStatus'],
                        [['spousename'], 'spouseName'],
                        [['placeofbirth'], 'placeOfBirth'],
                        [['quota','কোটা'], 'quota'],
                        [['departmentalcandidate','departmentalstatus'], 'departmentalStatus'],
                        [['permanentcareof'], 'permanentCareOf'],
                        [['permanentvillage','permanentroad','permanenthouse'], 'permanentVillage'],
                        [['permanentdistrict'], 'permanentDistrict'],
                        [['permanentupazila','permanentthana'], 'permanentUpazila'],
                        [['permanentpostoffice'], 'permanentPostOffice'],
                        [['permanentpostcode','permanentpostal'], 'permanentPostCode'],
                        [['permanentaddress','স্থায়ীঠিকানা','স্থায়ীঠিকানা'], 'permanentAddress'],
                        [['presentcareof'], 'presentCareOf'],
                        [['presentvillage','presentroad','presenthouse'], 'presentVillage'],
                        [['presentdistrict'], 'presentDistrict'],
                        [['presentupazila','presentthana'], 'presentUpazila'],
                        [['presentpostoffice'], 'presentPostOffice'],
                        [['presentpostcode','presentpostal'], 'presentPostCode'],
                        [['presentaddress','বর্তমানঠিকানা'], 'presentAddress'],
                        [['professionalqualification'], 'professionalQualification'],
                        [['organizationname','employer'], 'organizationName'],
                        [['designation','jobtitle'], 'designation'],
                        [['employmentperiod'], 'employmentPeriod'],
                        [['experiencedescription'], 'experienceDescription'],
                        [['computerskills'], 'computerSkills'],
                        [['drivinglicense'], 'drivingLicense'],
                        [['training','certification'], 'training'],
                        [['languages'], 'languages'],
                        [['professionalexperience'], 'professionalExperience'],
                        [['applicantname','candidatename','fullname','englishname','প্রার্থীরনাম','আবেদনকারীরনাম'], 'name']
                    ];
                    const education = Array.isArray(data.education) ? data.education : [];
                    const chooseEducation = meta => {
                        if (!education.length) return null;
                        const wanted = meta.includes('hsc') ? ['hsc'] :
                            (meta.includes('ssc') ? ['ssc'] :
                            (meta.includes('honours') ? ['honours','bachelor'] :
                            (meta.includes('masters') ? ['masters','master'] : [])));
                        if (wanted.length) {
                            const found = education.find(x => wanted.some(k => norm(x.degree).includes(k)));
                            if (found) return found;
                        }
                        return education[education.length - 1];
                    };
                    const setValue = (el, value) => {
                        if (value === undefined || value === null || String(value).trim() === '') return false;
                        if (el.disabled || el.readOnly) return false;
                        const tag = el.tagName.toLowerCase();
                        if (tag === 'select') {
                            const wanted = norm(value);
                            const option = Array.from(el.options).find(o =>
                                norm(o.value) === wanted || norm(o.textContent) === wanted ||
                                (wanted.length > 2 && (norm(o.textContent).includes(wanted) || wanted.includes(norm(o.textContent))))
                            );
                            if (!option) return false;
                            el.value = option.value;
                        } else {
                            let finalValue = String(value);
                            if (el.type === 'date' && /^\d{2}-\d{2}-\d{4}$/.test(finalValue)) {
                                const [d,m,y] = finalValue.split('-'); finalValue = y + '-' + m + '-' + d;
                            }
                            const proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                            const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                            if (setter) setter.call(el, finalValue); else el.value = finalValue;
                        }
                        el.dispatchEvent(new Event('input', {bubbles:true}));
                        el.dispatchEvent(new Event('change', {bubbles:true}));
                        el.dispatchEvent(new Event('blur', {bubbles:true}));
                        return true;
                    };
                    let filled = 0;
                    const fields = document.querySelectorAll('input:not([type=hidden]):not([type=password]):not([type=file]):not([type=submit]):not([type=button]), textarea, select');
                    fields.forEach(el => {
                        if (el.type === 'checkbox' || el.type === 'radio') return;
                        if (el.tagName.toLowerCase() !== 'select' && String(el.value || '').trim()) return;
                        const meta = readText(el);
                        let key = null;
                        for (const [tokens, candidate] of profileMap) {
                            if (tokens.some(token => meta.includes(norm(token)))) { key = candidate; break; }
                        }
                        let value = key ? data[key] : '';
                        if (!value && meta.includes('address')) {
                            value = meta.includes('permanent') ? data.permanentAddress : data.presentAddress;
                        }
                        if (!value && (meta.includes('examination') || meta.includes('degree') || meta.includes('পরীক্ষা'))) {
                            value = chooseEducation(meta)?.degree || '';
                        } else if (!value && (meta.includes('institute') || meta.includes('institution') || meta.includes('শিক্ষাপ্রতিষ্ঠান'))) {
                            value = chooseEducation(meta)?.institute || '';
                        } else if (!value && meta.includes('board')) {
                            value = chooseEducation(meta)?.board || '';
                        } else if (!value && (meta.includes('group') || meta.includes('বিভাগ'))) {
                            value = chooseEducation(meta)?.group || '';
                        } else if (!value && meta.includes('subject')) {
                            value = chooseEducation(meta)?.subject || '';
                        } else if (!value && (meta.includes('passingyear') || meta.includes('yearofpassing'))) {
                            value = chooseEducation(meta)?.year || '';
                        } else if (!value && (meta.includes('result') || meta.includes('gpa') || meta.includes('cgpa'))) {
                            value = chooseEducation(meta)?.result || '';
                        }
                        if (value && setValue(el, value)) filled++;
                    });
                    return filled;
                };
                return window.__aliJobmateFill();
            })();
        """.trimIndent().replace("__ALI_PROFILE_JSON__", "$"+"{values.toString()}")

        webView?.evaluateJavascript(script) { result ->
            val count = result?.trim('"')?.toIntOrNull() ?: 0
            if (count > 0) toast(appText("Auto Fill:") + " $count" + appText("টি field পূরণ হয়েছে। সব তথ্য যাচাই করুন।"))
        }
        webView?.evaluateJavascript(
            """
                (function() {
                    if (window.__aliJobmateFillTimer) clearInterval(window.__aliJobmateFillTimer);
                    let attempts = 0;
                    window.__aliJobmateFillTimer = setInterval(function() {
                        attempts++;
                        if (window.__aliJobmateFill) window.__aliJobmateFill();
                        if (attempts >= 15) clearInterval(window.__aliJobmateFillTimer);
                    }, 900);
                })();
            """.trimIndent(),
            null
        )
    }

    // --------------------------------------------------
    // JOB BUILDER + IMAGE RESIZER
    // --------------------------------------------------

    private fun showJobBuilder() {
        heading("Job Builder")
        paragraph("Create your CV/Resume and prepare job-application photos and signatures.")

        content.addView(button("📄  CV / Resume Builder") { showCV() })
        content.addView(button("🖼️  Photo Resize") { showResizeOptions("Photo") })
        content.addView(button("✍️  Signature Resize") { showResizeOptions("Signature") })
        paragraph("Choose a standard size or enter your own width and height in pixels.")
    }

    private fun showResizeOptions(kind: String) {
        val presets = if (kind == "Photo") {
            arrayOf("Standard: 300 × 300 px", "High quality: 600 × 600 px", "Custom size")
        } else {
            arrayOf("Standard: 300 × 80 px", "High quality: 600 × 160 px", "Custom size")
        }
        AlertDialog.Builder(this)
            .setTitle(if (kind == "Photo") appText("Photo Resize") else appText("Signature Resize"))
            .setItems(presets) { _, which ->
                when (which) {
                    0 -> chooseImageForResize(300, if (kind == "Photo") 300 else 80, kind)
                    1 -> chooseImageForResize(600, if (kind == "Photo") 600 else 160, kind)
                    2 -> showCustomResizeDialog(kind)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomResizeDialog(kind: String) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 4)
        }
        val widthField = editField("").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("300")
        }
        val heightField = editField("").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (kind == "Photo") "300" else "80")
        }
        addLabeledField(panel, "Width (pixels)", widthField)
        addLabeledField(panel, "Height (pixels)", heightField)
        AlertDialog.Builder(this)
            .setTitle(if (kind == "Photo") appText("Custom Photo Size") else appText("Custom Signature Size"))
            .setMessage(appText("Enter the exact output dimensions in pixels."))
            .setView(panel)
            .setPositiveButton("Choose Image") { _, _ ->
                val w = widthField.text.toString().toIntOrNull()
                val h = heightField.text.toString().toIntOrNull()
                if (w == null || h == null || w !in 1..5000 || h !in 1..5000) {
                    toast("Width and height must be between 1 and 5000.")
                } else {
                    chooseImageForResize(w, h, kind)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseImageForResize(width: Int, height: Int, kind: String) {
        pendingResizeWidth = width
        pendingResizeHeight = height
        pendingResizeLabel = kind
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, 702)
    }

    private fun px(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun saveProfileImageBitmap(bitmap: Bitmap, isSignature: Boolean) {
        val targetWidth = 300
        val targetHeight = if (isSignature) 80 else 300
        val normalized = if (bitmap.width == targetWidth && bitmap.height == targetHeight) bitmap
            else Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        try {
            val bytes = compressProfileImage(normalized, isSignature)
            val prefix = if (isSignature) "SIGNATURE_300x80" else "PHOTO_300x300"
            val outputName = "ALI_JOBMATE_" + prefix + "_" + System.currentTimeMillis() + ".jpg"
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, outputName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Ali Jobmate")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val savedUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create image file.")
            try {
                contentResolver.openOutputStream(savedUri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Could not write image file.")
                if (Build.VERSION.SDK_INT >= 29) {
                    val ready = android.content.ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    contentResolver.update(savedUri, ready, null, null)
                }
            } catch (e: Exception) {
                contentResolver.delete(savedUri, null, null)
                throw e
            }
            val savedUriString = savedUri.toString()
            val updatedProfile = profile()
            if (isSignature) {
                prefs.edit().putString("signature_uri_local", savedUriString).apply()
                updatedProfile.put("signatureUri", savedUriString)
            } else {
                prefs.edit().putString("profile_picture_uri_local", savedUriString).apply()
                updatedProfile.put("profilePictureUri", savedUriString)
            }
            saveProfile(updatedProfile)
            uploadProfileImageToCloud(bytes, isSignature)
            val sizeKb = (bytes.size + 1023) / 1024
            toast(if (isSignature) "Signature saved: 300 × 80 px • ${sizeKb} KB / 50 KB"
                else "Photo saved: 300 × 300 px • ${sizeKb} KB / 100 KB")
            showPage("Profile")
        } finally {
            if (normalized !== bitmap && !normalized.isRecycled) normalized.recycle()
        }
    }

    private fun showImageCropEditor(source: Bitmap, isSignature: Boolean) {
        val targetWidth = 300
        val targetHeight = if (isSignature) 80 else 300
        val ratio = targetWidth.toFloat() / targetHeight.toFloat()
        val frameWidth = (resources.displayMetrics.widthPixels - px(56)).coerceAtLeast(px(220))
        val frameHeight = (frameWidth / ratio).toInt().coerceAtLeast(px(72))
        val editor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(12))
        }
        editor.addView(TextView(this).apply {
            text = appText(if (isSignature) "Adjust your signature inside the frame" else "Adjust your photo inside the square frame")
            textSize = 13f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, px(10))
        })
        val cropView = CropImageView(this, source).apply {
            layoutParams = LinearLayout.LayoutParams(-1, frameHeight)
        }
        editor.addView(cropView)
        editor.addView(TextView(this).apply {
            text = appText("Drag to move • Pinch or use Zoom buttons")
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, px(8))
        })
        val zoomRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        val zoomOut = button("− Zoom Out") { cropView.zoomBy(0.85f) }
        val zoomIn = button("+ Zoom In") { cropView.zoomBy(1.18f) }
        listOf(zoomOut, zoomIn).forEach {
            it.setTextColor(navy)
            it.background = rounded(Color.rgb(231, 242, 255), 12)
            it.isAllCaps = false
            zoomRow.addView(it, LinearLayout.LayoutParams(0, px(42), 1f).apply {
                if (it === zoomOut) marginEnd = px(6) else marginStart = px(6)
            })
        }
        editor.addView(zoomRow)
        val dialog = AlertDialog.Builder(this)
            .setTitle(appText(if (isSignature) "Signature Crop Editor" else "Profile Photo Crop Editor"))
            .setView(editor)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(appText("Preview Crop"), null)
            .create()
        dialog.setOnDismissListener {
            if (!source.isRecycled) source.recycle()
        }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels - px(24)).coerceAtLeast(px(280)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val cropped = cropView.createCroppedBitmap(targetWidth, targetHeight)
                    val previewBox = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(px(16), px(14), px(16), px(12))
                    }
                    previewBox.addView(TextView(this).apply {
                        text = appText("Preview") + " • ${targetWidth} × ${targetHeight} px"
                        textSize = 14f
                        setTextColor(ink)
                        gravity = Gravity.CENTER
                    })
                    previewBox.addView(ImageView(this).apply {
                        setImageBitmap(cropped)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        adjustViewBounds = true
                        background = rounded(Color.rgb(241, 247, 255), 12)
                        setPadding(px(8), px(8), px(8), px(8))
                    }, LinearLayout.LayoutParams(-1, px(if (isSignature) 150 else 280)).apply {
                        topMargin = px(12)
                    })
                    AlertDialog.Builder(this)
                        .setTitle(appText("Confirm Image"))
                        .setView(previewBox)
                        .setNegativeButton(appText("Back to Edit")) { _, _ -> cropped.recycle() }
                        .setPositiveButton(appText("Save Image")) { _, _ ->
                            try {
                                saveProfileImageBitmap(cropped, isSignature)
                                dialog.dismiss()
                            } catch (e: Exception) {
                                toast(e.message ?: "Could not save image.")
                            } finally {
                                if (!cropped.isRecycled) cropped.recycle()
                            }
                        }
                        .setOnCancelListener { if (!cropped.isRecycled) cropped.recycle() }
                        .show()
                } catch (e: Exception) {
                    toast(e.message ?: "Could not create crop preview.")
                }
            }
        }
        dialog.show()
    }

    private inner class CropImageView(context: Context, private val source: Bitmap) : ImageView(context) {
        private val transform = Matrix()
        private var lastX = 0f
        private var lastY = 0f
        private var minScale = 1f
        private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val values = FloatArray(9)
                transform.getValues(values)
                val currentScale = values[Matrix.MSCALE_X].coerceAtLeast(0.0001f)
                val nextScale = (currentScale * detector.scaleFactor).coerceAtLeast(minScale)
                val safeFactor = nextScale / currentScale
                transform.postScale(safeFactor, safeFactor, detector.focusX, detector.focusY)
                keepImageCovered()
                imageMatrix = transform
                return true
            }
        })

        init {
            setImageBitmap(source)
            scaleType = ImageView.ScaleType.MATRIX
            setBackgroundColor(Color.rgb(18, 28, 48))
            isClickable = true
            setOnTouchListener { _, event ->
                scaleDetector.onTouchEvent(event)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = event.x
                        lastY = event.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                            transform.postTranslate(event.x - lastX, event.y - lastY)
                            keepImageCovered()
                            imageMatrix = transform
                        }
                        lastX = event.x
                        lastY = event.y
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> performClick()
                }
                true
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            val scale = maxOf(w.toFloat() / source.width, h.toFloat() / source.height)
            minScale = scale
            transform.reset()
            transform.setScale(scale, scale)
            transform.postTranslate((w - source.width * scale) / 2f, (h - source.height * scale) / 2f)
            imageMatrix = transform
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        fun zoomBy(factor: Float) {
            if (width <= 0 || height <= 0) return
            val values = FloatArray(9)
            transform.getValues(values)
            val currentScale = values[Matrix.MSCALE_X].coerceAtLeast(0.0001f)
            val nextScale = (currentScale * factor).coerceAtLeast(minScale)
            val safeFactor = nextScale / currentScale
            transform.postScale(safeFactor, safeFactor, width / 2f, height / 2f)
            keepImageCovered()
            imageMatrix = transform
        }

        private fun keepImageCovered() {
            if (width <= 0 || height <= 0) return
            val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
            transform.mapRect(bounds)
            val dx = when {
                bounds.left > 0f -> -bounds.left
                bounds.right < width -> width - bounds.right
                else -> 0f
            }
            val dy = when {
                bounds.top > 0f -> -bounds.top
                bounds.bottom < height -> height - bounds.bottom
                else -> 0f
            }
            transform.postTranslate(dx, dy)
        }

        fun createCroppedBitmap(outWidth: Int, outHeight: Int): Bitmap {
            val inverse = Matrix()
            if (!transform.invert(inverse)) throw IllegalStateException("Crop area is not ready.")
            val sourceRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
            inverse.mapRect(sourceRect)
            val left = kotlin.math.floor(sourceRect.left).toInt().coerceIn(0, source.width - 1)
            val top = kotlin.math.floor(sourceRect.top).toInt().coerceIn(0, source.height - 1)
            val right = kotlin.math.ceil(sourceRect.right).toInt().coerceIn(left + 1, source.width)
            val bottom = kotlin.math.ceil(sourceRect.bottom).toInt().coerceIn(top + 1, source.height)
            val cropped = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            return if (cropped.width == outWidth && cropped.height == outHeight) cropped
            else Bitmap.createScaledBitmap(cropped, outWidth, outHeight, true).also {
                if (it !== cropped) cropped.recycle()
            }
        }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == googleSignInRequestCode) {
            // Always inspect the returned task, even when Android reports RESULT_CANCELED.
            finishGoogleSignIn(data)
            return
        }
        if (requestCode == googleDeleteReauthRequestCode) {
            finishGoogleReauthForDelete(data)
            return
        }
        if (resultCode != RESULT_OK) return
        val selectedUri = data?.data ?: return
        if (requestCode == 703 || requestCode == 704) {
            try {
                val original = contentResolver.openInputStream(selectedUri)?.use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("Could not read selected image.")
                val isSignature = requestCode == 704
                val targetWidth = 300
                val targetHeight = if (isSignature) 80 else 300
                // Always open the editor so the user can review and adjust before upload.
                showImageCropEditor(original, isSignature)
            } catch (e: Exception) { toast(e.message ?: "Could not open selected image.") }
            return
        }
        if (requestCode != 702) return
        val source = selectedUri
        try {
            val original = contentResolver.openInputStream(source)?.use {
                BitmapFactory.decodeStream(it)
            } ?: throw IllegalStateException("Could not open selected image.")
            val resized = Bitmap.createScaledBitmap(original, pendingResizeWidth, pendingResizeHeight, true)
            val filename = "ALI_JOBMATE_${pendingResizeLabel}_${System.currentTimeMillis()}.png"
            val savedUri = MediaStore.Images.Media.insertImage(
                contentResolver, resized, filename,
                "$pendingResizeLabel resized to ${pendingResizeWidth}x${pendingResizeHeight}"
            ) ?: throw IllegalStateException("Could not save resized image.")
            if (resized !== original) resized.recycle()
            original.recycle()
            AlertDialog.Builder(this)
                .setTitle(appText("Resize Complete"))
                .setMessage("${appText(if (pendingResizeLabel == "Photo") "Photo saved successfully." else "Signature saved successfully.")}\n${appText("Size")}: ${pendingResizeWidth} × ${pendingResizeHeight} px\n${appText("Saved in your device Gallery.")}")
                .setPositiveButton(appText("Open Image")) { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(savedUri), "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                }
                .setNegativeButton(appText("Done"), null)
                .show()
        } catch (e: Exception) {
            toast(e.message ?: "Image resize failed.")
        }
    }

    // --------------------------------------------------
    // CV BUILDER
    // --------------------------------------------------

    private fun showCV() {
        heading("CV Builder")
        paragraph("Create a basic CV using your saved profile and education information.")

        val p = profile()

        val objective = editField("")
        val skills = editField("")
        val experience = editField("")
        val languages = editField("")

        val cvFields = verticalCard().apply {
            setPadding(16, 18, 16, 8)
            background = rounded(white, 18)
        }
        addLabeledField(cvFields, "Career Objective", objective)
        addLabeledField(cvFields, "Skills", skills)
        addLabeledField(cvFields, "Work Experience", experience)
        addLabeledField(cvFields, "Languages", languages)
        content.addView(cvFields)

        content.addView(button("Preview CV") {
            val cv = buildString {
                appendLine("CURRICULUM VITAE")
                appendLine()
                appendLine(p.optString("name"))
                appendLine(p.optString("mobile"))
                appendLine(p.optString("email"))
                appendLine(p.optString("presentAddress"))
                appendLine()
                appendLine("CAREER OBJECTIVE")
                appendLine(objective.text.toString())
                appendLine()
                appendLine("PERSONAL INFORMATION")
                appendLine("Father: ${p.optString("father")}")
                appendLine("Mother: ${p.optString("mother")}")
                appendLine("Date of Birth: ${p.optString("dob")}")
                appendLine("NID: ${p.optString("nid")}")
                appendLine()
                appendLine("EDUCATION")
                val edu = p.optJSONArray("education") ?: JSONArray()

                for (i in 0 until edu.length()) {
                    val item = edu.optJSONObject(i) ?: continue
                    appendLine("${item.optString("degree")} - ${item.optString("institute")}")
                    appendLine("Board: ${item.optString("board")}")
                    appendLine("Subject: ${item.optString("subject")}")
                    appendLine("Year: ${item.optString("year")}")
                    appendLine("Result: ${item.optString("result")}")
                    appendLine()
                }

                appendLine("SKILLS")
                appendLine(skills.text.toString())
                appendLine()
                appendLine("WORK EXPERIENCE")
                appendLine(experience.text.toString())
                appendLine()
                appendLine("LANGUAGES")
                appendLine(languages.text.toString())
            }

            AlertDialog.Builder(this)
                .setTitle(appText("CV Preview"))
                .setMessage(cv)
                .setPositiveButton(appText("Share")) { _, _ ->
                    val intent = Intent(Intent.ACTION_SEND)
                    intent.type = "text/plain"
                    intent.putExtra(Intent.EXTRA_TEXT, cv)
                    startActivity(
                        Intent.createChooser(intent, "Share CV")
                    )
                }
                .setNegativeButton(appText("Close"), null)
                .show()
        })
    }

    // --------------------------------------------------
    // AI CAREER ASSISTANT
    // --------------------------------------------------

    private fun showCareerAssistant() {
        if (!FEATURE_AI_CAREER_ASSISTANT) return
        heading("AI Career Assistant")

        paragraph(
            "Get career guidance by preparing your question. This version does not connect to an AI service yet."
        )

        val question = editField("Write your career question")
        content.addView(question)

        content.addView(button("Prepare Question") {
            val text = question.text.toString().trim()

            if (text.isBlank()) {
                toast("Write a question first")
            } else {
                val intent = Intent(Intent.ACTION_SEND)
                intent.type = "text/plain"
                intent.putExtra(Intent.EXTRA_TEXT, text)

                startActivity(
                    Intent.createChooser(intent, "Ask Career Question")
                )
            }
        })
    }

    // --------------------------------------------------
    // UI HELPERS
    // --------------------------------------------------

    private fun heading(text: String) {
        val view = centerLabel(text, 19f, navy, true)
        view.setPadding(0, 18, 0, 10)
        content.addView(view)
    }

    private fun paragraph(text: String) {
        val view = label(text, 13f, muted, false)
        view.setPadding(0, 0, 0, 12)
        content.addView(view)
    }

    private fun showLanguageDialog() {
        val current = prefs.getString("app_language", "bn") ?: "bn"
        val options = arrayOf("বাংলা", "English")
        val selected = if (current == "en") 1 else 0
        AlertDialog.Builder(this)
            .setTitle(appText("Language / ভাষা"))
            .setSingleChoiceItems(options, selected) { dialog, which ->
                val language = if (which == 1) "en" else "bn"
                prefs.edit().putString("app_language", language).putString("language_restore_page", currentPage).apply()
                dialog.dismiss()
                menuDialog?.dismiss()
                recreate()
            }
            .setNegativeButton(appText(if (current == "en") "Cancel" else "বাতিল"), null)
            .show()
    }


    // Presentation-only translations. Layout, colors, navigation, and stored data remain unchanged.
    private fun appText(value: String): String {
        val translations = mapOf(
            "ক্লাউড sync হয়নি। তথ্য এই ফোনে এনক্রিপ্টেডভাবে আছে।" to "Cloud sync failed. Your data is still encrypted on this phone.",
            "প্রোফাইল ক্লাউডে সেভ হয়নি। ফোনে এনক্রিপ্টেড কপি আছে।" to "Profile was not saved to the cloud. An encrypted copy remains on this phone.",
            "পাসওয়ার্ড রিসেট লিংক পেতে ইমেইল ঠিকানা লিখুন।" to "Enter your email address to receive a password reset link.",
            "পাসওয়ার্ড রিসেট লিংক ইমেইলে পাঠানো হয়েছে।" to "Password reset link sent by email.",
            "রিসেট লিংক পাঠানো যায়নি। ইমেইল ঠিকানা যাচাই করুন।" to "Could not send the reset link. Check the email address.",
            "এখনো ইমেইল যাচাই হয়নি। ইনবক্স দেখুন।" to "Email is not verified yet. Check your inbox.",
            "ইমেইল যাচাইয়ের অবস্থা দেখা যায়নি। আবার চেষ্টা করুন।" to "Could not check email verification status. Try again.",
            "যাচাইকরণ ইমেইল আবার পাঠানো হয়েছে।" to "Verification email sent again.",
            "যাচাইকরণ ইমেইল আবার পাঠানো যায়নি।" to "Could not resend the verification email.",
            "যাচাইকরণ ইমেইল পাঠানো যায়নি। আবার চেষ্টা করুন।" to "Could not send the verification email. Try again.",
            "আগে লগইন করুন।" to "Please log in first.",
            "এই অ্যাকাউন্টের ইমেইল পাওয়া যায়নি।" to "No email address was found for this account.",
            "এই লগইন পদ্ধতির জন্য পুনরায় যাচাই সমর্থিত নয়।" to "Reauthentication is not supported for this sign-in method.",
            "Google পুনরায় যাচাইয়ের সেটআপ পাওয়া যায়নি।" to "Google reauthentication is not configured.",
            "Google ID token পাওয়া যায়নি।" to "Google ID token was not returned.",
            "আবার লগইন করুন।" to "Please log in again.",
            "Google পরিচয় যাচাই হয়নি। আবার চেষ্টা করুন।" to "Google identity verification failed. Try again.",
            "Google যাচাই বাতিল হয়েছে।" to "Google verification was cancelled.",
            "Google যাচাই ব্যর্থ (" to "Google verification failed (",
            "আপনার অ্যাকাউন্ট মুছে ফেলা হয়েছে।" to "Your account has been deleted.",
            "অ্যাকাউন্ট মুছতে আবার লগইন করে চেষ্টা করুন।" to "Log in again and retry to delete your account.",
            "ক্লাউড ডেটা মুছতে সমস্যা হয়েছে। আবার চেষ্টা করুন।" to "Could not delete cloud data. Try again.",
            "PIN সঠিক নয়। আবার চেষ্টা করুন।" to "Incorrect PIN. Try again.",
            "লাল চিহ্নিত ঘরগুলো পূরণ করুন" to "Complete the fields marked in red.",
            "Roll ও Registration শুধু সংখ্যা দিয়ে লিখুন" to "Enter numbers only for Roll and Registration.",
            "এই সার্কুলারটি Saved তালিকায় আছে।" to "This circular is already in your Saved list.",
            "সার্কুলার Saved হয়েছে।" to "Circular saved.",
            "অফিসিয়াল লিংক পাওয়া যায়নি।" to "Official link was not found.",
            "নতুন নোটিশ খোঁজা শুরু হয়েছে। কাজ শেষ হলে Last Check আপডেট হবে।" to "A new notice check has started. Last Check will update when it finishes.",
            "নোটিশ লিংক খোলা যাচ্ছে না।" to "Could not open the notice link.",
            "অফিসিয়াল লিংক খোলা যাচ্ছে না।" to "Could not open the official link.",
            "Auto Fill:" to "Auto Fill:",
            "টি field পূরণ হয়েছে। সব তথ্য যাচাই করুন।" to " field(s) filled. Review all information.",
            "পরিচয় নিশ্চিত করুন" to "Verify your identity.",
            "Ali Jobmate লক" to "Ali Jobmate Lock",
            "আপনার ইনবক্সে পাঠানো লিংক দিয়ে ইমেইল যাচাই করুন। এরপর “যাচাই করেছি” চাপুন।" to "Verify your email using the link sent to your inbox. Then tap “I have verified”.",
            "আপনি কি এই অ্যাকাউন্ট থেকে লগআউট করতে চান?" to "Do you want to log out of this account?",
            "আপনার Firestore ডেটা ও Firebase অ্যাকাউন্ট মুছে যাবে। এই কাজ ফিরিয়ে আনা যাবে না।" to "Your Firestore data and Firebase account will be deleted. This action cannot be undone.",
            "অ্যাকাউন্ট মুছতে আপনার বর্তমান পাসওয়ার্ড দিন।" to "Enter your current password to delete the account.",
            "একটি PIN সেট করুন। PIN ভুলে গেলে অ্যাপের ডেটা মুছে পুনরায় সেটআপ করতে হবে।" to "Set a PIN. If you forget it, app data must be cleared and setup completed again.",
            "অ্যাপ ব্যবহার করতে আপনার PIN লিখুন।" to "Enter your PIN to use the app.",
            "প্রোফাইলে সংরক্ষিত জন্মতারিখ দিয়ে সার্কুলারের বয়স গণনার নির্দিষ্ট তারিখ অনুযায়ী বয়স হিসাব করুন।" to "Calculate your age on the circular's cutoff date using the date of birth saved in your profile.",
            "অ্যাপের প্রদর্শন ও নোটিফিকেশন পছন্দ নিয়ন্ত্রণ করুন।" to "Manage app display and notification preferences.",
            "আপনার আবেদন, ফি, প্রবেশপত্র ও পরীক্ষার আসন্ন তারিখ এক জায়গায় দেখুন।" to "See upcoming application, fee, admit card and exam dates in one place.",
            "লগইন / অ্যাকাউন্ট তৈরি" to "Login / Create Account",
            "যেমন: ১১২" to "Example: 112",
            "পেমেন্টের তারিখ (dd-MM-yyyy)" to "Payment date (dd-MM-yyyy)",
            "চাকরি খুঁজুন • আবেদন করুন • আপডেট পান" to "Find jobs • Apply • Get updates",
            "প্রোফাইলে জন্মতারিখ যোগ করুন" to "Add your date of birth to your profile",
            "বয়স গণনার তারিখ (dd-MM-yyyy)" to "Age cutoff date (dd-MM-yyyy)",
            "সাধারণ বয়সসীমা (ডিফল্ট ৩০)" to "General age limit (default 30)",
            "কোটা বয়সসীমা (ডিফল্ট ৩২)" to "Quota age limit (default 32)",
            "সর্বনিম্ন বয়স (ঐচ্ছিক)" to "Minimum age (optional)",
            "সর্বোচ্চ বয়স (ঐচ্ছিক)" to "Maximum age (optional)",
            "এসএসসি / এইচএসসি / স্নাতক / স্নাতকোত্তর (ঐচ্ছিক)" to "SSC / HSC / Bachelor's / Master's (optional)",
            "বিভাগ / বিষয় (ঐচ্ছিক)" to "Department / Subject (optional)",
            "তারিখ ও বয়সের সীমা দিয়ে হিসাব করুন।" to "Calculate using the cutoff date and age limits.",
            "প্রোফাইলে সঠিক জন্মতারিখ যোগ করুন।" to "Add a valid date of birth to your profile.",
            "বয়স গণনার তারিখ dd-MM-yyyy ফরম্যাটে লিখুন।" to "Enter the cutoff date in dd-MM-yyyy format.",
            "বয়স গণনার তারিখ জন্মতারিখের আগে হতে পারবে না।" to "The cutoff date cannot be earlier than the date of birth.",
            "সাধারণ ও কোটা বয়সসীমা সঠিকভাবে দিন।" to "Enter valid general and quota age limits.",
            "সর্বনিম্ন ও সর্বোচ্চ বয়সের সীমা সঠিকভাবে দিন।" to "Enter valid minimum and maximum age limits.",
            "সর্বনিম্ন শিক্ষাগত যোগ্যতা" to "Minimum education requirement",
            "এখনো কোনো রিমাইন্ডার সেট করা হয়নি।" to "No reminders have been set yet.",
            "সব রিমাইন্ডার দেখতে ট্যাপ করুন" to "Tap to view all reminders",
            "কম আলোতে আরামদায়ক গাঢ় রঙের থিম ব্যবহার করুন।" to "Use a comfortable dark theme in low light.",
            "ডিফল্টে বন্ধ। চালু করলে অ্যাপ খুলতে PIN লাগবে। PIN এনক্রিপ্টেড স্টোরেজে hash আকারে থাকে।" to "Off by default. When enabled, a PIN is required to open the app. The PIN hash is stored encrypted.",
            "এখনো কোনো সার্কুলার Save করা হয়নি। Jobs থেকে ☆ Save Circular চাপুন।" to "No circulars saved yet. Go to Jobs and tap ☆ Save Circular.",
            "এখনো কোনো আবেদন যোগ করা হয়নি। My Applications থেকে Add Application করুন।" to "No applications added yet. Add an application from My Applications.",
            "তারিখ ঘোষণা হয়নি" to "Date not announced",
            "ফি ও পেমেন্ট পরিচালনা" to "Manage fees & payments",
            "আবেদন ফি (টাকা)" to "Application fee (BDT)",
            "পেমেন্টের অবস্থা" to "Payment status",
            "ট্রানজেকশন আইডি (ঐচ্ছিক)" to "Transaction ID (optional)",
            "পেমেন্টের তারিখ" to "Payment date",
            "সার্কুলার সাজান:" to "Sort circulars:",
            "সেভ করা সার্কুলার দেখানো হচ্ছে • নতুন সার্কুলার খোঁজা হচ্ছে..." to "Showing saved circulars • Checking for new circulars...",
            "অবস্থা: চলমান" to "Status: Active",
            "অবস্থা: মেয়াদ শেষ" to "Status: Expired",
            "ধরন: " to "Category: ",
            "প্রকাশের তারিখ: " to "Published: ",
            "আবেদনের শেষ তারিখ: " to "Application deadline: ",
            "অফিসিয়াল বিজ্ঞপ্তিতে বিস্তারিত দেখুন।" to "See the official circular for details.",
            "কোন আবেদনের নোটিশ দেখতে চান?" to "Which application's notices would you like to see?",
            "প্রকাশ: " to "Published: ",
            "এখনো কোনো আসন্ন রিমাইন্ডার নেই। আমার আবেদনসমূহ থেকে রিমাইন্ডার সেট করুন।" to "No upcoming reminders. Set reminders from My Applications.",
            "তারিখের দিন সকাল ৯টায় ফোনে নোটিফিকেশন আসবে।" to "A phone notification will arrive at 9:00 AM on the selected date.",
            "আবেদনের শেষ তারিখ আগে যোগ করুন।" to "Add the application deadline first.",
            "ফি জমার শেষ তারিখ আগে যোগ করুন।" to "Add the fee payment deadline first.",
            "প্রবেশপত্রের তারিখ আগে যোগ করুন।" to "Add the admit card date first.",
            "পরীক্ষার তারিখ আগে যোগ করুন।" to "Add the exam date first.",
            "ইমেইল ঠিকানা" to "Email address",
            "পাসওয়ার্ড" to "Password",
            "পাসওয়ার্ড দেখান" to "Show password",
            "ইমেইল ও পাসওয়ার্ড লিখুন।" to "Enter your email and password.",
            "ইমেইল ঠিকানাটি সঠিক নয়।" to "The email address is invalid.",
            "ইমেইল বা পাসওয়ার্ড ভুল।" to "Incorrect email or password.",
            "আমাকে মনে রাখুন" to "Remember me",
            "আপনার পূর্ণ নাম" to "Your full name",
            "পাসওয়ার্ড নিশ্চিত করুন" to "Confirm password",
            "অ্যাকাউন্ট তৈরি করুন" to "Create account",
            "আপনার নাম লিখুন।" to "Enter your name.",
            "সঠিক ইমেইল ঠিকানা লিখুন।" to "Enter a valid email address.",
            "পাসওয়ার্ড কমপক্ষে ৬ অক্ষরের হতে হবে।" to "Password must be at least 6 characters.",
            "দুটি পাসওয়ার্ড এক হয়নি।" to "The passwords do not match.",
            "অ্যাকাউন্ট তৈরি হয়েছে। ইমেইলের লিংক দিয়ে যাচাই করুন।" to "Account created. Verify using the link sent to your email.",
            "ইমেইল যাচাই প্রয়োজন" to "Email verification required",
            "যাচাই করেছি" to "I've verified",
            "বয়স ও যোগ্যতা যাচাই" to "Age & Eligibility Checker",
            "জন্মতারিখ" to "Date of birth",
            "প্রোফাইলে জন্মতারিখ দেওয়া নেই" to "Date of birth is not set in your profile",
            "বয়স হিসাব করুন" to "Calculate age",
            "যোগ্য" to "Eligible",
            "অযোগ্য" to "Not eligible",
            "আবেদনের শেষ তারিখ" to "Application deadline",
            "ফি জমার শেষ তারিখ" to "Fee payment deadline",
            "প্রবেশপত্র" to "Admit card",
            "চাকরির আবেদন" to "Job application",
            "সেটিংস" to "Settings",
            "ডার্ক মোড" to "Dark mode",
            "ডার্ক মোড চালু হয়েছে" to "Dark mode enabled",
            "লাইট মোড চালু হয়েছে" to "Light mode enabled",
            "অ্যাকাউন্ট ও নিরাপত্তা" to "Account & Security",
            "লগআউট" to "Log out",
            "বাতিল" to "Cancel",
            "সফলভাবে লগআউট হয়েছে" to "Logged out successfully",
            "আমার অ্যাকাউন্ট মুছে ফেলুন" to "Delete my account",
            "অ্যাকাউন্ট স্থায়ীভাবে মুছবেন?" to "Permanently delete your account?",
            "মুছে ফেলুন" to "Delete",
            "যাচাই করুন" to "Verify",
            "পাসওয়ার্ড লিখুন।" to "Enter your password.",
            "পাসওয়ার্ড সঠিক নয়। আবার চেষ্টা করুন।" to "Incorrect password. Try again.",
            "অ্যাপ লক চালু করুন" to "Enable app lock",
            "চালু করুন" to "Enable",
            "PIN ৪ থেকে ৮ সংখ্যার হতে হবে।" to "PIN must contain 4 to 8 digits.",
            "দুটি PIN এক হয়নি।" to "The PINs do not match.",
            "অ্যাপ লক চালু হয়েছে।" to "App lock enabled.",
            "অ্যাপ লক বন্ধ করুন" to "Disable app lock",
            "বন্ধ করুন" to "Disable",
            "PIN সঠিক নয়।" to "Incorrect PIN.",
            "অ্যাপ লক বন্ধ হয়েছে।" to "App lock disabled.",
            "আনলক" to "Unlock",
            "অভিনন্দন!" to "Congratulations!",
            "হোম" to "Home",
            "চাকরি" to "Jobs",
            "সেভড" to "Saved",
            "নোটিশ" to "Notices",
            "প্রোফাইল" to "Profile",
            "পরিশোধিত" to "Paid",
            "বাকি" to "Due",
            "অপেক্ষমাণ" to "Pending",
            "নির্ধারিত নয়" to "Not scheduled",
            "ফি ট্র্যাকার" to "Fee tracker",
            "সংরক্ষণ" to "Save",
            "পেমেন্টের তথ্য সংরক্ষণ হয়েছে" to "Payment information saved",
            "রিমাইন্ডার সেট করুন" to "Set reminders",
            "পরীক্ষার তারিখ" to "Exam date",
            "সব" to "All",
            "সরকারি" to "Government",
            "আধা সরকারি" to "Semi-government",
            "স্বায়ত্তশাসিত" to "Autonomous",
            "ব্যাংক" to "Bank",
            "বেসরকারি" to "Private",
            "সার্কুলার লোড হচ্ছে..." to "Loading circulars...",
            "নতুন" to "New",
            "শেষ সময় কাছাকাছি" to "Deadline approaching",
            "চাকরির বিজ্ঞপ্তি" to "Job circular",
            "অফিসিয়াল উৎস" to "Official source",
            "চলমান" to "Active",
            "☆ Save" to "☆ Save",
            "✓ Saved" to "✓ Saved",
            "মেয়াদ শেষ" to "Expired",
            "বিজ্ঞপ্তির বিস্তারিত" to "Circular details",
            "অফিসিয়াল বিজ্ঞপ্তি খুলুন ↗" to "Open official circular ↗",
            "ফিরে যান" to "Go back",
            "সব আবেদন" to "All applications",
            "ফলাফল" to "Results",
            "আবেদন" to "Application",
            "অন্যান্য" to "Other",
            "পরীক্ষা / Admit Card" to "Exam / Admit Card",
            "পরীক্ষা / প্রবেশপত্র" to "Exam / Admit Card",
            "ফলাফল / মেধাতালিকা" to "Results / Merit list",
            "নোটিশ দেখুন ↗" to "View notice ↗",
            "পড়া হয়েছে" to "Read",
            "পড়ুন" to "Mark as Read",
            "রিমাইন্ডার সেটিংস" to "Reminder settings",
            "রিমাইন্ডার সংরক্ষণ হয়েছে" to "Reminder saved",
            "ক্যালেন্ডার" to "Calendar",
            "আবেদনসমূহ দেখুন" to "View applications",
            "কোনো Browser পাওয়া যায়নি।" to "No browser app found.",
            "হোম" to "Home", "চাকরি" to "Jobs", "সেভড" to "Saved", "নোটিশ" to "Notices", "প্রোফাইল" to "Profile",
            "Job Circulars" to "Job Circulars", "Job Circular" to "Job Circular", "চাকরির সার্কুলার" to "Job Circular", "Circular Details" to "Circular Details", "My Jobs" to "My Jobs",
            "Login" to "Login", "Create Account" to "Create Account", "Logout" to "Log out", "Settings" to "Settings",
            "About" to "About", "About Ali Jobmate" to "About Ali Jobmate", "Cancel" to "Cancel", "বাতিল" to "Cancel",
            "Save" to "Save", "Edit" to "Edit", "Delete" to "Delete", "Update" to "Update", "Search" to "Search",
            "Refresh" to "Refresh", "Retry" to "Retry", "Next" to "Next", "Back" to "Back", "Close" to "Close",
            "Yes" to "Yes", "No" to "No", "OK" to "OK", "Done" to "Done", "Submit" to "Submit",
            "Find Your Job" to "Find Your Job", "Find • Apply • Track" to "Find • Apply • Track",
            "Details & Apply ↗" to "Details & Apply ↗", "Applied" to "Applied", "Saved Jobs" to "Saved Jobs",
            "সব" to "All", "Active" to "Active", "Expired" to "Expired", "New" to "New",
            "Notifications" to "Notifications", "Notification Settings" to "Notification Settings",
            "Sound & Vibration Settings" to "Sound & Vibration Settings",
            "Choose notice alert sound and vibration preferences." to "Choose notice alert sound and vibration preferences.",
            "Data Sync" to "Data Sync", "Storage Management" to "Storage Management",
            "Appearance & Dark Mode" to "Appearance & Dark Mode", "Language / ভাষা" to "Language",
            "Privacy & Security" to "Privacy & Security", "Help & Support" to "Help & Support",
            "Send Feedback" to "Send Feedback", "Rate App" to "Rate App",
            "Welcome to Ali Jobmate" to "Welcome to Ali Jobmate", "Ali Jobmate User" to "Ali Jobmate User",
            "Sign in to sync your account" to "Sign in to sync your account",
            "Email" to "Email", "Password" to "Password", "Confirm Password" to "Confirm Password",
            "Remember me" to "Remember me", "Forgot password?" to "Forgot password?",
            "Continue with Google" to "Continue with Google", "Create account" to "Create account",
            "Personal Information" to "Personal Information", "Education" to "Education",
            "Present Address" to "Present Address", "Permanent Address" to "Permanent Address",
            "Date of Birth" to "Date of Birth", "Mobile" to "Mobile", "Name" to "Name",
            "Father's Name" to "Father's Name", "Mother's Name" to "Mother's Name",
            "Photo" to "Photo", "Signature" to "Signature", "Exam Schedule" to "Exam Schedule",
            "Result" to "Result", "Results" to "Results", "Calendar" to "Calendar",
            "Age Calculator" to "Age Calculator", "Job Builder" to "Job Builder",
            "Data sync completed" to "Data sync completed",
            "Login and verify your email first." to "Please log in and verify your email first.",
            "Could not refresh account data. Check your internet connection." to "Could not refresh account data. Check your internet connection.",
            "এখনো চেক করা হয়নি" to "Not checked yet",
            "শেষ চেক: " to "Last checked: ",
            "নতুন" to "New",
            "পরীক্ষা" to "Exam",
            "ফলাফল" to "Results",
            "আবেদন" to "Application",
            "অন্যান্য" to "Other",
            "প্রথমে আমার আবেদনসমূহে আবেদন যোগ করুন এবং নোটিশ / ফলাফলের লিংক দিন।" to "First add an application in My Jobs and provide its Notice / Result link.",
            "এই ফিল্টারে এখনো কোনো নোটিশ পাওয়া যায়নি। নতুন নোটিশ এলে এখানে স্বয়ংক্রিয়ভাবে দেখা যাবে।" to "No notices found in this filter yet. New notices will appear here automatically.",
            "পরীক্ষা / Admit Card" to "Exam / Admit Card",
            "ফলাফল / মেধাতালিকা" to "Results / Merit list",
            "আবেদন সংক্রান্ত" to "Application update",
            "অন্যান্য গুরুত্বপূর্ণ নোটিশ" to "Other important notice",
            "প্রকাশ: " to "Published: ",
            "নোটিশ দেখুন ↗" to "View Notice ↗",
            "নোটিশ লিংক খোলা যাচ্ছে না।" to "Could not open notice link.",
            "পড়া হয়েছে" to "Read",
            "ফি পরিশোধ" to "Fee Paid",
            "আবেদনের শেষ তারিখ: " to "Application deadline: ",
            "অবস্থা: " to "Status: ",
            "পরীক্ষা: " to "Exam: ",
            "আবেদন ফি: " to "Application fee: ",
            "পেমেন্ট: " to "Payment: ",
            "পরিশোধিত" to "Paid",
            "বাকি" to "Unpaid",
            "অপেক্ষমাণ" to "Pending",
            "নির্ধারিত নয়" to "Not set",
            "পরিশোধের তারিখ: " to "Payment date: ",
            "তারিখ ঘোষণা হয়নি" to "Not announced",
            "এখনো কোনো সার্কুলার সংরক্ষিত নেই। চাকরি পেজে ☆ সংরক্ষণ চাপুন।" to "No circulars saved yet. Tap ☆ Save in Jobs.",
            "এখনো কোনো আবেদন যোগ করা হয়নি। My Applications থেকে Add Application করুন।" to "No applications added yet. Select My Applications and tap Add Application.",
            "সব" to "All",
            "সরকারি" to "Government",
            "আধা সরকারি" to "Semi-government",
            "স্বায়ত্তশাসিত" to "Autonomous",
            "ব্যাংক" to "Bank",
            "বেসরকারি" to "Private",
            "সার্কুলার লোড হচ্ছে..." to "Loading circulars...",
            "মোট " to "Total ",
            "টি • চলমান " to " • Active ",
            "এখনো সার্কুলার পাওয়া যায়নি। ইন্টারনেট সংযোগ পরীক্ষা করে Refresh করুন।" to "No circulars found yet. Check your internet connection and refresh.",
            "এই Filter-এ কোনো সার্কুলার পাওয়া যায়নি। অন্য Filter দিয়ে দেখুন।" to "No circulars found in this filter. Try another filter.",
            "শেষ সময় কাছাকাছি" to "Closing soon",
            "চাকরির বিজ্ঞপ্তি" to "Job circular",
            "বাংলা" to "Bangla", "English" to "English",
            "চাকরির আবেদনসমূহ" to "Job Applications",
            "আপনার আবেদন, পরীক্ষা ও ফলাফল এক জায়গায় পরিচালনা করুন।" to "Manage your applications, exams and results in one place.",
            "↗  এখনই আবেদন" to "↗  Apply Now",
            "+  আবেদন যোগ করুন" to "+  Add Application",
            "চাকরি খুঁজুন" to "Search by job",
            "আবেদন করা হয়েছে" to "Applied",
            "পরীক্ষার তারিখ নির্ধারিত" to "Exam Scheduled",
            "মুছুন" to "Delete",
            "আবেদন মুছে ফেলবেন?" to "Delete application?",
            "এই আবেদনটি এই ডিভাইস থেকে মুছে যাবে।" to "This application will be removed from this device.",
            "এখনো কোনো চাকরির আবেদন নেই। শুরু করতে আবেদন যোগ করুন।" to "No job applications yet. Tap Add Application to get started.",
            "এই অনুসন্ধান বা ফিল্টারের সঙ্গে কোনো আবেদন মেলেনি।" to "No applications match this search or filter.",
            "প্রতিষ্ঠান / বিভাগ" to "Organization / Department",
            "পদের নাম" to "Post Name",
            "আবেদনের অফিসিয়াল ওয়েবসাইট" to "Official Application Website",
            "নোটিশ / ফলাফলের ওয়েবসাইট (ঐচ্ছিক)" to "Notice / Result Website (Optional)",
            "আবেদনকারীর রোল নম্বর" to "Applicant Roll Number",
            "ইউজার আইডি" to "User ID",
            "আবেদনের শেষ তারিখ (dd-MM-yyyy)" to "Application deadline (dd-MM-yyyy)",
            "ফি জমার শেষ তারিখ (dd-MM-yyyy)" to "Fee payment deadline (dd-MM-yyyy)",
            "প্রবেশপত্র ডাউনলোডের তারিখ (dd-MM-yyyy)" to "Admit card download date (dd-MM-yyyy)",
            "আবেদন / পরীক্ষা / সম্পন্ন" to "Applied / Exam / Completed",
            "অপেক্ষমাণ / উত্তীর্ণ / অকৃতকার্য / প্রকাশিত" to "Awaiting / Passed / Failed / Published",
            "নতুন চাকরির আবেদন" to "New Job Application",
            "চাকরির আবেদন সম্পাদনা" to "Edit Job Application",
            "আবেদনের অবস্থা" to "Application Status",
            "ফলাফলের অবস্থা" to "Result Status",
            "আবেদন সংরক্ষণ" to "Save Application",
            "আবেদন আপডেট" to "Update Application",
            "প্রতিষ্ঠান, পদের নাম ও ওয়েবসাইট দিতে হবে" to "Organization, post and website are required",
            "অনুগ্রহ করে HTTPS ওয়েবসাইট লিখুন" to "Please enter a secure HTTPS website",
            "নোটিশের ওয়েবসাইটে HTTPS থাকতে হবে" to "Notice website must use HTTPS",
            "চাকরির আবেদন সংরক্ষিত হয়েছে" to "Job application saved",
            "আবেদন আপডেট হয়েছে" to "Application updated",
            "আপনার চাকরি খুঁজুন 💼" to "Find Your Job 💼",
            "নোটিশ সেন্টার" to "Notice Center",
            "নোটিশের লিংক পাওয়া যাচ্ছে না" to "Notice link is unavailable",
            "পড়ুন" to "Mark as Read",
            "বিস্তারিত ও আবেদন ↗" to "Details & Apply ↗",
            "সরান" to "Remove",
            "সংরক্ষিত চাকরি ও আবেদন" to "Saved & Applications",
            "সংরক্ষিত চাকরি" to "Saved Jobs",
            "আমার আবেদন" to "My Applications",
            "আবেদনসমূহ" to "Applications",
            "পরীক্ষা বাকি" to "Exam Pending",
            "আমাদের আবেদন" to "My Applications",
            "আমার আবেদনসমূহ" to "My Applications"
        )
        val banglaTranslations = mapOf(
            "Good Morning 👋" to "শুভ সকাল 👋",
            "Good Afternoon 👋" to "শুভ বিকেল 👋",
            "Good Evening 👋" to "শুভ সন্ধ্যা 👋",
            "Good Night 👋" to "শুভ রাত্রি 👋",
            "Upcoming Exams" to "আসন্ন পরীক্ষা",
            "Exam Prep" to "পরীক্ষার প্রস্তুতি",
            "Exam Schedule" to "পরীক্ষার সময়সূচি",
            "Live Circulars" to "চলমান সার্কুলার",
            "Age Check" to "বয়স যাচাই",

            "JOB SEARCH OVERVIEW" to "চাকরি খোঁজার সারসংক্ষেপ",
            "Latest Job Circulars" to "সর্বশেষ চাকরির বিজ্ঞপ্তি",
            "Job Circular" to "চাকরির সার্কুলার",
            "See All  ›" to "সব দেখুন  ›",
            "Welcome 👋" to "স্বাগতম 👋",
            "Welcome to Ali Jobmate" to "Ali Jobmate-এ স্বাগতম",
            "Find • Apply • Track" to "খুঁজুন • আবেদন • ট্র্যাক",
            "Forgot Password?" to "পাসওয়ার্ড ভুলে গেছেন?",
            "Don't have an account?  Create Account" to "অ্যাকাউন্ট নেই?  অ্যাকাউন্ট তৈরি করুন",
            "✓ Verify your email for full access" to "✓ পূর্ণ সুবিধার জন্য ইমেইল যাচাই করুন",
            "Already have an account?  Login" to "আগে থেকেই অ্যাকাউন্ট আছে?  লগইন",
            "✓ Email verification required" to "✓ ইমেইল যাচাই করা প্রয়োজন",
            "OR CONTINUE WITH" to "অথবা এভাবে চালিয়ে যান",
            "Official Education Board Result Portal" to "শিক্ষা বোর্ডের অফিসিয়াল ফলাফল পোর্টাল",
            "1. PERSONAL INFORMATION" to "১. ব্যক্তিগত তথ্য",
            "2. CONTACT INFORMATION" to "২. যোগাযোগের তথ্য",
            "3. IDENTITY INFORMATION" to "৩. পরিচয় সংক্রান্ত তথ্য",
            "5. OTHER INFORMATION & QUALIFICATIONS" to "৫. অন্যান্য তথ্য ও যোগ্যতা",
            "Gender" to "লিঙ্গ",
            "Present Address Details" to "বর্তমান ঠিকানার বিস্তারিত",
            "Permanent Address Details" to "স্থায়ী ঠিকানার বিস্তারিত",
            "✎ Edit Profile Details" to "✎ প্রোফাইলের তথ্য সম্পাদনা",
            "Profile Completion" to "প্রোফাইল সম্পূর্ণতা",
            "My Profile" to "আমার প্রোফাইল",
            "Your profile is complete" to "আপনার প্রোফাইল সম্পূর্ণ",
            "Missing Information" to "যে তথ্যগুলো বাকি",
            "Full Name (English)" to "পূর্ণ নাম (ইংরেজি)",
            "Full Name (Bangla)" to "পূর্ণ নাম (বাংলা)",
            "Father's Name" to "পিতার নাম",
            "Mother's Name" to "মাতার নাম",
            "Date of Birth" to "জন্মতারিখ",
            "Mobile Number" to "মোবাইল নম্বর",
            "Email" to "ইমেইল",
            "Nationality" to "জাতীয়তা",
            "Religion" to "ধর্ম",
            "Present District" to "বর্তমান জেলা",
            "Present Upazila" to "বর্তমান উপজেলা",
            "Present Post Office" to "বর্তমান ডাকঘর",
            "Permanent District" to "স্থায়ী জেলা",
            "Permanent Upazila" to "স্থায়ী উপজেলা",
            "Permanent Post Office" to "স্থায়ী ডাকঘর",
            "Profile Photo" to "প্রোফাইল ছবি",
            "Signature" to "স্বাক্ষর",
            "Education Information" to "শিক্ষাগত যোগ্যতা",
            "No profile details added yet. Tap Edit Profile Details to get started." to "এখনো প্রোফাইলের তথ্য যোগ করা হয়নি। শুরু করতে প্রোফাইলের তথ্য সম্পাদনা চাপুন।",
            "+ Add Education" to "+ শিক্ষাগত যোগ্যতা যোগ করুন",
            "Full Name (English) must contain English letters only" to "পূর্ণ নাম (ইংরেজি)-তে শুধু ইংরেজি অক্ষর থাকতে হবে",
            "Full Name (Bangla) must contain Bangla letters only" to "পূর্ণ নাম (বাংলা)-তে শুধু বাংলা অক্ষর থাকতে হবে",
            "Father's name contains invalid characters" to "পিতার নামে অবৈধ অক্ষর রয়েছে",
            "Mother's name contains invalid characters" to "মাতার নামে অবৈধ অক্ষর রয়েছে",
            "Mobile number must contain numbers only" to "মোবাইল নম্বরে শুধু সংখ্যা থাকতে হবে",
            "NID must contain 10 to 17 digits" to "জাতীয় পরিচয়পত্র নম্বরে ১০ থেকে ১৭টি সংখ্যা থাকতে হবে",
            "Please enter a valid email address" to "সঠিক ইমেইল ঠিকানা লিখুন",
            "Please select a valid date of birth" to "সঠিক জন্মতারিখ নির্বাচন করুন",
            "Profile saved successfully" to "প্রোফাইল সফলভাবে সংরক্ষণ হয়েছে",
            "Delete Profile Details" to "প্রোফাইলের তথ্য মুছুন",
            "Please login with your email and password to delete profile details." to "প্রোফাইলের তথ্য মুছতে ইমেইল ও পাসওয়ার্ড দিয়ে লগইন করুন।",
            "This account has no email-password login. Password confirmation is unavailable." to "এই অ্যাকাউন্টে ইমেইল-পাসওয়ার্ড লগইন নেই। পাসওয়ার্ড দিয়ে নিশ্চিত করা যাবে না।",
            "Only your Profile details will be deleted. Your account, applications and notifications will remain." to "শুধু প্রোফাইলের তথ্য মুছবে। অ্যাকাউন্ট, আবেদন ও নোটিশ অক্ষত থাকবে।",
            "Enter your password to confirm." to "নিশ্চিত করতে পাসওয়ার্ড লিখুন।",
            "Profile details deleted successfully." to "প্রোফাইলের তথ্য সফলভাবে মুছে ফেলা হয়েছে।",
            "Password incorrect or confirmation failed. Profile was not deleted." to "পাসওয়ার্ড ভুল বা নিশ্চিতকরণ ব্যর্থ হয়েছে। প্রোফাইল মোছা হয়নি।",
            "School / College / University name" to "স্কুল / কলেজ / বিশ্ববিদ্যালয়ের নাম",
            "Board / University" to "বোর্ড / বিশ্ববিদ্যালয়",
            "Subject" to "বিষয়",
            "GPA / CGPA / Result" to "GPA / CGPA / ফলাফল",
            "Roll Number" to "রোল নম্বর",
            "Registration Number" to "রেজিস্ট্রেশন নম্বর",
            "Education details saved" to "শিক্ষাগত তথ্য সংরক্ষণ হয়েছে",
            "Original circular link is unavailable." to "মূল বিজ্ঞপ্তির লিংক পাওয়া যাচ্ছে না।",
            "+ Add Application" to "+ আবেদন যোগ করুন",
            "+  Add Application" to "+ আবেদন যোগ করুন",
            "↗  Apply Now" to "↗  এখনই আবেদন করুন",
            "Unable to open Google Search." to "Google Search খোলা যাচ্ছে না।",
            "Organization / Department" to "প্রতিষ্ঠান / বিভাগ",
            "Post Name" to "পদের নাম",
            "Official Application Website" to "অফিসিয়াল আবেদন ওয়েবসাইট",
            "Notice / Result Website (Optional)" to "নোটিশ / ফলাফলের ওয়েবসাইট (ঐচ্ছিক)",
            "Applicant Roll Number" to "আবেদনকারীর রোল নম্বর",
            "User ID" to "ইউজার আইডি",
            "Application Status" to "আবেদনের অবস্থা",
            "Organization, post and website are required" to "প্রতিষ্ঠান, পদ ও ওয়েবসাইট দেওয়া আবশ্যক",
            "Please enter a secure HTTPS website" to "নিরাপদ HTTPS ওয়েবসাইট লিখুন",
            "Notice website must use HTTPS" to "নোটিশের ওয়েবসাইটে HTTPS থাকতে হবে",
            "Notification Settings" to "নোটিফিকেশন সেটিংস",
            "Sound & Vibration Settings" to "শব্দ ও ভাইব্রেশন সেটিংস",
            "Choose notice alert sound and vibration preferences." to "নোটিশের অ্যালার্টের শব্দ ও ভাইব্রেশন পছন্দ নির্ধারণ করুন।",
            "Allow Ali Jobmate on the next screen if you want DND bypass." to "DND bypass চাইলে পরের স্ক্রিনে Ali Jobmate-কে অনুমতি দিন।",
            "Open phone Settings and allow Do Not Disturb access for Ali Jobmate." to "ফোনের Settings খুলে Ali Jobmate-এর Do Not Disturb অনুমতি চালু করুন।",
            "Notification settings saved." to "নোটিফিকেশন সেটিংস সংরক্ষণ হয়েছে।",
            "+ Add Job Application" to "+ চাকরির আবেদন যোগ করুন",
            "Open Job Applications" to "চাকরির আবেদন খুলুন",
            "Open Website" to "ওয়েবসাইট খুলুন",
            "Only official HTTPS Teletalk URLs are allowed" to "শুধু অফিসিয়াল HTTPS Teletalk URL অনুমোদিত",
            "Teletalk Application" to "Teletalk আবেদন",
            "📄  CV / Resume Builder" to "📄  CV / জীবনবৃত্তান্ত তৈরি",
            "🖼️  Photo Resize" to "🖼️  ছবি রিসাইজ",
            "✍️  Signature Resize" to "✍️  স্বাক্ষর রিসাইজ",
            "Width and height must be between 1 and 5000." to "প্রস্থ ও উচ্চতা ১ থেকে ৫০০০-এর মধ্যে হতে হবে।",
            "− Zoom Out" to "− ছোট করুন",
            "+ Zoom In" to "+ বড় করুন",
            "Preview CV" to "CV প্রিভিউ",
            "Write your career question" to "আপনার ক্যারিয়ার-সংক্রান্ত প্রশ্ন লিখুন",
            "Prepare Question" to "প্রশ্ন প্রস্তুত করুন",
            "Write a question first" to "আগে একটি প্রশ্ন লিখুন",
            "Cloud application data could not be read." to "ক্লাউডে আবেদনের তথ্য পড়া যায়নি।",
            "Could not sync My Applications. Local data is available." to "My Applications সিঙ্ক করা যায়নি। ফোনে থাকা তথ্য ব্যবহার করতে পারবেন।",
            "Image too large. Choose a smaller image." to "ছবিটি অনেক বড়। ছোট ছবি নির্বাচন করুন।",
            "Cloud sync unavailable. Image remains on this phone." to "ক্লাউড সিঙ্ক করা যায়নি। ছবি এই ফোনেই সংরক্ষিত আছে।",
            "Could not prepare image for cloud sync. Local image is saved." to "ছবিটি ক্লাউড সিঙ্কের জন্য প্রস্তুত করা যায়নি। ফোনে সংরক্ষিত আছে।",
            "Job alerts and reminders are enabled." to "চাকরির সতর্কতা ও রিমাইন্ডার চালু হয়েছে।",
            "Notifications are disabled" to "নোটিফিকেশন বন্ধ রয়েছে",
            "Notifications are off. Allow permission to receive job reminders." to "নোটিফিকেশন বন্ধ। চাকরির রিমাইন্ডার পেতে অনুমতি দিন।",
            "Google Login successful." to "Google লগইন সফল হয়েছে।",
            "Google sign-in was cancelled. Please try again." to "Google সাইন-ইন বাতিল হয়েছে। আবার চেষ্টা করুন।",
            "Please login again." to "আবার লগইন করুন।",
            "Please login and verify your email first." to "আগে লগইন করে ইমেইল যাচাই করুন।",
            "Login and verify your email first." to "আগে লগইন করে ইমেইল যাচাই করুন।",
            "Logged out successfully" to "সফলভাবে লগআউট হয়েছে",
            "No update available." to "কোনো আপডেট পাওয়া যায়নি।",
            "Your app is up to date." to "আপনার অ্যাপ আপডেট করা আছে।",
            "Ali Jobmate Update" to "Ali Jobmate আপডেট",
            "Unable to open the download link." to "ডাউনলোড লিংক খোলা যাচ্ছে না।",
            "Google Login setup is incomplete. Enable Google in Firebase Authentication and add the updated google-services.json." to "Google লগইন সেটআপ সম্পূর্ণ নয়। Firebase Authentication-এ Google চালু করে আপডেট করা google-services.json যোগ করুন।",
            "Google did not return an ID token. Check Firebase Web Client ID." to "Google ID token দেয়নি। Firebase Web Client ID যাচাই করুন।",
            "Could not start Google Login." to "Google লগইন শুরু করা যায়নি।",
            "Google Login failed." to "Google লগইন ব্যর্থ হয়েছে।",
            "Auto Fill" to "স্বয়ংক্রিয়ভাবে পূরণ",
            "Save" to "সংরক্ষণ",
            "☆ Save" to "☆ সংরক্ষণ",
            "✓ Saved" to "✓ সংরক্ষিত",
            "Edit" to "সম্পাদনা",
            "Delete" to "মুছুন",
            "Remove" to "সরান",
            "Logout" to "লগআউট",
            "Login" to "লগইন",
            "Create Account" to "অ্যাকাউন্ট তৈরি করুন",
            "Cancel" to "বাতিল",
            "Back" to "ফিরে যান",
            "Home" to "হোম",
            "Jobs" to "চাকরি",
            "Saved" to "সেভড",
            "Notices" to "নোটিশ",
            "Profile" to "প্রোফাইল",
            "Search" to "খুঁজুন",
            "Refresh" to "রিফ্রেশ",
            "Close" to "বন্ধ করুন",
            "Submit" to "জমা দিন",
            "Apply Now" to "এখনই আবেদন করুন",
            "Applied" to "আবেদন করা হয়েছে",
            "Saved Jobs" to "সেভ করা চাকরি",
            "My Applications" to "আমার আবেদনসমূহ",
            "Exam Schedule" to "পরীক্ষার সময়সূচি",
            "Result Status" to "ফলাফলের অবস্থা",
            "Date of Birth" to "জন্মতারিখ",
            "Personal Information" to "ব্যক্তিগত তথ্য",
            "Contact Information" to "যোগাযোগের তথ্য",
            "Education" to "শিক্ষাগত যোগ্যতা",
            "Present Address" to "বর্তমান ঠিকানা",
            "Permanent Address" to "স্থায়ী ঠিকানা",
            "Photo" to "ছবি",
            "Signature" to "স্বাক্ষর",
            "Age Calculator" to "বয়স ক্যালকুলেটর",
            "Calendar" to "ক্যালেন্ডার",
            "Fee tracker" to "ফি ট্র্যাকার",
            "Quick Access" to "দ্রুত ব্যবহার",
            "Edit Education Details" to "শিক্ষাগত তথ্য সম্পাদনা",
            "Add Education Details" to "শিক্ষাগত তথ্য যোগ করুন",
            "Notification sound" to "নোটিফিকেশনের শব্দ",
            "Adjust your signature inside the frame" to "ফ্রেমের ভেতরে আপনার স্বাক্ষর ঠিক করুন",
            "Adjust your photo inside the square frame" to "বর্গাকার ফ্রেমের ভেতরে আপনার ছবি ঠিক করুন",
            "Edit Profile Details" to "প্রোফাইলের তথ্য সম্পাদনা",
            "This permanently clears your personal details, education/result verification, profile photo and signature. Your login account and job application data will not be deleted. Enter your password to continue." to "এতে আপনার ব্যক্তিগত তথ্য, শিক্ষাগত/ফলাফল যাচাইয়ের তথ্য, প্রোফাইল ছবি ও স্বাক্ষর স্থায়ীভাবে মুছে যাবে। আপনার লগইন অ্যাকাউন্ট ও চাকরির আবেদনের তথ্য মুছবে না। চালিয়ে যেতে পাসওয়ার্ড দিন।",
            "Are you sure you want to logout?" to "আপনি কি নিশ্চিতভাবে লগআউট করতে চান?",
            "Delete application?" to "আবেদনটি মুছে ফেলবেন?",
            "This application will be removed from this device." to "এই আবেদনটি এই ডিভাইস থেকে সরিয়ে ফেলা হবে।",
            "Enter the exact output dimensions in pixels." to "পিক্সেলে ছবির নির্দিষ্ট আকার লিখুন।",
            "Resize Complete" to "রিসাইজ সম্পন্ন",
            "CV Preview" to "CV প্রিভিউ",
            "Resend email" to "ইমেইল আবার পাঠান",
            "Transaction ID" to "ট্রানজেকশন আইডি",
            "Invalid official website URL" to "অফিশিয়াল ওয়েবসাইটের URL সঠিক নয়",
            "Update Exam Date" to "পরীক্ষার তারিখ আপডেট",
            "Update Result Status" to "ফলাফলের অবস্থা আপডেট",
            "Photo Resize" to "ছবি রিসাইজ",
            "Signature Resize" to "স্বাক্ষর রিসাইজ",
            "Custom Photo Size" to "ছবির নিজস্ব মাপ",
            "Custom Signature Size" to "স্বাক্ষরের নিজস্ব মাপ",
            "Version" to "সংস্করণ",
            "is available." to "উপলব্ধ।",
            "Size" to "মাপ",
            "Photo saved successfully." to "ছবি সফলভাবে সংরক্ষণ হয়েছে।",
            "Signature saved successfully." to "স্বাক্ষর সফলভাবে সংরক্ষণ হয়েছে।",
            "Saved in your device Gallery." to "আপনার ডিভাইসের গ্যালারিতে সংরক্ষিত হয়েছে।",
            "Upcoming Reminders" to "আসন্ন রিমাইন্ডার",
            "My Profile" to "আমার প্রোফাইল",
            "Photo & Signature" to "ছবি ও স্বাক্ষর",
            "4. Education Information" to "৪. শিক্ষাগত তথ্য",
            "Saved & Applications" to "সেভ করা ও আবেদনসমূহ",
            "Job Applications" to "চাকরির আবেদন",
            "Find Your Job 💼" to "আপনার চাকরি খুঁজুন 💼",
            "Notice Center" to "নোটিশ সেন্টার",
            "No circulars saved yet. Tap ☆ Save in Jobs." to "এখনো কোনো সার্কুলার সংরক্ষিত নেই। চাকরি পেজে ☆ সংরক্ষণ চাপুন।",
            "First add an application in My Jobs and provide its Notice / Result link." to "প্রথমে আমার আবেদনসমূহে আবেদন যোগ করুন এবং নোটিশ / ফলাফলের লিংক দিন।",
            "Teletalk Auto Fill" to "Teletalk স্বয়ংক্রিয় ফর্ম পূরণ",
            "CV Builder" to "CV তৈরি করুন",
            "AI Career Assistant" to "AI ক্যারিয়ার সহকারী",
            "Ali Jobmate helps you organize job applications, track notices and prepare for your career." to "Ali Jobmate চাকরির আবেদন সাজাতে, নোটিশ ট্র্যাক করতে ও ক্যারিয়ারের প্রস্তুতি নিতে সাহায্য করে।",
            "Keep your personal details, photo and signature ready for job applications." to "চাকরির আবেদনের জন্য ব্যক্তিগত তথ্য, ছবি ও স্বাক্ষর প্রস্তুত রাখুন।",
            "Keep your photo and signature ready for applications." to "আবেদনের জন্য ছবি ও স্বাক্ষর প্রস্তুত রাখুন।",
            "Manage your applications, exams and results in one place." to "আপনার আবেদন, পরীক্ষা ও ফলাফল এক জায়গায় পরিচালনা করুন।",
            "See announced exam dates for your saved job applications. You can add or update a date at any time." to "সেভ করা চাকরির আবেদনের ঘোষিত পরীক্ষার তারিখ দেখুন। যেকোনো সময় তারিখ যোগ বা আপডেট করতে পারবেন।",
            "No job applications yet. Add an application first." to "এখনো কোনো চাকরির আবেদন যোগ করা হয়নি। প্রথমে একটি আবেদন যোগ করুন।",
            "No exam dates announced yet. Open Job Applications and add an exam date, or use Update Exam Date after adding one." to "এখনো পরীক্ষার তারিখ ঘোষণা হয়নি। Job Applications খুলে পরীক্ষার তারিখ যোগ করুন অথবা আবেদন যোগ করার পর Update Exam Date ব্যবহার করুন।",
            "Track the result status of each saved job application. Update a status when a result is published." to "প্রতিটি সেভ করা চাকরির আবেদনের ফলাফলের অবস্থা ট্র্যাক করুন। ফলাফল প্রকাশ হলে অবস্থা আপডেট করুন।",
            "Create your CV/Resume and prepare job-application photos and signatures." to "আপনার CV/Resume তৈরি করুন এবং চাকরির আবেদনের ছবি ও স্বাক্ষর প্রস্তুত করুন।",
            "Choose a standard size or enter your own width and height in pixels." to "একটি নির্ধারিত মাপ বেছে নিন অথবা পিক্সেলে নিজের প্রস্থ ও উচ্চতা লিখুন।",
            "Create a basic CV using your saved profile and education information." to "আপনার সংরক্ষিত প্রোফাইল ও শিক্ষাগত তথ্য দিয়ে একটি সাধারণ CV তৈরি করুন।",
            "Notice link is unavailable" to "নোটিশের লিংক পাওয়া যাচ্ছে না",
            "To receive exam, application deadline and job notice alerts, allow notifications for Ali Jobmate in Android Settings." to "পরীক্ষা, আবেদনের শেষ তারিখ ও চাকরির নোটিশের সতর্কতা পেতে Android Settings-এ Ali Jobmate-এর নোটিফিকেশন অনুমতি দিন।",
            "Open Settings" to "সেটিংস খুলুন",
            "Update Now" to "এখনই আপডেট",
            "Delete Profile" to "প্রোফাইল মুছুন",
            "Choose Image" to "ছবি নির্বাচন করুন",
            "Preview Crop" to "ক্রপ প্রিভিউ",
            "Save Image" to "ছবি সংরক্ষণ",
            "Open Image" to "ছবি খুলুন",
            "Share" to "শেয়ার",
            "Later" to "পরে",
            "Back to Edit" to "সম্পাদনায় ফিরে যান",
            "Done" to "সম্পন্ন",
            "Signature Crop Editor" to "স্বাক্ষর ক্রপ এডিটর",
            "Profile Photo Crop Editor" to "প্রোফাইল ছবি ক্রপ এডিটর",
            "Confirm Image" to "ছবি নিশ্চিত করুন",
            "Width (pixels)" to "প্রস্থ (পিক্সেল)",
            "Height (pixels)" to "উচ্চতা (পিক্সেল)",
            "Standard: 300 × 300 px" to "সাধারণ: 300 × 300 px",
            "High quality: 600 × 600 px" to "উচ্চ মান: 600 × 600 px",
            "Standard: 300 × 80 px" to "সাধারণ: 300 × 80 px",
            "High quality: 600 × 160 px" to "উচ্চ মান: 600 × 160 px",
            "Custom size" to "নিজস্ব মাপ",
            "Image resize failed." to "ছবি রিসাইজ করা যায়নি।",
            "Could not save image." to "ছবি সংরক্ষণ করা যায়নি।",
            "Default: follow your phone's sound mode. If enabled, alerts use the phone's alarm volume. Android may still restrict sound; Do Not Disturb access may be needed." to "ডিফল্টভাবে ফোনের সাউন্ড মোড অনুসরণ করবে। চালু করলে অ্যালার্ট ফোনের অ্যালার্ম ভলিউম ব্যবহার করবে। Android সাউন্ড সীমিত করতে পারে; Do Not Disturb অনুমতি প্রয়োজন হতে পারে।",
            "Browser ↗" to "ব্রাউজার ↗",
            "Preview" to "প্রিভিউ",
            "🔎  JOBS  💻" to "🔎  চাকরি  💻",
            "👤  Create Account" to "👤  অ্যাকাউন্ট তৈরি করুন",
            "➜  Login" to "➜  লগইন",
            "🌐  Continue with Google" to "🌐  Google দিয়ে চালিয়ে যান",
            "Apps Update Now" to "অ্যাপ আপডেট",
            "‹ Back" to "‹ ফিরে যান",
            "Find • Apply • Track" to "খুঁজুন • আবেদন • অগ্রগতি দেখুন",
            "YOUR JOB SEARCH OVERVIEW" to "আপনার চাকরি খোঁজার সারসংক্ষেপ",
            "Congratulations!" to "অভিনন্দন!",
            "Your SSC result has been saved to your profile successfully." to "আপনার SSC ফলাফল সফলভাবে প্রোফাইলে সংরক্ষণ হয়েছে।",
            "Opening your Profile…" to "আপনার প্রোফাইল খোলা হচ্ছে…",
            "✎ Edit" to "✎ সম্পাদনা",
            "↗ Website" to "↗ ওয়েবসাইট",
            "🔄  Check New Notices" to "🔄  নতুন নোটিশ দেখুন",
            "⚙ Sound" to "⚙ শব্দ",
            "Exam date:" to "পরীক্ষার তারিখ:",
            "Reminder settings" to "রিমাইন্ডার সেটিংস",
            "A phone notification will arrive at 9:00 AM on the selected date." to "নির্বাচিত তারিখে সকাল ৯টায় ফোনে নোটিফিকেশন আসবে।",
            "Add the application deadline first." to "আগে আবেদনের শেষ তারিখ যোগ করুন।",
            "Add the fee payment deadline first." to "আগে ফি জমার শেষ তারিখ যোগ করুন।",
            "Add the admit card date first." to "আগে প্রবেশপত্রের তারিখ যোগ করুন।",
            "Add the exam date first." to "আগে পরীক্ষার তারিখ যোগ করুন।",
            "Reminder settings saved." to "রিমাইন্ডার সেটিংস সংরক্ষণ হয়েছে।",
            "Results updated:" to "ফলাফল আপডেট হয়েছে:",
            "Post:" to "পদ:",
            "Roll:" to "রোল:",
            "Not checked yet" to "এখনো চেক করা হয়নি",
            "Last checked: " to "শেষ চেক: ",
            "New" to "নতুন",
            "Exam" to "পরীক্ষা",
            "Results" to "ফলাফল",
            "Application" to "আবেদন",
            "Other" to "অন্যান্য",
            "First add an application in My Jobs and provide its Notice / Result link." to "প্রথমে আমার আবেদনসমূহে আবেদন যোগ করুন এবং নোটিশ / ফলাফলের লিংক দিন।",
            "No notices found in this filter yet. New notices will appear here automatically." to "এই ফিল্টারে এখনো কোনো নোটিশ পাওয়া যায়নি। নতুন নোটিশ এলে এখানে স্বয়ংক্রিয়ভাবে দেখা যাবে।",
            "Exam / Admit Card" to "পরীক্ষা / Admit Card",
            "Results / Merit list" to "ফলাফল / মেধাতালিকা",
            "Application update" to "আবেদন সংক্রান্ত",
            "Other important notice" to "অন্যান্য গুরুত্বপূর্ণ নোটিশ",
            "Published: " to "প্রকাশ: ",
            "View Notice ↗" to "নোটিশ দেখুন ↗",
            "Could not open notice link." to "নোটিশ লিংক খোলা যাচ্ছে না।",
            "Read" to "পড়া হয়েছে",
            "Mark as Read" to "পড়ুন",
            "Fee Paid" to "ফি পরিশোধ",
            "Application deadline: " to "আবেদনের শেষ তারিখ: ",
            "Status: " to "অবস্থা: ",
            "Exam: " to "পরীক্ষা: ",
            "Application fee: " to "আবেদন ফি: ",
            "Payment: " to "পেমেন্ট: ",
            "Paid" to "পরিশোধিত",
            "Unpaid" to "বাকি",
            "Pending" to "অপেক্ষমাণ",
            "Not set" to "নির্ধারিত নয়",
            "Payment date: " to "পরিশোধের তারিখ: ",
            "Not announced" to "তারিখ ঘোষণা হয়নি",
            "No circulars saved yet. Tap ☆ Save Circular in Jobs." to "এখনো কোনো সার্কুলার Save করা হয়নি। Jobs থেকে ☆ Save Circular চাপুন।",
            "No applications added yet. Select My Applications and tap Add Application." to "এখনো কোনো আবেদন যোগ করা হয়নি। My Applications থেকে Add Application করুন।",
            "All" to "সব",
            "Government" to "সরকারি",
            "Semi-government" to "আধা সরকারি",
            "Autonomous" to "স্বায়ত্তশাসিত",
            "Bank" to "ব্যাংক",
            "Private" to "বেসরকারি",
            "Loading circulars..." to "সার্কুলার লোড হচ্ছে...",
            "Total " to "মোট ",
            " • Active " to "টি • চলমান ",
            "No circulars found yet. Check your internet connection and refresh." to "এখনো সার্কুলার পাওয়া যায়নি। ইন্টারনেট সংযোগ পরীক্ষা করে Refresh করুন।",
            "No circulars found in this filter. Try another filter." to "এই Filter-এ কোনো সার্কুলার পাওয়া যায়নি। অন্য Filter দিয়ে দেখুন।",
            "Closing soon" to "শেষ সময় কাছাকাছি",
            "Job circular" to "চাকরির বিজ্ঞপ্তি",
            "Result:" to "ফলাফল:",
            "Search by job" to "চাকরি খুঁজুন",
            "Result" to "ফলাফল",
            "Exam Scheduled" to "পরীক্ষার তারিখ নির্ধারিত",
            "No job applications yet. Tap Add Application to get started." to "এখনো কোনো চাকরির আবেদন নেই। শুরু করতে আবেদন যোগ করুন।",
            "No applications match this search or filter." to "এই অনুসন্ধান বা ফিল্টারের সঙ্গে কোনো আবেদন মেলেনি।",
            "Exam date" to "পরীক্ষার তারিখ",
            "Application deadline (dd-MM-yyyy)" to "আবেদনের শেষ তারিখ (dd-MM-yyyy)",
            "Fee payment deadline (dd-MM-yyyy)" to "ফি জমার শেষ তারিখ (dd-MM-yyyy)",
            "Admit card download date (dd-MM-yyyy)" to "প্রবেশপত্র ডাউনলোডের তারিখ (dd-MM-yyyy)",
            "Applied / Exam / Completed" to "আবেদন / পরীক্ষা / সম্পন্ন",
            "Awaiting / Passed / Failed / Published" to "অপেক্ষমাণ / উত্তীর্ণ / অকৃতকার্য / প্রকাশিত",
            "New Job Application" to "নতুন চাকরির আবেদন",
            "Edit Job Application" to "চাকরির আবেদন সম্পাদনা",
            "Save Application" to "আবেদন সংরক্ষণ",
            "Update Application" to "আবেদন আপডেট",
            "Job application saved" to "চাকরির আবেদন সংরক্ষিত হয়েছে",
            "Application updated" to "আবেদন আপডেট হয়েছে",
            "Details & Apply ↗" to "বিস্তারিত ও আবেদন ↗",
            "Applications" to "আবেদনসমূহ",
            "Exam Pending" to "পরীক্ষা বাকি",
        )
        val language = prefs.getString("app_language", "bn") ?: "bn"

        // Keep the Latest Job Circular labels correct in both languages.
        // The deadline value is dynamic and must remain unchanged.
        val circularDeadlineMarker = " • শেষ তারিখ: "
        if (language == "en") {
            if (value == "Details & Apply ↗" || value == "Details & Apply") return value
            if (value == "বিস্তারিত ও আবেদন ↗") return "Details & Apply ↗"
            if (value == "আপনার চাকরি খুঁজুন 💼" || value == "আপনার চাকরি খুঁজুন") return "Find Your Job 💼"
            if (value.startsWith("অবস্থা: চলমান") && value.contains("•")) {
                val deadline = value.substringAfter("•").substringAfter("শেষ তারিখ:").trim()
                return "Status: Ongoing • Last Date: " + deadline
            }
            if (value.startsWith("Status: Ongoing • Last Date: ")) return value
            val updatedCount = Regex("^আপডেট হয়েছে • চলমান (\\d+)টি সার্কুলার$").matchEntire(value)
            if (updatedCount != null) return "Updated • ${updatedCount.groupValues[1]} active circulars"
        } else {
            if (value == "Details & Apply ↗" || value == "Details & Apply") return "বিস্তারিত ও আবেদন ↗"
            if (value == "বিস্তারিত ও আবেদন ↗") return value
            if (value == "Find Your Job 💼" || value == "Find Your Job") return "আপনার চাকরি খুঁজুন 💼"
            if (value.startsWith("Status: Ongoing • Last Date: ")) {
                return "অবস্থা: চলমান • শেষ তারিখ: " + value.removePrefix("Status: Ongoing • Last Date: ")
            }
            val englishCount = Regex("^Total: (\\d+) • Active: (\\d+)$").matchEntire(value)
            if (englishCount != null) return "মোট " + englishCount.groupValues[1] + "টি • চলমান " + englishCount.groupValues[2] + "টি"
            val updatedCount = Regex("^Updated • (\\d+) active circulars$").matchEntire(value)
            if (updatedCount != null) return "আপডেট হয়েছে • চলমান " + updatedCount.groupValues[1] + "টি সার্কুলার"
        }

        if (language == "en") {
            when {
                value.startsWith("শেষ চেক: ") -> {
                    val checked = value.removePrefix("শেষ চেক: ")
                    return "Last checked: " + if (checked == "এখনো চেক করা হয়নি") "Not checked yet" else checked
                }
                value.startsWith("প্রকাশ: ") -> return "Published: " + value.removePrefix("প্রকাশ: ")
                value.startsWith("আবেদনের শেষ তারিখ: ") -> return "Application deadline: " + value.removePrefix("আবেদনের শেষ তারিখ: ")
                value.startsWith("অবস্থা: ") -> return "Status: " + value.removePrefix("অবস্থা: ")
                value.startsWith("পরীক্ষা: ") -> return "Exam: " + value.removePrefix("পরীক্ষা: ")
                value.startsWith("আবেদন ফি: ") -> return "Application fee: " + value.removePrefix("আবেদন ফি: ")
                value.startsWith("পরিশোধের তারিখ: ") -> return "Payment date: " + value.removePrefix("পরিশোধের তারিখ: ")
                value.startsWith("মোট ") && value.contains("টি • চলমান ") ->
                    return value.replace(Regex("^মোট (\\d+)টি • চলমান (\\d+)টি$"), "Total: $1 • Active: $2")
                value.startsWith("▣  ") -> return "Post: " + value.removePrefix("▣  ")
                value.startsWith("＃  Roll: ") -> return "Roll: " + value.removePrefix("＃  Roll: ")
                value.startsWith("▦  Exam: ") -> return "Exam: " + value.removePrefix("▦  Exam: ")
            }
            return translations[value] ?: value
        }
        return banglaTranslations[value] ?: value
    }


    // Consistent 24dp Lucide-style outline icons for the navigation drawer.
    private fun drawerIconDrawable(name: String, tint: Int): android.graphics.drawable.Drawable =
        object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 1.8f
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            private val path = android.graphics.Path()
            override fun draw(canvas: android.graphics.Canvas) {
                val b = bounds
                if (b.width() <= 0 || b.height() <= 0) return
                val save = canvas.save()
                canvas.translate(b.left.toFloat(), b.top.toFloat())
                canvas.scale(b.width() / 24f, b.height() / 24f)
                fun line(vararg xy: Float) {
                    path.reset()
                    path.moveTo(xy[0], xy[1])
                    var i = 2
                    while (i < xy.size) { path.lineTo(xy[i], xy[i + 1]); i += 2 }
                    canvas.drawPath(path, paint)
                }
                fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, paint)
                fun arc(l: Float, t: Float, r: Float, btm: Float, start: Float, sweep: Float) =
                    canvas.drawArc(l, t, r, btm, start, sweep, false, paint)
                when (name) {
                    "menu" -> {
                        line(3f, 6f, 21f, 6f)
                        line(3f, 12f, 21f, 12f)
                        line(3f, 18f, 21f, 18f)
                    }
                    "settings" -> { circle(12f, 12f, 8f); circle(12f, 12f, 3f); line(12f, 1.5f, 12f, 4f); line(12f, 20f, 12f, 22.5f); line(1.5f, 12f, 4f, 12f); line(20f, 12f, 22.5f, 12f); line(4.6f, 4.6f, 6.4f, 6.4f); line(17.6f, 17.6f, 19.4f, 19.4f); line(19.4f, 4.6f, 17.6f, 6.4f); line(6.4f, 17.6f, 4.6f, 19.4f) }
                    "home" -> { path.reset(); path.moveTo(3f, 10f); path.lineTo(12f, 3f); path.lineTo(21f, 10f)
                        path.lineTo(19f, 10f); path.lineTo(19f, 21f); path.lineTo(14f, 21f); path.lineTo(14f, 15f)
                        path.lineTo(10f, 15f); path.lineTo(10f, 21f); path.lineTo(5f, 21f); path.lineTo(5f, 10f)
                        path.close(); canvas.drawPath(path, paint) }
                    "jobs" -> { path.reset(); path.moveTo(3f, 8f); path.lineTo(21f, 8f); path.lineTo(21f, 20f)
                        path.lineTo(3f, 20f); path.close(); canvas.drawPath(path, paint); arc(8f, 3f, 16f, 11f, 180f, 180f)
                        line(3f, 12f, 21f, 12f); line(10f, 12f, 10f, 14f, 14f, 14f, 14f, 12f) }
                    "builder" -> { path.reset(); path.moveTo(4f, 3f); path.lineTo(15f, 3f); path.lineTo(20f, 8f)
                        path.lineTo(20f, 21f); path.lineTo(4f, 21f); path.close(); canvas.drawPath(path, paint)
                        line(14f, 3f, 14f, 9f, 20f, 9f); line(8f, 13f, 16f, 13f); line(8f, 17f, 16f, 17f) }
                    "sync", "update" -> {
                        arc(4f, 4f, 20f, 20f, 205f, 135f); line(4f, 4f, 4f, 9f, 9f, 9f)
                        arc(4f, 4f, 20f, 20f, 25f, 135f); line(20f, 20f, 20f, 15f, 15f, 15f)
                    }
                    "storage" -> {
                        arc(4f, 4f, 20f, 11f, 0f, 360f); line(4f, 7.5f, 4f, 17f)
                        arc(4f, 13f, 20f, 20f, 0f, 180f); line(20f, 7.5f, 20f, 17f)
                        arc(4f, 10f, 20f, 17f, 0f, 180f)
                    }
                    "bell" -> {
                        path.reset(); path.moveTo(18f, 9f); path.cubicTo(18f, 5f, 15.5f, 3f, 12f, 3f)
                        path.cubicTo(8.5f, 3f, 6f, 5f, 6f, 9f); path.cubicTo(6f, 15f, 4f, 16f, 4f, 18f)
                        path.lineTo(20f, 18f); path.cubicTo(20f, 16f, 18f, 15f, 18f, 9f); canvas.drawPath(path, paint)
                        arc(9f, 18f, 15f, 22f, 0f, 180f)
                    }
                    "appearance" -> {
                        circle(12f, 12f, 4f)
                        line(12f, 2f, 12f, 5f); line(12f, 19f, 12f, 22f)
                        line(2f, 12f, 5f, 12f); line(19f, 12f, 22f, 12f)
                        line(4.9f, 4.9f, 7f, 7f); line(17f, 17f, 19.1f, 19.1f)
                        line(19.1f, 4.9f, 17f, 7f); line(7f, 17f, 4.9f, 19.1f)
                    }
                    "language" -> {
                        circle(12f, 12f, 9f); arc(7f, 3f, 17f, 21f, 90f, 180f)
                        arc(7f, 3f, 17f, 21f, 270f, 180f); line(3f, 12f, 21f, 12f)
                        arc(3f, 7f, 21f, 17f, 0f, 180f)
                    }
                    "privacy" -> {
                        path.reset(); path.moveTo(12f, 3f); path.lineTo(20f, 6f); path.lineTo(19f, 13f)
                        path.cubicTo(18f, 17f, 15f, 20f, 12f, 21f); path.cubicTo(9f, 20f, 6f, 17f, 5f, 13f)
                        path.lineTo(4f, 6f); path.close(); canvas.drawPath(path, paint)
                        line(8.5f, 12f, 11f, 14.5f, 15.5f, 9.5f)
                    }
                    "help" -> { circle(12f, 12f, 9f); path.reset(); path.moveTo(9.5f, 9f)
                        path.cubicTo(9.5f, 6f, 14.5f, 6f, 14.5f, 9f); path.cubicTo(14.5f, 11f, 12f, 11f, 12f, 14f)
                        canvas.drawPath(path, paint); circle(12f, 17.5f, 0.6f) }
                    "feedback" -> { path.reset(); path.moveTo(21f, 3f); path.lineTo(14f, 21f); path.lineTo(10f, 13f)
                        path.lineTo(3f, 9f); path.close(); canvas.drawPath(path, paint); line(10f, 13f, 21f, 3f) }
                    "rate" -> { path.reset(); path.moveTo(12f, 2.5f); path.lineTo(15f, 9f); path.lineTo(22f, 10f)
                        path.lineTo(17f, 15f); path.lineTo(18.2f, 22f); path.lineTo(12f, 18.5f)
                        path.lineTo(5.8f, 22f); path.lineTo(7f, 15f); path.lineTo(2f, 10f)
                        path.lineTo(9f, 9f); path.close(); canvas.drawPath(path, paint) }
                    "profile", "login" -> { circle(12f, 8f, 3.5f); path.reset(); path.moveTo(4f, 21f)
                        path.cubicTo(4f, 16f, 8f, 14f, 12f, 14f); path.cubicTo(16f, 14f, 20f, 16f, 20f, 21f)
                        canvas.drawPath(path, paint) }
                    "user-plus" -> { circle(9f, 8f, 3.5f); path.reset(); path.moveTo(2f, 21f)
                        path.cubicTo(2f, 16f, 5f, 14f, 9f, 14f); path.cubicTo(12f, 14f, 14f, 15f, 15f, 17f)
                        canvas.drawPath(path, paint); line(18f, 7f, 18f, 13f); line(15f, 10f, 21f, 10f) }
                    "info" -> { circle(12f, 12f, 9f); line(12f, 11f, 12f, 16f); circle(12f, 7.5f, 0.6f) }
                    "logout" -> { path.reset(); path.moveTo(10f, 4f); path.lineTo(5f, 4f); path.lineTo(5f, 20f)
                        path.lineTo(10f, 20f); canvas.drawPath(path, paint); line(9f, 12f, 21f, 12f)
                        line(17f, 8f, 21f, 12f, 17f, 16f) }
                    else -> { circle(12f, 12f, 9f); line(8f, 12f, 16f, 12f) }
                }
                canvas.restoreToCount(save)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }

    private fun label(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            this.text = appText(text)
            textSize = size
            setTextColor(themeTextColor(color))
            if (bold) {
                typeface = Typeface.DEFAULT_BOLD
            }
            setPadding(0, 5, 0, 5)
        }
    }

    private fun centerLabel(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView {
        return label(text, size, color, bold).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
    }

    private fun addLabeledField(container: LinearLayout, title: String, field: EditText) {
        val fieldLabel = label(title, 13f, Color.rgb(55, 76, 105), true)
        fieldLabel.tag = title
        fieldLabel.setPadding(2, 5, 2, 6)
        container.addView(fieldLabel, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (2 * resources.displayMetrics.density).toInt()
        })
        container.addView(field)
    }

    private fun editField(hintText: String): EditText {
        return EditText(this).apply {
            hint = appText(hintText)
            textSize = 14f
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(14, 12, 14, 12)
            minHeight = (56 * resources.displayMetrics.density).toInt()
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.rgb(250, 252, 255), 12)

            val params = LinearLayout.LayoutParams(
                -1,
                (56 * resources.displayMetrics.density).toInt()
            )
            params.bottomMargin = (13 * resources.displayMetrics.density).toInt()
            layoutParams = params
        }
    }

    private fun button(
        text: String,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            this.text = appText(text)
            textSize = 13f
            isAllCaps = false
            setTextColor(white)
            background = rounded(teal, 12)
            setOnClickListener { action() }

            val params = LinearLayout.LayoutParams(
                -1,
                -2
            )
            params.bottomMargin = 10
            layoutParams = params
        }
    }

    private fun statCard(
        title: String,
        value: String
    ): LinearLayout {
        val card = verticalCard()

        card.addView(label(
            title,
            12f,
            muted,
            false
        ))

        card.addView(label(
            value,
            25f,
            navy,
            true
        ))

        return card
    }

    private fun quickAccess(
        title: String,
        action: () -> Unit,
        tileColor: Int
    ): TextView {
        return TextView(this).apply {
            text = appText(title)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(12, 16, 12, 16)
            background = rounded(tileColor, 18).apply {
                setStroke(
                    (resources.displayMetrics.density).toInt().coerceAtLeast(1),
                    Color.rgb(185, 204, 228)
                )
            }
            elevation = 2f
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
    }

    private fun verticalCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 12)
            background = rounded(white, 12)

            val params = LinearLayout.LayoutParams(
                -1,
                -2
            )
            params.bottomMargin = 12
            layoutParams = params
        }
    }

    private fun themeTextColor(color: Int): Int {
        if (!isDarkMode) return color
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        val stronglyColored = max - min > 85
        val blueText = b >= r && b >= g && b > 80
        return if (luminance < 0.42 && (!stronglyColored || blueText)) ink else color
    }

    private fun themeSurfaceColor(color: Int): Int {
        if (!isDarkMode) return color
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        val softBlueOrNeutral = luminance > 0.78 && (max - min < 35 || b >= r && b >= g)
        return if (softBlueOrNeutral) Color.rgb(35, 36, 55) else color
    }

    private fun rounded(
        color: Int,
        radius: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(themeSurfaceColor(color))
            cornerRadius = radius.toFloat()
        }
    }

    private fun rowButtons(
        first: String,
        second: String,
        action: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val one = button(first) { action(0) }
        val two = button(second) { action(1) }

        row.addView(
            one,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        row.addView(
            two,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        content.addView(row)
    }

    private fun toast(message: String) {
        Toast.makeText(
            this,
            appText(message),
            Toast.LENGTH_LONG
        ).show()
    }

    // --------------------------------------------------
    // BACK BUTTON
    // --------------------------------------------------

    override fun onDestroy() {
        sharedCircularListener?.remove()
        sharedCircularListener = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (webView != null) {
            webView?.destroy()
            webView = null
            showPage("Home")
        } else if (currentPage == "Circular Details") {
            showPage(previousPageForDetails)
        } else if (currentPage != "Home") {
            showPage("Home")
        } else {
            super.onBackPressed()
        }
    }
}