package com.ali.jobtracker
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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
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

    private val prefs by lazy {
        getSharedPreferences("ali_job_tracker", MODE_PRIVATE)
    }

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout

    private var currentPage = "Home"
    private var menuDialog: Dialog? = null
    private var updateDialogShowing = false
    private var webView: WebView? = null
    private var pendingResizeWidth = 0
    private var pendingResizeHeight = 0
    private var pendingResizeLabel = "Image"

    private val navy = Color.rgb(0, 76, 190)
private val navyLight = Color.rgb(0, 105, 230)
private val teal = Color.rgb(0, 92, 230)
private val background = Color.rgb(247, 249, 255)
private val ink = Color.rgb(18, 35, 75)
private val muted = Color.rgb(105, 120, 150)
private val white = Color.WHITE
private val red = Color.rgb(230, 55, 65)

    private val today: String
        get() = SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date())

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    private fun profile(): JSONObject {
        return try {
            val array = JSONArray(
                prefs.getString("profiles", "[]")
            )
            array.optJSONObject(0) ?: JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun saveProfile(obj: JSONObject) {
        val array = JSONArray()
        array.put(obj)

        prefs.edit()
            .putString("profiles", array.toString())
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

    private fun saveApplications(array: JSONArray) {
        prefs.edit()
            .putString("applications", array.toString())
            .apply()

        saveCloudData()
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

        saveCloudData()
    }

    // --------------------------------------------------
    // FIREBASE
    // --------------------------------------------------

    private fun saveCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        val data = hashMapOf(
            "profiles" to listOf(profile().toMap()),
            "applications" to jsonArrayToList(applications()),
            "notifications" to jsonArrayToList(notices()),
            "updatedAt" to System.currentTimeMillis()
        )

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .set(data, SetOptions.merge())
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

    private fun syncCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .get()
            .addOnSuccessListener { document ->

                if (!document.exists()) {
                    saveCloudData()
                    return@addOnSuccessListener
                }

                val cloudProfiles =
                    document.get("profiles") as? List<*>

                if (!cloudProfiles.isNullOrEmpty()) {
                    val first = cloudProfiles[0] as? Map<*, *>

                    if (first != null) {
                        val obj = JSONObject()

                        first.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        val array = JSONArray()
                        array.put(obj)

                        prefs.edit()
                            .putString("profiles", array.toString())
                            .apply()
                    }
                }

                val cloudJobs =
                    document.get("applications") as? List<*>

                if (cloudJobs != null) {
                    val array = JSONArray()

                    cloudJobs.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("applications", array.toString())
                        .apply()
                }

                val cloudNotices =
                    document.get("notifications") as? List<*>

                if (cloudNotices != null) {
                    val array = JSONArray()

                    cloudNotices.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("notifications", array.toString())
                        .apply()
                }

                showPage("Home")
            }
    }

    // --------------------------------------------------
    // ACTIVITY START
    // --------------------------------------------------

   
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    auth = FirebaseAuth.getInstance()
    db = FirebaseFirestore.getInstance()

    createNotificationChannel()

    // Always open Home first
    showPage("Home")

    // Start background monitoring
    NoticeWorker.schedule(this, 15)

    // Sync data if user is logged in
    if (auth.currentUser != null) {
        syncCloudData()
    }

    requestNotificationPermission()
    checkForAppUpdate(showNoUpdateMessage = false)
}


    // --------------------------------------------------
    // NOTIFICATION PERMISSION
    // --------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                 "ali_job_notices",
                "ALI JOBMATE Alerts",
                NotificationManager.IMPORTANCE_HIGH
            )

            channel.description =
                "Job exam, result and notice notifications"

            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager

            manager.createNotificationChannel(channel)
        }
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
    // --------------------------------------------------
// --------------------------------------------------
// LOGIN CHECK
// --------------------------------------------------


private fun showLogin() {
    currentPage = "Login"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(24, 24, 24, 24)
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    page.addView(logo, LinearLayout.LayoutParams(125, 125))

    page.addView(label("ALI JOBMATE", 32f, navy, true))
    page.addView(label(
        "Track • Apply • Get Notified",
        16f, ink, true
    ))

    val illustration = verticalCard().apply {
        gravity = Gravity.CENTER
        setPadding(18, 25, 18, 25)
        background = rounded(Color.rgb(225, 238, 255), 22)
    }

    illustration.addView(label("🔎  JOBS  💻", 27f, navy, true))
    illustration.addView(label(
        "Your Smart Job Tracking Partner",
        17f, ink, true
    ))
    illustration.addView(label(
        "Save applications, get latest notices\nand never miss an opportunity!",
        14f, muted, false
    ))

    page.addView(illustration)

    page.addView(button("👤  Create Account") {
        showCreateAccount()
    })

    val loginButton = button("➜  Login") {
        showEmailLogin()
    }
    loginButton.setTextColor(navy)
    loginButton.background = rounded(white, 18)
    page.addView(loginButton)

    page.addView(label("────────────  or  ────────────",
        14f, muted, false))

    val googleButton = button("🌐  Continue with Google") {
        toast("Google Sign-In needs Firebase Google provider setup.")
    }
    googleButton.setTextColor(ink)
    googleButton.background = rounded(white, 16)
    page.addView(googleButton)

    page.addView(label(
        "Made for a Better Career 💙",
        14f, navy, true
    ))

    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}

private fun showEmailLogin() {
    currentPage = "Login"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(6, 18, 6, 24)
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(20, 26, 20, 30)
        background = rounded(navy, 28)
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    header.addView(logo, LinearLayout.LayoutParams(76, 76))
    header.addView(label("ALI JOBMATE", 27f, white, true))
    header.addView(label("Find • Apply • Track", 14f, white, false))
    val headerParams = LinearLayout.LayoutParams(-1, -2)
    headerParams.bottomMargin = 18
    page.addView(header, headerParams)

    val card = verticalCard().apply {
        setPadding(8, 24, 8, 22)
        background = rounded(white, 24)
    }
    card.addView(centerLabel("Welcome Back!", 27f, ink, true))
    card.addView(centerLabel("Login to continue to your account", 14f, muted, false))

    val email = authField("✉", "Email Address")
    email.inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or
        android.text.InputType.TYPE_CLASS_TEXT

    val password = authField("🔒", "Password")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    card.addView(email)
    card.addView(password)

    val showPassword = CheckBox(this).apply {
        text = "Show Password"
        textSize = 13f
        setTextColor(muted)
        setOnCheckedChangeListener { _, checked ->
            val pos = password.selectionStart
            password.transformationMethod =
                if (checked) android.text.method.HideReturnsTransformationMethod.getInstance()
                else android.text.method.PasswordTransformationMethod.getInstance()
            password.setSelection(pos.coerceAtLeast(0))
        }
    }
    card.addView(showPassword)

    card.addView(button("Login") {
        val e = email.text.toString().trim()
        val p = password.text.toString()
        if (e.isBlank() || p.isBlank()) {
            toast("Enter email and password")
            return@button
        }
        auth.signInWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                val user = auth.currentUser
                user?.reload()
                    ?.addOnSuccessListener {
                        if (auth.currentUser?.isEmailVerified == true) {
                            syncCloudData()
                            showPage("Home")
                        } else {
                            showEmailVerificationDialog()
                        }
                    }
                    ?.addOnFailureListener {
                        showEmailVerificationDialog()
                    }
            }
            .addOnFailureListener { toast(it.message ?: "Login failed") }
    })

    card.addView(label("OR CONTINUE WITH", 12f, muted, true).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setPadding(0, 8, 0, 8)
    })
    val google = button("🌐  Continue with Google") {
        toast("Google Sign-In needs Firebase Google provider setup.")
    }
    google.setTextColor(navy)
    google.background = rounded(Color.rgb(239, 245, 255), 16)
    card.addView(google)

    card.addView(label("Forgot Password?", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 12, 0, 12)
        setOnClickListener {
            val e = email.text.toString().trim()
            if (e.isBlank()) toast("Enter your email first")
            else auth.sendPasswordResetEmail(e)
                .addOnSuccessListener { toast("Password reset email sent") }
                .addOnFailureListener { toast(it.message ?: "Reset failed") }
        }
    })

    card.addView(label("Don't have an account?  Create Account", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 8, 0, 8)
        setOnClickListener { showCreateAccount() }
    })
    card.addView(label("✓ Verify your email for full access", 12f, muted, false).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    })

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
        .setTitle("Email Verification Required")
        .setMessage("Verify your email from the link sent to your inbox. After verification, tap “I've verified”.")
        .setPositiveButton("I've verified") { _, _ ->
            user.reload()
                .addOnSuccessListener {
                    if (auth.currentUser?.isEmailVerified == true) {
                        syncCloudData()
                        showPage("Home")
                    } else {
                        toast("Email is not verified yet. Check your inbox.")
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Could not check verification.")
                }
        }
        .setNeutralButton("Resend email") { _, _ ->
            user.sendEmailVerification()
                .addOnSuccessListener {
                    toast("Verification email sent again.")
                }
                .addOnFailureListener {
                    toast(it.message ?: "Could not resend verification email.")
                }
        }
        .setNegativeButton("Later", null)
        .show()
}

private fun showCreateAccount() {
    currentPage = "Create Account"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(12, 18, 12, 24)
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(20, 24, 20, 28)
        background = rounded(navy, 28)
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    header.addView(logo, LinearLayout.LayoutParams(70, 70))
    header.addView(label("ALI JOBMATE", 25f, white, true))
    header.addView(label("Find • Apply • Track", 14f, white, false))
    val headerParams = LinearLayout.LayoutParams(-1, -2)
    headerParams.bottomMargin = 18
    page.addView(header, headerParams)

    val card = verticalCard().apply {
        setPadding(12, 24, 12, 22)
        background = rounded(white, 24)
    }
    card.addView(centerLabel("Create Account", 27f, ink, true))
    card.addView(centerLabel("Start your job tracking journey", 14f, muted, false))

    val email = authField("✉", "Email Address")
    email.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    val password = authField("🔒", "Password (minimum 6 characters)")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    val confirm = authField("🔒", "Confirm Password")
    confirm.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    card.addView(email)
    card.addView(password)
    card.addView(confirm)

    card.addView(button("Create Account") {
        val e = email.text.toString().trim()
        val p = password.text.toString()
        val c = confirm.text.toString()
        if (e.isBlank() || p.length < 6 || p != c) {
            toast("Check email and passwords")
            return@button
        }
        auth.createUserWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                auth.currentUser?.sendEmailVerification()
                    ?.addOnSuccessListener {
                        saveCloudData()
                        toast("Account created. Please verify your email.")
                        showEmailLogin()
                    }
                    ?.addOnFailureListener { toast("Verification email failed.") }
            }
            .addOnFailureListener { toast(it.message ?: "Account creation failed") }
    })

    card.addView(label("Already have an account?  Login", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 14, 0, 8)
        setOnClickListener { showEmailLogin() }
    })
    card.addView(label("✓ Email verification required", 12f, muted, false).apply {
        gravity = Gravity.CENTER
    })

    page.addView(card)
    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}

private fun authField(icon: String, hintText: String): EditText {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    return EditText(this).apply {
        hint = "$icon  $hintText"
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        setSingleLine(true)
        maxLines = 1
        // Give the input more usable width and height so long text scrolls less.
        setHorizontallyScrolling(true)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        includeFontPadding = true
        minHeight = dp(68)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = rounded(Color.rgb(247, 249, 255), dp(14))
        setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
        val params = LinearLayout.LayoutParams(-1, dp(68))
        params.bottomMargin = dp(14)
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
        if (page != "Home" && page != "About") {
            val user = auth.currentUser
            if (user == null || !user.isEmailVerified) {
                showLogin()
                toast("Login and verify your email first.")
                return
            }
        }
        currentPage = page

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
setBackgroundColor(this@MainActivity.background)        }

val header = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(16, 14, 16, 14)
    setBackgroundColor(navy)
}

val menuButton = TextView(this).apply {
    text = "☰"
    textSize = 30f
    setTextColor(white)
    gravity = Gravity.CENTER
    setPadding(8, 4, 18, 4)

    setOnClickListener {
        if (menuDialog?.isShowing == true) {
            menuDialog?.dismiss()
            menuDialog = null
            return@setOnClickListener
        }

        val user = auth.currentUser
        val loggedIn = user != null && user.isEmailVerified
        val menuItems = if (loggedIn) {
            listOf(
                Triple("⌂", "Home", "Dashboard"),
                Triple("▣", "Jobs", "Saved job applications"),
                Triple("♢", "Notification", "Job updates and alerts"),
                Triple("▤", "Job Builder", "CV, photo and signature tools"),
                Triple("♙", "Profile", "Personal information"),
                Triple("ⓘ", "About", "About ALI JOBMATE"),
                Triple("⇥", "Logout", "Sign out from your account")
            )
        } else {
            listOf(
                Triple("⌂", "Home", "Dashboard"),
                Triple("⇥", "Login", "Login to your account"),
                Triple("+", "Create Account", "Create a new account"),
                Triple("ⓘ", "About", "About ALI JOBMATE")
            )
        }

        val drawer = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val drawerHeader = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 26, 14, 18)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(navy, navyLight)
            )
        }
        val drawerTop = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        drawerTop.addView(label("ALI JOBMATE", 19f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        val closeButton = TextView(this@MainActivity).apply {
            text = "×"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(8, 0, 4, 4)
            setOnClickListener { menuDialog?.dismiss() }
        }
        drawerTop.addView(closeButton, LinearLayout.LayoutParams(38, 38))
        drawerHeader.addView(drawerTop)
        drawerHeader.addView(label(
            if (loggedIn) "Welcome back!" else "Your Smart Career Companion",
            12f, Color.rgb(225, 237, 255), false
        ))
        drawer.addView(drawerHeader, LinearLayout.LayoutParams(-1, -2))

        val menuScroll = ScrollView(this@MainActivity)
        val menuList = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 14, 10, 12)
        }
        menuItems.forEach { item ->
            val menuRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 9, 8, 9)
                minimumHeight = (resources.displayMetrics.density * 58).toInt()
                background = rounded(
                    if (item.second == "Logout") Color.rgb(255, 247, 247)
                    else Color.rgb(247, 250, 255), 12
                )
                isClickable = true
                isFocusable = true
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            val menuIcon = TextView(this@MainActivity).apply {
                text = item.first
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(if (item.second == "Logout") Color.rgb(202, 104, 104) else Color.rgb(88, 137, 195))
                isClickable = false
                isFocusable = false
            }
            menuRow.addView(menuIcon, LinearLayout.LayoutParams(36, 40))
            val menuText = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(7, 0, 0, 0)
                isClickable = false
                isFocusable = false
            }
            menuText.addView(label(
                item.second, 14f,
                if (item.second == "Logout") Color.rgb(185, 82, 82) else Color.rgb(44, 62, 86), true
            ))
            menuText.addView(label(item.third, 10f, Color.rgb(135, 147, 163), false))
            menuRow.addView(menuText, LinearLayout.LayoutParams(0, -2, 1f))
            menuList.addView(menuRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })

            val selectMenuItem = {
                menuDialog?.dismiss()
                when (item.second) {
                    "Home" -> showPage("Home")
                    "Login" -> showEmailLogin()
                    "Create Account" -> showCreateAccount()
                    "Jobs" -> showPage("Jobs")
                    "Notification" -> showPage("Notices")
                    "Job Builder" -> showPage("Job Builder")
                    "Profile" -> showPage("Profile")
                    "About" -> showPage("About")
                    "Logout" -> {
                        auth.signOut()
                        showPage("Home")
                        toast("Logged out successfully")
                    }
                }
            }
            menuRow.setOnClickListener { selectMenuItem() }
        }

        val updateRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 10, 8, 10)
            minimumHeight = (resources.displayMetrics.density * 56).toInt()
            background = rounded(Color.rgb(235, 244, 255), 12)
            isClickable = true
            isFocusable = true
        }
        val updateIcon = TextView(this@MainActivity).apply {
            text = "↻"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(83, 137, 205))
            isClickable = false
        }
        updateRow.addView(updateIcon, LinearLayout.LayoutParams(36, 40))
        val updateText = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(7, 0, 0, 0)
            isClickable = false
        }
        updateText.addView(label("Apps Update Now", 14f, Color.rgb(48, 75, 112), true))
        updateText.addView(label("Check latest version", 10f, Color.rgb(135, 147, 163), false))
        updateRow.addView(updateText, LinearLayout.LayoutParams(0, -2, 1f))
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
            setPadding(14, 8, 14, 12)
        }
        footer.addView(label("Version $versionName", 10f, Color.rgb(150, 160, 175), false))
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
            setLayout(
                (resources.displayMetrics.density * 224).toInt(),
                android.view.WindowManager.LayoutParams.MATCH_PARENT
            )
            attributes = attributes.apply {
                dimAmount = 0.38f
                windowAnimations = android.R.style.Animation_Activity
            }
        }
    }
}
header.addView(menuButton)

val titleBox = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

titleBox.addView(label(
    "ALI JOBMATE",
    22f,
    white,
    true
))

titleBox.addView(label(
    "Your Smart Career Companion",
    12f,
    Color.LTGRAY,
    false
))

header.addView(
    titleBox,
    LinearLayout.LayoutParams(0, -2, 1f)
)

root.addView(header)

        val scroll = ScrollView(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 18, 16, 20)
        }

        scroll.addView(content)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        when (page) {
            "Home" -> showHome()
            "Profile" -> showProfile()
            "Jobs" -> showJobs()
            "Notices" -> showNotices()
            "Job Builder" -> showJobBuilder()
            "About" -> showAbout()
        }

        root.addView(bottomNavigation())
        setContentView(root)
    }

    // --------------------------------------------------
    // HOME DASHBOARD
    // --------------------------------------------------

    
private fun showHome() {
    val p = profile()
    val name = p.optString("name", "Job Seeker")
        .ifBlank { "Job Seeker" }

    // Welcome section
    val welcome = verticalCard()
    welcome.setPadding(18, 18, 18, 18)
    welcome.background = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(navy, navyLight)
    ).apply {
        cornerRadius = 22f
    }

    welcome.addView(centerLabel(
        "WELCOME BACK 👋",
        12f,
        Color.LTGRAY,
        true
    ))

    welcome.addView(centerLabel(
        name,
        23f,
        white,
        true
    ))

    welcome.addView(centerLabel(
        "Your career journey starts here.",
        13f,
        white,
        false
    ))

    content.addView(welcome)

    // Overview
    heading("Overview")

    val jobs = applications().length()
    val noticeCount = notices().length()

    val stats = listOf(
        "Applications" to jobs.toString(),
        "New Notices" to noticeCount.toString(),
        "Upcoming Exams" to "0",
        "Results" to "0"
    )

    val overviewColors = listOf(
        Color.rgb(229, 242, 255), // soft blue
        Color.rgb(230, 248, 239), // soft green
        Color.rgb(255, 245, 224), // soft amber
        Color.rgb(243, 235, 255)  // soft violet
    )
    val overviewIcons = listOf("📋", "🔔", "📅", "🏆")

    for (i in stats.indices step 2) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        for (j in i until minOf(i + 2, stats.size)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(10, 12, 10, 12)
                background = rounded(overviewColors[j], 16).apply {
                    setStroke(
                        (resources.displayMetrics.density).toInt().coerceAtLeast(1),
                        Color.rgb(218, 228, 242)
                    )
                }
                elevation = 1.5f
                addView(centerLabel(
                    "${overviewIcons[j]}  ${stats[j].first}",
package com.ali.jobtracker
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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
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

    private val prefs by lazy {
        getSharedPreferences("ali_job_tracker", MODE_PRIVATE)
    }

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout

    private var currentPage = "Home"
    private var menuDialog: Dialog? = null
    private var updateDialogShowing = false
    private var webView: WebView? = null
    private var pendingResizeWidth = 0
    private var pendingResizeHeight = 0
    private var pendingResizeLabel = "Image"

    private val navy = Color.rgb(0, 76, 190)
private val navyLight = Color.rgb(0, 105, 230)
private val teal = Color.rgb(0, 92, 230)
private val background = Color.rgb(247, 249, 255)
private val ink = Color.rgb(18, 35, 75)
private val muted = Color.rgb(105, 120, 150)
private val white = Color.WHITE
private val red = Color.rgb(230, 55, 65)

    private val today: String
        get() = SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date())

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    private fun profile(): JSONObject {
        return try {
            val array = JSONArray(
                prefs.getString("profiles", "[]")
            )
            array.optJSONObject(0) ?: JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun saveProfile(obj: JSONObject) {
        val array = JSONArray()
        array.put(obj)

        prefs.edit()
            .putString("profiles", array.toString())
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

    private fun saveApplications(array: JSONArray) {
        prefs.edit()
            .putString("applications", array.toString())
            .apply()

        saveCloudData()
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

        saveCloudData()
    }

    // --------------------------------------------------
    // FIREBASE
    // --------------------------------------------------

    private fun saveCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        val data = hashMapOf(
            "profiles" to listOf(profile().toMap()),
            "applications" to jsonArrayToList(applications()),
            "notifications" to jsonArrayToList(notices()),
            "updatedAt" to System.currentTimeMillis()
        )

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .set(data, SetOptions.merge())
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

    private fun syncCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .get()
            .addOnSuccessListener { document ->

                if (!document.exists()) {
                    saveCloudData()
                    return@addOnSuccessListener
                }

                val cloudProfiles =
                    document.get("profiles") as? List<*>

                if (!cloudProfiles.isNullOrEmpty()) {
                    val first = cloudProfiles[0] as? Map<*, *>

                    if (first != null) {
                        val obj = JSONObject()

                        first.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        val array = JSONArray()
                        array.put(obj)

                        prefs.edit()
                            .putString("profiles", array.toString())
                            .apply()
                    }
                }

                val cloudJobs =
                    document.get("applications") as? List<*>

                if (cloudJobs != null) {
                    val array = JSONArray()

                    cloudJobs.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("applications", array.toString())
                        .apply()
                }

                val cloudNotices =
                    document.get("notifications") as? List<*>

                if (cloudNotices != null) {
                    val array = JSONArray()

                    cloudNotices.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("notifications", array.toString())
                        .apply()
                }

                showPage("Home")
            }
    }

    // --------------------------------------------------
    // ACTIVITY START
    // --------------------------------------------------

   
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    auth = FirebaseAuth.getInstance()
    db = FirebaseFirestore.getInstance()

    createNotificationChannel()

    // Always open Home first
    showPage("Home")

    // Start background monitoring
    NoticeWorker.schedule(this, 15)

    // Sync data if user is logged in
    if (auth.currentUser != null) {
        syncCloudData()
    }

    requestNotificationPermission()
    checkForAppUpdate(showNoUpdateMessage = false)
}


    // --------------------------------------------------
    // NOTIFICATION PERMISSION
    // --------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                 "ali_job_notices",
                "ALI JOBMATE Alerts",
                NotificationManager.IMPORTANCE_HIGH
            )

            channel.description =
                "Job exam, result and notice notifications"

            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager

            manager.createNotificationChannel(channel)
        }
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
    // --------------------------------------------------
// --------------------------------------------------
// LOGIN CHECK
// --------------------------------------------------


private fun showLogin() {
    currentPage = "Login"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(24, 24, 24, 24)
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    page.addView(logo, LinearLayout.LayoutParams(125, 125))

    page.addView(label("ALI JOBMATE", 32f, navy, true))
    page.addView(label(
        "Track • Apply • Get Notified",
        16f, ink, true
    ))

    val illustration = verticalCard().apply {
        gravity = Gravity.CENTER
        setPadding(18, 25, 18, 25)
        background = rounded(Color.rgb(225, 238, 255), 22)
    }

    illustration.addView(label("🔎  JOBS  💻", 27f, navy, true))
    illustration.addView(label(
        "Your Smart Job Tracking Partner",
        17f, ink, true
    ))
    illustration.addView(label(
        "Save applications, get latest notices\nand never miss an opportunity!",
        14f, muted, false
    ))

    page.addView(illustration)

    page.addView(button("👤  Create Account") {
        showCreateAccount()
    })

    val loginButton = button("➜  Login") {
        showEmailLogin()
    }
    loginButton.setTextColor(navy)
    loginButton.background = rounded(white, 18)
    page.addView(loginButton)

    page.addView(label("────────────  or  ────────────",
        14f, muted, false))

    val googleButton = button("🌐  Continue with Google") {
        toast("Google Sign-In needs Firebase Google provider setup.")
    }
    googleButton.setTextColor(ink)
    googleButton.background = rounded(white, 16)
    page.addView(googleButton)

    page.addView(label(
        "Made for a Better Career 💙",
        14f, navy, true
    ))

    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}

private fun showEmailLogin() {
    currentPage = "Login"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(6, 18, 6, 24)
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(20, 26, 20, 30)
        background = rounded(navy, 28)
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    header.addView(logo, LinearLayout.LayoutParams(76, 76))
    header.addView(label("ALI JOBMATE", 27f, white, true))
    header.addView(label("Find • Apply • Track", 14f, white, false))
    val headerParams = LinearLayout.LayoutParams(-1, -2)
    headerParams.bottomMargin = 18
    page.addView(header, headerParams)

    val card = verticalCard().apply {
        setPadding(8, 24, 8, 22)
        background = rounded(white, 24)
    }
    card.addView(centerLabel("Welcome Back!", 27f, ink, true))
    card.addView(centerLabel("Login to continue to your account", 14f, muted, false))

    val email = authField("✉", "Email Address")
    email.inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or
        android.text.InputType.TYPE_CLASS_TEXT

    val password = authField("🔒", "Password")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    card.addView(email)
    card.addView(password)

    val showPassword = CheckBox(this).apply {
        text = "Show Password"
        textSize = 13f
        setTextColor(muted)
        setOnCheckedChangeListener { _, checked ->
            val pos = password.selectionStart
            password.transformationMethod =
                if (checked) android.text.method.HideReturnsTransformationMethod.getInstance()
                else android.text.method.PasswordTransformationMethod.getInstance()
            password.setSelection(pos.coerceAtLeast(0))
        }
    }
    card.addView(showPassword)

    card.addView(button("Login") {
        val e = email.text.toString().trim()
        val p = password.text.toString()
        if (e.isBlank() || p.isBlank()) {
            toast("Enter email and password")
            return@button
        }
        auth.signInWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                val user = auth.currentUser
                user?.reload()
                    ?.addOnSuccessListener {
                        if (auth.currentUser?.isEmailVerified == true) {
                            syncCloudData()
                            showPage("Home")
                        } else {
                            showEmailVerificationDialog()
                        }
                    }
                    ?.addOnFailureListener {
                        showEmailVerificationDialog()
                    }
            }
            .addOnFailureListener { toast(it.message ?: "Login failed") }
    })

    card.addView(label("OR CONTINUE WITH", 12f, muted, true).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setPadding(0, 8, 0, 8)
    })
    val google = button("🌐  Continue with Google") {
        toast("Google Sign-In needs Firebase Google provider setup.")
    }
    google.setTextColor(navy)
    google.background = rounded(Color.rgb(239, 245, 255), 16)
    card.addView(google)

    card.addView(label("Forgot Password?", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 12, 0, 12)
        setOnClickListener {
            val e = email.text.toString().trim()
            if (e.isBlank()) toast("Enter your email first")
            else auth.sendPasswordResetEmail(e)
                .addOnSuccessListener { toast("Password reset email sent") }
                .addOnFailureListener { toast(it.message ?: "Reset failed") }
        }
    })

    card.addView(label("Don't have an account?  Create Account", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 8, 0, 8)
        setOnClickListener { showCreateAccount() }
    })
    card.addView(label("✓ Verify your email for full access", 12f, muted, false).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    })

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
        .setTitle("Email Verification Required")
        .setMessage("Verify your email from the link sent to your inbox. After verification, tap “I've verified”.")
        .setPositiveButton("I've verified") { _, _ ->
            user.reload()
                .addOnSuccessListener {
                    if (auth.currentUser?.isEmailVerified == true) {
                        syncCloudData()
                        showPage("Home")
                    } else {
                        toast("Email is not verified yet. Check your inbox.")
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Could not check verification.")
                }
        }
        .setNeutralButton("Resend email") { _, _ ->
            user.sendEmailVerification()
                .addOnSuccessListener {
                    toast("Verification email sent again.")
                }
                .addOnFailureListener {
                    toast(it.message ?: "Could not resend verification email.")
                }
        }
        .setNegativeButton("Later", null)
        .show()
}

private fun showCreateAccount() {
    currentPage = "Create Account"

    root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(this@MainActivity.background)
    }

    val scroll = ScrollView(this)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(12, 18, 12, 24)
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(20, 24, 20, 28)
        background = rounded(navy, 28)
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    header.addView(logo, LinearLayout.LayoutParams(70, 70))
    header.addView(label("ALI JOBMATE", 25f, white, true))
    header.addView(label("Find • Apply • Track", 14f, white, false))
    val headerParams = LinearLayout.LayoutParams(-1, -2)
    headerParams.bottomMargin = 18
    page.addView(header, headerParams)

    val card = verticalCard().apply {
        setPadding(12, 24, 12, 22)
        background = rounded(white, 24)
    }
    card.addView(centerLabel("Create Account", 27f, ink, true))
    card.addView(centerLabel("Start your job tracking journey", 14f, muted, false))

    val email = authField("✉", "Email Address")
    email.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    val password = authField("🔒", "Password (minimum 6 characters)")
    password.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    val confirm = authField("🔒", "Confirm Password")
    confirm.inputType = android.text.InputType.TYPE_CLASS_TEXT or
        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    card.addView(email)
    card.addView(password)
    card.addView(confirm)

    card.addView(button("Create Account") {
        val e = email.text.toString().trim()
        val p = password.text.toString()
        val c = confirm.text.toString()
        if (e.isBlank() || p.length < 6 || p != c) {
            toast("Check email and passwords")
            return@button
        }
        auth.createUserWithEmailAndPassword(e, p)
            .addOnSuccessListener {
                auth.currentUser?.sendEmailVerification()
                    ?.addOnSuccessListener {
                        saveCloudData()
                        toast("Account created. Please verify your email.")
                        showEmailLogin()
                    }
                    ?.addOnFailureListener { toast("Verification email failed.") }
            }
            .addOnFailureListener { toast(it.message ?: "Account creation failed") }
    })

    card.addView(label("Already have an account?  Login", 14f, navy, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, 14, 0, 8)
        setOnClickListener { showEmailLogin() }
    })
    card.addView(label("✓ Email verification required", 12f, muted, false).apply {
        gravity = Gravity.CENTER
    })

    page.addView(card)
    scroll.addView(page)
    root.addView(scroll)
    setContentView(root)
}

private fun authField(icon: String, hintText: String): EditText {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    return EditText(this).apply {
        hint = "$icon  $hintText"
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        setSingleLine(true)
        maxLines = 1
        // Give the input more usable width and height so long text scrolls less.
        setHorizontallyScrolling(true)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        includeFontPadding = true
        minHeight = dp(68)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = rounded(Color.rgb(247, 249, 255), dp(14))
        setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
        val params = LinearLayout.LayoutParams(-1, dp(68))
        params.bottomMargin = dp(14)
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
        if (page != "Home" && page != "About") {
            val user = auth.currentUser
            if (user == null || !user.isEmailVerified) {
                showLogin()
                toast("Login and verify your email first.")
                return
            }
        }
        currentPage = page

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
setBackgroundColor(this@MainActivity.background)        }

val header = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(16, 14, 16, 14)
    setBackgroundColor(navy)
}

val menuButton = TextView(this).apply {
    text = "☰"
    textSize = 30f
    setTextColor(white)
    gravity = Gravity.CENTER
    setPadding(8, 4, 18, 4)

    setOnClickListener {
        if (menuDialog?.isShowing == true) {
            menuDialog?.dismiss()
            menuDialog = null
            return@setOnClickListener
        }

        val user = auth.currentUser
        val loggedIn = user != null && user.isEmailVerified
        val menuItems = if (loggedIn) {
            listOf(
                Triple("⌂", "Home", "Dashboard"),
                Triple("▣", "Jobs", "Saved job applications"),
                Triple("♢", "Notification", "Job updates and alerts"),
                Triple("▤", "Job Builder", "CV, photo and signature tools"),
                Triple("♙", "Profile", "Personal information"),
                Triple("ⓘ", "About", "About ALI JOBMATE"),
                Triple("⇥", "Logout", "Sign out from your account")
            )
        } else {
            listOf(
                Triple("⌂", "Home", "Dashboard"),
                Triple("⇥", "Login", "Login to your account"),
                Triple("+", "Create Account", "Create a new account"),
                Triple("ⓘ", "About", "About ALI JOBMATE")
            )
        }

        val drawer = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val drawerHeader = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 26, 14, 18)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(navy, navyLight)
            )
        }
        val drawerTop = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        drawerTop.addView(label("ALI JOBMATE", 19f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        val closeButton = TextView(this@MainActivity).apply {
            text = "×"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(8, 0, 4, 4)
            setOnClickListener { menuDialog?.dismiss() }
        }
        drawerTop.addView(closeButton, LinearLayout.LayoutParams(38, 38))
        drawerHeader.addView(drawerTop)
        drawerHeader.addView(label(
            if (loggedIn) "Welcome back!" else "Your Smart Career Companion",
            12f, Color.rgb(225, 237, 255), false
        ))
        drawer.addView(drawerHeader, LinearLayout.LayoutParams(-1, -2))

        val menuScroll = ScrollView(this@MainActivity)
        val menuList = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 14, 10, 12)
        }
        menuItems.forEach { item ->
            val menuRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 9, 8, 9)
                minimumHeight = (resources.displayMetrics.density * 58).toInt()
                background = rounded(
                    if (item.second == "Logout") Color.rgb(255, 247, 247)
                    else Color.rgb(247, 250, 255), 12
                )
                isClickable = true
                isFocusable = true
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            val menuIcon = TextView(this@MainActivity).apply {
                text = item.first
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(if (item.second == "Logout") Color.rgb(202, 104, 104) else Color.rgb(88, 137, 195))
                isClickable = false
                isFocusable = false
            }
            menuRow.addView(menuIcon, LinearLayout.LayoutParams(36, 40))
            val menuText = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(7, 0, 0, 0)
                isClickable = false
                isFocusable = false
            }
            menuText.addView(label(
                item.second, 14f,
                if (item.second == "Logout") Color.rgb(185, 82, 82) else Color.rgb(44, 62, 86), true
            ))
            menuText.addView(label(item.third, 10f, Color.rgb(135, 147, 163), false))
            menuRow.addView(menuText, LinearLayout.LayoutParams(0, -2, 1f))
            menuList.addView(menuRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })

            val selectMenuItem = {
                menuDialog?.dismiss()
                when (item.second) {
                    "Home" -> showPage("Home")
                    "Login" -> showEmailLogin()
                    "Create Account" -> showCreateAccount()
                    "Jobs" -> showPage("Jobs")
                    "Notification" -> showPage("Notices")
                    "Job Builder" -> showPage("Job Builder")
                    "Profile" -> showPage("Profile")
                    "About" -> showPage("About")
                    "Logout" -> {
                        auth.signOut()
                        showPage("Home")
                        toast("Logged out successfully")
                    }
                }
            }
            menuRow.setOnClickListener { selectMenuItem() }
        }

        val updateRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 10, 8, 10)
            minimumHeight = (resources.displayMetrics.density * 56).toInt()
            background = rounded(Color.rgb(235, 244, 255), 12)
            isClickable = true
            isFocusable = true
        }
        val updateIcon = TextView(this@MainActivity).apply {
            text = "↻"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(83, 137, 205))
            isClickable = false
        }
        updateRow.addView(updateIcon, LinearLayout.LayoutParams(36, 40))
        val updateText = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(7, 0, 0, 0)
            isClickable = false
        }
        updateText.addView(label("Apps Update Now", 14f, Color.rgb(48, 75, 112), true))
        updateText.addView(label("Check latest version", 10f, Color.rgb(135, 147, 163), false))
        updateRow.addView(updateText, LinearLayout.LayoutParams(0, -2, 1f))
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
            setPadding(14, 8, 14, 12)
        }
        footer.addView(label("Version $versionName", 10f, Color.rgb(150, 160, 175), false))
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
            setLayout(
                (resources.displayMetrics.density * 224).toInt(),
                android.view.WindowManager.LayoutParams.MATCH_PARENT
            )
            attributes = attributes.apply {
                dimAmount = 0.38f
                windowAnimations = android.R.style.Animation_Activity
            }
        }
    }
}
header.addView(menuButton)

val titleBox = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

titleBox.addView(label(
    "ALI JOBMATE",
    22f,
    white,
    true
))

titleBox.addView(label(
    "Your Smart Career Companion",
    12f,
    Color.LTGRAY,
    false
))

header.addView(
    titleBox,
    LinearLayout.LayoutParams(0, -2, 1f)
)

root.addView(header)

        val scroll = ScrollView(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 18, 16, 20)
        }

        scroll.addView(content)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        when (page) {
            "Home" -> showHome()
            "Profile" -> showProfile()
            "Jobs" -> showJobs()
            "Notices" -> showNotices()
            "Job Builder" -> showJobBuilder()
            "About" -> showAbout()
        }

        root.addView(bottomNavigation())
        setContentView(root)
    }

    // --------------------------------------------------
    // HOME DASHBOARD
    // --------------------------------------------------

    
private fun showHome() {
    val p = profile()
    val name = p.optString("name", "Job Seeker")
        .ifBlank { "Job Seeker" }

    // Welcome section
    val welcome = verticalCard()
    welcome.setPadding(18, 18, 18, 18)
    welcome.background = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(navy, navyLight)
    ).apply {
        cornerRadius = 22f
    }

    welcome.addView(centerLabel(
        "WELCOME BACK 👋",
        12f,
        Color.LTGRAY,
        true
    ))

    welcome.addView(centerLabel(
        name,
        23f,
        white,
        true
    ))

    welcome.addView(centerLabel(
        "Your career journey starts here.",
        13f,
        white,
        false
    ))

    content.addView(welcome)

    // Overview
    heading("Overview")

    val jobs = applications().length()
    val noticeCount = notices().length()

    val stats = listOf(
        "Applications" to jobs.toString(),
        "New Notices" to noticeCount.toString(),
        "Upcoming Exams" to "0",
        "Results" to "0"
    )

    val overviewColors = listOf(
        Color.rgb(229, 242, 255), // soft blue
        Color.rgb(230, 248, 239), // soft green
        Color.rgb(255, 245, 224), // soft amber
        Color.rgb(243, 235, 255)  // soft violet
    )
    val overviewIcons = listOf("📋", "🔔", "📅", "🏆")

    for (i in stats.indices step 2) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        for (j in i until minOf(i + 2, stats.size)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(10, 12, 10, 12)
                background = rounded(overviewColors[j], 16).apply {
                    setStroke(
                        (resources.displayMetrics.density).toInt().coerceAtLeast(1),
                        Color.rgb(218, 228, 242)
                    )
                }
                elevation = 1.5f
                addView(centerLabel(
                    "${overviewIcons[j]}  ${stats[j].first}",
                    14f,
                    ink,
                    true
                ))
                addView(centerLabel(
                    stats[j].second,
                    32f,
                    navy,
                    true
                ))
            }

            row.addView(
                card,
                LinearLayout.LayoutParams(0, 160, 1f).apply {
                    if (j == i) marginEnd = 6
                    else marginStart = 6
                    bottomMargin = 12
                }
            )
        }

        content.addView(row)
    }

    // Career support banner
    val career = verticalCard()
    career.setPadding(18, 16, 18, 16)
    career.background = rounded(
        Color.rgb(230, 240, 255),
        18
    )

    career.addView(centerLabel(
        "Build Your Career 🚀",
        18f,
        navy,
        true
    ))

    career.addView(centerLabel(
        "Manage applications, prepare for exams and stay updated.",
        13f,
        ink,
        false
    ))

    content.addView(career)

    // Quick access
    heading("Quick Access")

    val shortcuts: List<Pair<String, () -> Unit>> = listOf(
        "📋\nMy Applications" to { showPage("Jobs") },
        "🔔\nNotice Center" to { showPage("Notices") },
        "📅\nExam Schedule" to { requireLogin { showPage("Jobs") } },
        "🏆\nResults" to { requireLogin { showPage("Notices") } },
        "📝\nMy Profile" to { requireLogin { showPage("Profile") } },
        "🌐\nTeletalk Auto Fill" to { requireLogin { showTeletalk() } },
        "🤖\nAI Career Assistant" to { requireLogin { showCareerAssistant() } },
        "🧰\nJob Builder" to { requireLogin { showPage("Job Builder") } }
    )

    val shortcutColors = listOf(
        Color.rgb(232, 243, 255),
        Color.rgb(232, 248, 240),
        Color.rgb(244, 238, 255),
        Color.rgb(255, 245, 229),
        Color.rgb(255, 236, 239),
        Color.rgb(229, 246, 250),
        Color.rgb(255, 241, 232),
        Color.rgb(238, 244, 232)
    )

    shortcuts.chunked(2).forEachIndexed { rowIndex, pair ->
        val shortcutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        pair.forEachIndexed { index, shortcut ->
            val colorIndex = rowIndex * 2 + index
            val tile = quickAccess(
                shortcut.first,
                shortcut.second,
                shortcutColors[colorIndex.coerceAtMost(shortcutColors.lastIndex)]
            )
            val params = LinearLayout.LayoutParams(0, 148, 1f)
            if (index == 0) params.marginEnd = 8
            else params.marginStart = 8
            params.bottomMargin = 16
            shortcutRow.addView(tile, params)
        }
        if (pair.size == 1) {
            shortcutRow.addView(View(this), LinearLayout.LayoutParams(0, 126, 1f).apply {
                marginStart = 8
            })
        }
        content.addView(shortcutRow)
    }

    // App updates are available from the hamburger sidebar.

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
                    "A new version of ALI JOBMATE is available."
                }
                val dialog = AlertDialog.Builder(this)
                    .setTitle("ALI JOBMATE Update")
                    .setMessage("Version $latestVersion is available.\n\n$message")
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

    private fun showAbout() {
        heading("About ALI JOBMATE")
        paragraph("ALI JOBMATE helps you organize job applications, track notices and prepare for your career.")

        val card = verticalCard()
        card.addView(centerLabel("ALI JOBMATE", 23f, navy, true))
        card.addView(centerLabel("Find • Apply • Track", 15f, ink, true))
        card.addView(centerLabel("Keep your profile and application details together, view job-related notices, and use Job Builder tools.", 14f, muted, false))
        content.addView(card)
        paragraph("Some features, including automatic result detection and Google Sign-In, may require additional setup and are not yet fully active.")
    }

    // --------------------------------------------------
    // BOTTOM NAVIGATION
    // --------------------------------------------------

    private fun bottomNavigation(): LinearLayout {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(5, 8, 5, 8)
            setBackgroundColor(white)
        }

        val pages = listOf(
    "Home",
    "Jobs",
    "Notices",
    "Profile"
)

        pages.forEach { page ->
            val item = TextView(this).apply {
                text = when (page) {
    "Home" -> "⌂\nHome"
    "Jobs" -> "▤\nApplications"
    "Notices" -> "♧\nNotifications"
    "Profile" -> "●\nProfile"
    else -> page
}
                textSize = 12f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(
                    if (currentPage == page) teal else muted
                )
                setPadding(4, 10, 4, 10)

                setOnClickListener {
                    showPage(page)
                }
            }

            nav.addView(
                item,
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }

        return nav
    }
        // --------------------------------------------------
    // PROFILE
    // --------------------------------------------------

    private fun showProfile() {
        heading("My Profile")
        paragraph("Your single profile is used for job applications, CV and Teletalk Auto Fill.")

        val p = profile()

        val name = editField("Full Name (English)")
        name.setText(p.optString("name"))

        val banglaName = editField("Full Name (Bangla)")
        banglaName.setText(p.optString("banglaName"))

        val father = editField("Father's Name")
        father.setText(p.optString("father"))

        val mother = editField("Mother's Name")
        mother.setText(p.optString("mother"))

        val dob = editField("Date of Birth (DD-MM-YYYY)")
        dob.setText(p.optString("dob"))

        val mobile = editField("Mobile Number")
        mobile.setText(p.optString("mobile"))

        val email = editField("Email")
        email.setText(p.optString("email"))

        val nid = editField("NID Number")
        nid.setText(p.optString("nid"))

        val present = editField("Present Address")
        present.setText(p.optString("presentAddress"))

        val permanent = editField("Permanent Address")
        permanent.setText(p.optString("permanentAddress"))

        val profileBox = verticalCard().apply {
            setPadding(16, 18, 16, 8)
            background = rounded(white, 18)
        }

        listOf(
            name,
            banglaName,
            father,
            mother,
            dob,
            mobile,
            email,
            nid,
            present,
            permanent
        ).forEach {
            profileBox.addView(it)
        }
        content.addView(profileBox)

        heading("Education Information")

        val educationContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(educationContainer)

        val educationArray =
            p.optJSONArray("education") ?: JSONArray()

        for (i in 0 until educationArray.length()) {
            val obj = educationArray.optJSONObject(i) ?: continue
            addEducationForm(educationContainer, obj)
        }

        content.addView(button("+ Add Education") {
            addEducationForm(educationContainer, JSONObject())
        })

        content.addView(button("Save Profile") {
            val updated = JSONObject()

            updated.put("name", name.text.toString().trim())
            updated.put("banglaName", banglaName.text.toString().trim())
            updated.put("father", father.text.toString().trim())
            updated.put("mother", mother.text.toString().trim())
            updated.put("dob", dob.text.toString().trim())
            updated.put("mobile", mobile.text.toString().trim())
            updated.put("email", email.text.toString().trim())
            updated.put("nid", nid.text.toString().trim())
            updated.put("presentAddress", present.text.toString().trim())
            updated.put("permanentAddress", permanent.text.toString().trim())

            val savedEducation = JSONArray()

            for (i in 0 until educationContainer.childCount) {
                val item = educationContainer.getChildAt(i)
                    as? LinearLayout ?: continue

                val fields = mutableListOf<EditText>()

                for (j in 0 until item.childCount) {
                    val child = item.getChildAt(j)
                    if (child is EditText) fields.add(child)
                }

                if (fields.size >= 7) {
                    val degree = fields[0].text.toString().trim()
                    if (degree.isNotBlank()) {
                        val edu = JSONObject()
                        edu.put("degree", degree)
                        edu.put("institute", fields[1].text.toString())
                        edu.put("board", fields[2].text.toString())
                        edu.put("subject", fields[3].text.toString())
                        edu.put("year", fields[4].text.toString())
                        edu.put("result", fields[5].text.toString())
                        edu.put("roll", fields[6].text.toString())
                        savedEducation.put(edu)
                    }
                }
            }

            updated.put("education", savedEducation)
            saveProfile(updated)

            toast("Profile saved successfully")
        })

        content.addView(button("Import from Education Board Result") {
            toast("Education result import will be connected in the next integration step.")
        })

        content.addView(button("Logout") {
            AlertDialog.Builder(this)
                .setTitle("Logout")
                .setMessage("Are you sure you want to logout?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Logout") { _, _ ->
                    auth.signOut()
                    showLogin()
                }
                .show()
        })
    }

    private fun addEducationForm(
        container: LinearLayout,
        old: JSONObject
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
            background = rounded(Color.WHITE, 12)
        }

        val degree = editField("Degree / Exam (JSC / SSC / HSC / Diploma...)")
        degree.setText(old.optString("degree"))

        val institute = editField("Institute Name")
        institute.setText(old.optString("institute"))

        val board = editField("Board / University")
        board.setText(old.optString("board"))

        val subject = editField("Group / Subject")
        subject.setText(old.optString("subject"))

        val year = editField("Passing Year")
        year.setText(old.optString("year"))

        val result = editField("GPA / CGPA / Result")
        result.setText(old.optString("result"))

        val roll = editField("Roll Number")
        roll.setText(old.optString("roll"))

        listOf(
            degree,
            institute,
            board,
            subject,
            year,
            result,
            roll
        ).forEach {
            box.addView(it)
        }

        box.addView(button("Remove Education") {
            container.removeView(box)
        })

        val params = LinearLayout.LayoutParams(
            -1,
            -2
        )
        params.bottomMargin = 12

        container.addView(box, params)
    }

    // --------------------------------------------------
    // JOB APPLICATIONS
    // --------------------------------------------------

    private fun showJobs() {
        heading("Job Applications")
        paragraph("Save your applications and keep track of exam and result updates.")

        content.addView(button("+ Add Job Application") {
            showAddJob()
        })

        val array = applications()

        if (array.length() == 0) {
            paragraph("No job applications added yet.")
        }

        for (i in array.length() - 1 downTo 0) {
            val job = array.optJSONObject(i) ?: continue

            val card = verticalCard()

            card.addView(label(
                job.optString("organization", "Organization"),
                17f,
                ink,
                true
            ))

            card.addView(label(
                "Post: ${job.optString("post")}",
                13f,
                muted,
                false
            ))

            card.addView(label(
                "Roll: ${job.optString("roll")}",
                13f,
                muted,
                false
            ))

            card.addView(label(
                "Exam: ${job.optString("examDate", "Not announced")}",
                13f,
                muted,
                false
            ))

            card.addView(label(
                "Status: ${job.optString("status", "Applied")}",
                13f,
                teal,
                true
            ))

            card.addView(button("Open Official Website") {
                val url = job.optString("url")
                if (url.startsWith("https://")) {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    )
                } else {
                    toast("Invalid official website URL")
                }
            })

            card.addView(button("Delete Application") {
                AlertDialog.Builder(this)
                    .setTitle("Delete application?")
                    .setMessage("This application will be removed from this device.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        val updated = JSONArray()

                        for (j in 0 until array.length()) {
                            if (j != i) {
                                updated.put(array.optJSONObject(j))
                            }
                        }

                        saveApplications(updated)
                        showPage("Jobs")
                    }
                    .show()
            })

            content.addView(card)
        }
    }

    private fun showAddJob() {
        val organization = editField("Organization / Department")
        val post = editField("Post Name")
        val url = editField("Official Application Website")
        val roll = editField("Applicant Roll Number")
        val userId = editField("User ID")
        val examDate = editField("Exam Date (if announced)")

        val box = verticalCard().apply {
            setPadding(16, 18, 16, 8)
            background = rounded(white, 18)
        }

        val formHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2, 4, 2, 12)
        }
        val formTitle = label("New Job Application", 19f, navy, true)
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

        listOf(organization, post, url, roll, userId, examDate).forEach {
            box.addView(it)
        }

        box.addView(button("Save Application") {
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

            val job = JSONObject()

            job.put("organization", organization.text.toString().trim())
            job.put("post", post.text.toString().trim())
            job.put("url", website)
            job.put("roll", roll.text.toString().trim())
            job.put("userId", userId.text.toString().trim())
            job.put("examDate", examDate.text.toString().trim())
            job.put("status", "Applied")
            job.put("applicationDate", today)
            job.put("createdAt", System.currentTimeMillis())

            val array = applications()
            array.put(job)

            saveApplications(array)

            toast("Job application saved")
            showPage("Jobs")
        })

        content.addView(box)
    }
        // --------------------------------------------------
    // NOTICE CENTER
    // --------------------------------------------------

    private fun showNotices() {
        heading("Notice Center")
        paragraph("Your job-related notice and alert history.")

        content.addView(button("Refresh Notices") {
            toast("Background monitoring is handled by NoticeWorker.")
        })

        val array = notices()

        if (array.length() == 0) {
            paragraph("No notices available yet.")
        }

        for (i in array.length() - 1 downTo 0) {
            val obj = array.optJSONObject(i) ?: continue

            val card = verticalCard()

            card.addView(label(
                obj.optString("title", "Job Notice"),
                16f,
                ink,
                true
            ))

            card.addView(label(
                obj.optString("organization", ""),
                13f,
                muted,
                false
            ))

            card.addView(label(
                obj.optString("date", ""),
                12f,
                muted,
                false
            ))

            val link = obj.optString("url")

            card.addView(button("Open Notice") {
                if (link.startsWith("https://")) {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(link))
                    )
                } else {
                    toast("Notice link is unavailable")
                }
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

    private fun openTeletalk(url: String) {
        heading("Teletalk Application")

        val browser = WebView(this)

        webView = browser

        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true

        browser.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                val host = request?.url?.host ?: return true

                return !(
                    host == "teletalk.com.bd" ||
                    host.endsWith(".teletalk.com.bd")
                )
            }

            override fun onPageFinished(
                view: WebView?,
                url: String?
            ) {
                fillTeletalkFields()
            }
        }

        content.addView(
            browser,
            LinearLayout.LayoutParams(
                -1,
                650
            )
        )

        browser.loadUrl(url)
    }

    private fun fillTeletalkFields() {
        val p = profile()

        val values = JSONObject()

        values.put("name", p.optString("name"))
        values.put("banglaName", p.optString("banglaName"))
        values.put("father", p.optString("father"))
        values.put("mother", p.optString("mother"))
        values.put("dob", p.optString("dob"))
        values.put("mobile", p.optString("mobile"))
        values.put("email", p.optString("email"))
        values.put("nid", p.optString("nid"))
        values.put("presentAddress", p.optString("presentAddress"))
        values.put("permanentAddress", p.optString("permanentAddress"))

        val script = """
            (function() {
                const data = ${values.toString()};
                const fields = document.querySelectorAll('input, textarea');

                fields.forEach(function(field) {
                    const labelText = (
                        (field.name || '') + ' ' +
                        (field.id || '') + ' ' +
                        (field.placeholder || '')
                    ).toLowerCase();

                    let value = null;

                    if (labelText.includes('father')) value = data.father;
                    else if (labelText.includes('mother')) value = data.mother;
                    else if (labelText.includes('mobile')) value = data.mobile;
                    else if (labelText.includes('email')) value = data.email;
                    else if (labelText.includes('birth') || labelText.includes('dob')) value = data.dob;
                    else if (labelText.includes('nid')) value = data.nid;
                    else if (labelText.includes('bangla')) value = data.banglaName;
                    else if (labelText.includes('name')) value = data.name;
                    else if (labelText.includes('address')) value = data.presentAddress;

                    if (value && !field.value) {
                        field.value = value;
                        field.dispatchEvent(new Event('input', {bubbles:true}));
                        field.dispatchEvent(new Event('change', {bubbles:true}));
                    }
                });
            })();
        """.trimIndent()

        webView?.evaluateJavascript(script, null)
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
            .setTitle("$kind Resize")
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
        val widthField = editField("Width (pixels)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("300")
        }
        val heightField = editField("Height (pixels)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (kind == "Photo") "300" else "80")
        }
        panel.addView(widthField)
        panel.addView(heightField)
        AlertDialog.Builder(this)
            .setTitle("Custom $kind Size")
            .setMessage("Enter the exact output dimensions in pixels.")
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

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 702 || resultCode != RESULT_OK) return
        val source = data?.data ?: return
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
                .setTitle("Resize Complete")
                .setMessage("$pendingResizeLabel saved successfully.\nSize: ${pendingResizeWidth} × ${pendingResizeHeight} px\nSaved in your device Gallery.")
                .setPositiveButton("Open Image") { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(savedUri), "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                }
                .setNegativeButton("Done", null)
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

        val objective = editField("Career Objective")
        val skills = editField("Skills")
        val experience = editField("Work Experience")
        val languages = editField("Languages")

        content.addView(objective)
        content.addView(skills)
        content.addView(experience)
        content.addView(languages)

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
                .setTitle("CV Preview")
                .setMessage(cv)
                .setPositiveButton("Share") { _, _ ->
                    val intent = Intent(Intent.ACTION_SEND)
                    intent.type = "text/plain"
                    intent.putExtra(Intent.EXTRA_TEXT, cv)
                    startActivity(
                        Intent.createChooser(intent, "Share CV")
                    )
                }
                .setNegativeButton("Close", null)
                .show()
        })
    }

    // --------------------------------------------------
    // AI CAREER ASSISTANT
    // --------------------------------------------------

    private fun showCareerAssistant() {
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

    private fun label(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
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

    private fun editField(hintText: String): EditText {
        return EditText(this).apply {
            hint = hintText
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
            this.text = text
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
            text = title
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(12, 16, 12, 16)
            background = rounded(tileColor, 18).apply {
                setStroke(
                    (resources.displayMetrics.density).toInt().coerceAtLeast(1),
                    Color.rgb(220, 229, 241)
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

    private fun rounded(
        color: Int,
        radius: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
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
            message,
            Toast.LENGTH_LONG
        ).show()
    }

    // --------------------------------------------------
    // BACK BUTTON
    // --------------------------------------------------

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (webView != null) {
            webView?.destroy()
            webView = null
            showPage("Home")
        } else if (currentPage != "Home") {
            showPage("Home")
        } else {
            super.onBackPressed()
        }
    }
}