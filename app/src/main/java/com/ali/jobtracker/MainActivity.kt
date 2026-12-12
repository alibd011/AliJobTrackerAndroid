
package com.ali.jobtracker

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    private val prefs by lazy {
        getSharedPreferences("ali_job_tracker", MODE_PRIVATE)
    }

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout

    private var web: WebView? = null

    private val navy = Color.rgb(13, 27, 52)
    private val navyLight = Color.rgb(25, 45, 75)
    private val teal = Color.rgb(22, 184, 166)
    private val bg = Color.rgb(244, 247, 251)
    private val ink = Color.rgb(31, 41, 55)
    private val muted = Color.rgb(110, 125, 145)
    private val white = Color.WHITE

    private val today: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private data class EducationForm(
        val panel: LinearLayout,
        val degree: Spinner,
        val customDegree: EditText,
        val institute: EditText,
        val board: EditText,
        val subject: EditText,
        val year: EditText,
        val result: EditText,
        val roll: EditText
    )

    private val educationStages = listOf(
        "JSC / সমমান",
        "SSC / সমমান",
        "HSC / সমমান",
        "Diploma / সমমান",
        "Honours / সমমান",
        "Masters / সমমান",
        "PhD / সমমান",
        "Other / Custom"
    )

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    // One profile only: old multiple profiles are reduced to the first.
    private fun profiles(): JSONArray {
        return try {
            val saved = JSONArray(prefs.getString("profiles", "[]"))
            val result = JSONArray()

            if (saved.length() > 0) {
                val first = saved.optJSONObject(0)
                if (first != null) result.put(first)
            }

            if (saved.length() > 1) {
                prefs.edit().putString("profiles", result.toString()).apply()
            }

            result
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun applications(): JSONArray =
        try {
            JSONArray(prefs.getString("applications", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

    private fun notices(): JSONArray =
        try {
            JSONArray(prefs.getString("notifications", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

    private fun saveProfiles(array: JSONArray) {
        val single = JSONArray()
        if (array.length() > 0) {
            array.optJSONObject(0)?.let { single.put(it) }
        }

        prefs.edit().putString("profiles", single.toString()).apply()
        saveCloudData()
    }

    private fun saveApplications(array: JSONArray) {
        prefs.edit().putString("applications", array.toString()).apply()
        saveCloudData()
    }

    private fun saveNotices(array: JSONArray) {
        prefs.edit().putString("notifications", array.toString()).apply()
        saveCloudData()
    }

    // --------------------------------------------------
    // FIREBASE CLOUD DATA CONVERSION
    // --------------------------------------------------

    private fun jsonToFirebase(value: Any?): Any? {
        return when (value) {
            null, JSONObject.NULL -> null

            is JSONObject -> {
                val map = mutableMapOf<String, Any?>()
                val keys = value.keys()

                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = jsonToFirebase(value.opt(key))
                }
                map
            }

            is JSONArray -> {
                val list = mutableListOf<Any?>()
                for (i in 0 until value.length()) {
                    list.add(jsonToFirebase(value.opt(i)))
                }
                list
            }

            is String, is Number, is Boolean -> value
            else -> value.toString()
        }
    }

    private fun firebaseToJson(value: Any?): Any? {
        return when (value) {
            null -> JSONObject.NULL

            is Map<*, *> -> {
                val obj = JSONObject()
                for ((key, item) in value) {
                    if (key != null) {
                        obj.put(key.toString(), firebaseToJson(item))
                    }
                }
                obj
            }

            is List<*> -> {
                val arr = JSONArray()
                value.forEach { arr.put(firebaseToJson(it)) }
                arr
            }

            else -> value
        }
    }

    private fun jsonToList(array: JSONArray): List<Map<String, Any?>> {
        val result = mutableListOf<Map<String, Any?>>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val converted = jsonToFirebase(obj)
            @Suppress("UNCHECKED_CAST")
            val map = converted as? Map<String, Any?> ?: continue
            result.add(map)
        }

        return result
    }

    private fun listToJson(value: Any?): JSONArray {
        val result = JSONArray()
        val list = value as? List<*> ?: return result

        for (item in list) {
            result.put(firebaseToJson(item))
        }

        return result
    }

    private fun cloudDocument() =
        db.collection("users")
            .document(auth.currentUser!!.uid)
            .collection("private")
            .document("data")

    private fun saveCloudData() {
        val user = auth.currentUser ?: return

        val data = hashMapOf(
            "profiles" to jsonToList(profiles()),
            "applications" to jsonToList(applications()),
            "notifications" to jsonToList(notices())
        )

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .set(data, SetOptions.merge())
            .addOnFailureListener {
                Toast.makeText(
                    this,
                    "Cloud Save Failed: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun loadCloudData(onComplete: () -> Unit) {
        val user = auth.currentUser

        if (user == null) {
            onComplete()
            return
        }

        cloudDocument()
            .get()
            .addOnSuccessListener { document ->

                if (document.exists()) {
                    val cloudProfiles = listToJson(document.get("profiles"))
                    val cloudApplications = listToJson(document.get("applications"))
                    val cloudNotices = listToJson(document.get("notifications"))

                    val editor = prefs.edit()

                    if (cloudProfiles.length() > 0 ||
                        profiles().length() == 0) {
                        val single = JSONArray()
                        cloudProfiles.optJSONObject(0)?.let { single.put(it) }
                        editor.putString("profiles", single.toString())
                    }

                    if (cloudApplications.length() > 0 ||
                        applications().length() == 0) {
                        editor.putString(
                            "applications",
                            cloudApplications.toString()
                        )
                    }

                    if (cloudNotices.length() > 0 ||
                        notices().length() == 0) {
                        editor.putString(
                            "notifications",
                            cloudNotices.toString()
                        )
                    }

                    editor.apply()
                } else {
                    saveCloudData()
                }

                onComplete()
            }
            .addOnFailureListener {
                Toast.makeText(
                    this,
                    "Cloud Load Failed: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
                onComplete()
            }
    }

    // --------------------------------------------------
    // STARTUP
    // --------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        window.statusBarColor = navy
        window.navigationBarColor = bg

        createNotificationChannel()
        requestNotificationPermission()

        val user = auth.currentUser

        if (user == null) {
            showLogin()
        } else if (!user.isAnonymous && !user.isEmailVerified) {
            showVerification()
        } else {
            loadCloudData {
                showHome()
                scheduleMonitoring()
            }
        }
    }

    private fun scheduleMonitoring() {
        // WorkManager periodic background minimum is 15 minutes.
        NoticeWorker.schedule(this, 15)
    }

    // --------------------------------------------------
    // NOTIFICATIONS
    // --------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "ali_job_notices",
                "Job Notices & Results",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Job examination and result alerts"
            }

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermission() {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }
    }

    private fun addNotice(
        title: String,
        message: String,
        url: String,
        type: String = "NOTICE"
    ) {
        val arr = notices()

        for (i in 0 until arr.length()) {
            val old = arr.optJSONObject(i) ?: continue
            if (old.optString("url") == url && url.isNotBlank()) return
        }

        val item = JSONObject().apply {
            put("title", title)
            put("message", message)
            put("url", url)
            put("type", type)
            put("date", today)
            put("read", "false")
        }

        val updated = JSONArray()
        updated.put(item)

        for (i in 0 until arr.length()) {
            updated.put(arr.getJSONObject(i))
        }

        saveNotices(updated)
        sendSystemNotification(title, message, url)
    }

    private fun sendSystemNotification(
        title: String,
        message: String,
        url: String
    ) {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("notice_url", url)
        }

        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(
            this,
            "ali_job_notices"
        )
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        val manager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        manager.notify(
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            notification
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        val url = intent.getStringExtra("notice_url")
        if (!url.isNullOrBlank()) openExternal(url)
    }

    // --------------------------------------------------
    // DESIGN HELPERS
    // --------------------------------------------------

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, radius: Int = 18): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    }

    private fun label(
        value: String,
        size: Float = 14f,
        color: Int = ink,
        bold: Boolean = false
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    }

    private fun space(height: Int) {
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun heading(value: String) {
        val t = label(value, 17f, navy, true)
        t.setPadding(dp(2), dp(10), 0, dp(10))
        content.addView(t)
    }

    private fun base(title: String, showNav: Boolean = true) {
        web?.destroy()
        web = null

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(navy, navyLight)
            ).apply {
                cornerRadii = floatArrayOf(
                    0f, 0f, 0f, 0f,
                    dp(22).toFloat(), dp(22).toFloat(),
                    dp(22).toFloat(), dp(22).toFloat()
                )
            }
        }

        header.addView(label("ALI JOB TRACKER", 12f, teal, true))
        header.addView(label(title, 23f, white, true))
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(22))
        }

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (showNav) {
            val nav = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setBackgroundColor(white)
                elevation = dp(8).toFloat()
                setPadding(dp(4), dp(5), dp(4), dp(5))
            }

            listOf(
                "⌂\nHome",
                "♙\nProfile",
                "▤\nJobs",
                "◎\nNotices"
            ).forEach { item ->

                val b = TextView(this).apply {
                    text = item
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTextColor(navy)
                    setPadding(dp(2), dp(7), dp(2), dp(7))

                    setOnClickListener {
                        when (item) {
                            "⌂\nHome" -> showHome()
                            "♙\nProfile" -> showProfiles()
                            "▤\nJobs" -> showApplications()
                            else -> showNoticeCenter()
                        }
                    }
                }

                nav.addView(b, LinearLayout.LayoutParams(0, dp(55), 1f))
            }

            root.addView(nav)
        }

        setContentView(root)
    }

    private fun card(title: String, subtitle: String? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(16))
            background = shape(white, 18)
            elevation = dp(2).toFloat()
        }

        box.addView(label(title, 16f, navy, true))

        if (subtitle != null) {
            val sub = label(subtitle, 13f, muted)
            sub.setPadding(0, dp(7), 0, 0)
            box.addView(sub)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(12)
        content.addView(box, lp)
    }

    private fun statCard(title: String, value: String, color: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = shape(white, 16)
            elevation = dp(2).toFloat()
        }

        box.addView(label(value, 27f, color, true))
        box.addView(label(title, 12f, muted, true))

        content.addView(box, LinearLayout.LayoutParams(0, dp(92), 1f))
    }

    private fun action(labelText: String, fn: () -> Unit) {
        val b = TextView(this).apply {
            text = labelText
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            background = shape(teal, 14)
            setOnClickListener { fn() }
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(11)
        content.addView(b, lp)
    }

    private fun secondaryAction(labelText: String, fn: () -> Unit) {
        val b = TextView(this).apply {
            text = labelText
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(navy)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = shape(white, 14)
            setOnClickListener { fn() }
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        content.addView(b, lp)
    }

    private fun field(
        title: String,
        value: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText {
        val t = label(title, 13f, ink, true)
        t.setPadding(dp(2), dp(9), dp(2), dp(5))
        content.addView(t)

        val e = EditText(this).apply {
            setText(value)
            textSize = 14f
            isSingleLine = true
            this.inputType = inputType
            setTextColor(ink)
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = shape(white, 12)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(5)
        content.addView(e, lp)
        return e
    }

    private fun passwordField(title: String): EditText =
        field(
            title,
            "",
            InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

    // --------------------------------------------------
    // LOGIN & GUEST
    // --------------------------------------------------

    private fun showLogin() {
        base("Welcome", false)

        card(
            "Your Career Companion",
            "চাকরির আবেদন, পরীক্ষা ও ফলাফল ট্র্যাক করুন।"
        )

        heading("Account Login")

        val email = field("Email Address")
        val password = passwordField("Password")

        action("Login") {
            val e = email.text.toString().trim()
            val p = password.text.toString()

            if (e.isBlank() || p.isBlank()) {
                toast("Email ও Password দিন")
                return@action
            }

            auth.signInWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    val user = auth.currentUser

                    if (user != null && !user.isEmailVerified) {
                        showVerification()
                    } else {
                        loadCloudData {
                            showHome()
                            scheduleMonitoring()
                        }
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Login Failed")
                }
        }

        secondaryAction("Create New Account") {
            showSignup()
        }

        secondaryAction("Continue as Guest") {
            auth.signInAnonymously()
                .addOnSuccessListener {
                    loadCloudData {
                        showHome()
                        scheduleMonitoring()
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Guest Login Failed")
                }
        }

        card(
            "Guest Mode",
            "Guest হিসেবে ব্যবহার করতে পারবেন। পরে Email Account যুক্ত করে তথ্য ধরে রাখতে পারবেন।"
        )
    }

    // --------------------------------------------------
    // EMAIL SIGNUP & VERIFICATION
    // --------------------------------------------------

    private fun showSignup() {
        base("Create Account", false)

        card(
            "Create Your Account",
            "অ্যাকাউন্ট তৈরির পর আপনার ইমেইল যাচাই করতে হবে।"
        )

        val email = field("Email Address")
        val password = passwordField("Password (Minimum 6 Characters)")
        val confirm = passwordField("Confirm Password")

        action("Create Account") {
            val e = email.text.toString().trim()
            val p = password.text.toString()
            val c = confirm.text.toString()

            if (e.isBlank() || p.isBlank() || c.isBlank()) {
                toast("সব তথ্য পূরণ করুন")
                return@action
            }

            if (p.length < 6) {
                toast("Password কমপক্ষে ৬ অক্ষরের হতে হবে")
                return@action
            }

            if (p != c) {
                toast("Password মিলছে না")
                return@action
            }

            auth.createUserWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    auth.currentUser?.sendEmailVerification()
                        ?.addOnSuccessListener {
                            showVerification()
                            toast("Verification Email পাঠানো হয়েছে")
                        }
                        ?.addOnFailureListener {
                            toast("Email পাঠানো যায়নি: ${it.message}")
                            showVerification()
                        }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Account Creation Failed")
                }
        }

        secondaryAction("Back to Login") {
            showLogin()
        }
    }

    private fun showVerification() {
        base("Verify Email", false)

        val email = auth.currentUser?.email ?: ""

        card(
            "Email Verification Required",
            "আপনার Email Address:\n$email\n\n" +
                    "ইমেইলের Inbox অথবা Spam Folder-এ গিয়ে Verification Link খুলুন।"
        )

        action("I Have Verified - Refresh") {
            auth.currentUser?.reload()
                ?.addOnSuccessListener {
                    if (auth.currentUser?.isEmailVerified == true) {
                        loadCloudData {
                            showHome()
                            scheduleMonitoring()
                        }
                    } else {
                        toast("এখনো Email Verify হয়নি")
                    }
                }
                ?.addOnFailureListener {
                    toast(it.message ?: "Refresh Failed")
                }
        }

        secondaryAction("Resend Verification Email") {
            auth.currentUser?.sendEmailVerification()
                ?.addOnSuccessListener {
                    toast("Verification Email আবার পাঠানো হয়েছে")
                }
                ?.addOnFailureListener {
                    toast(it.message ?: "Email পাঠানো যায়নি")
                }
        }

        secondaryAction("Logout") {
            auth.signOut()
            showLogin()
        }
    }

    // --------------------------------------------------
    // LINK GUEST ACCOUNT TO EMAIL
    // --------------------------------------------------

    private fun showLinkAccount() {
        val user = auth.currentUser ?: return

        if (!user.isAnonymous) {
            toast("আপনার Email Account আগে থেকেই যুক্ত আছে")
            return
        }

        base("Save Guest Account")

        card(
            "Keep Your Guest Data",
            "Email যুক্ত করলে বর্তমান Guest UID ও Cloud Data একই থাকবে।"
        )

        val email = field("Email Address")
        val password = passwordField("Password (Minimum 6 Characters)")

        action("Link Email Account") {
            val e = email.text.toString().trim()
            val p = password.text.toString()

            if (e.isBlank() || p.length < 6) {
                toast("সঠিক Email ও কমপক্ষে ৬ অক্ষরের Password দিন")
                return@action
            }

            val credential = EmailAuthProvider.getCredential(e, p)

            user.linkWithCredential(credential)
                .addOnSuccessListener {
                    auth.currentUser?.sendEmailVerification()
                        ?.addOnSuccessListener {
                            showVerification()
                            toast("Email যুক্ত হয়েছে। এখন Verify করুন।")
                        }
                        ?.addOnFailureListener {
                            toast("Verification Email পাঠানো যায়নি: ${it.message}")
                            showVerification()
                        }
                }
                .addOnFailureListener {
                    toast(
                        "Account Link Failed: ${it.message}\n" +
                                "এই Email আগে ব্যবহৃত হলে আলাদা Account হতে পারে।"
                    )
                }
        }

        secondaryAction("Back") {
            showHome()
        }
    }

    // --------------------------------------------------
    // HOME
    // --------------------------------------------------

    private fun showHome() {
        base("Dashboard")

        val p = profiles().length()
        val a = applications().length()
        val n = notices().length()

        card(
            "স্বাগতম 👋",
            "আপনার চাকরির আবেদন, পরীক্ষার তারিখ ও প্রয়োজনীয় তথ্য এক জায়গায় রাখুন।"
        )

        heading("Your Overview")

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        content.addView(stats)

        val oldContent = content
        content = stats
        statCard("Profile", p.toString(), teal)
        statCard("Applications", a.toString(), navy)
        content = oldContent

        space(12)

        card(
            "Notice Center",
            "$n টি Notification সংরক্ষিত আছে। নতুন চাকরির নোটিশ ও ফলাফল এখানে দেখুন।"
        )

        action("🔔  Open Notice Center") {
            showNoticeCenter()
        }

        heading("Quick Access")

        action("♙  My Profile / Education") {
            showProfiles()
        }

        secondaryAction("＋  নতুন চাকরির আবেদন") {
            showAddApplication()
        }

        secondaryAction("◎  Teletalk Auto Fill") {
            showTeletalk()
        }

        secondaryAction("✦  AI Assistant") {
            showAI()
        }

        heading("Job Applications")

        val arr = applications()

        if (arr.length() == 0) {
            card(
                "এখনো কোনো আবেদন নেই",
                "নতুন চাকরির আবেদন যোগ করলে এখানে দেখা যাবে।"
            )
        } else {
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)

                card(
                    item.optString("organization", "প্রতিষ্ঠান"),
                    "পদ: ${item.optString("post")}\n" +
                            "আবেদনের তারিখ: ${item.optString("applicationDate")}\n" +
                            "পরীক্ষা: ${item.optString("examDate")}\n" +
                            "Status: ${item.optString("status")}"
                )
            }
        }

        heading("Account")

        if (auth.currentUser?.isAnonymous == true) {
            card(
                "Guest Account",
                "আপনি Guest Mode ব্যবহার করছেন। Email যুক্ত করলে Account আরও সহজে পুনরুদ্ধার করতে পারবেন।"
            )

            action("Save Guest Account with Email") {
                showLinkAccount()
            }
        } else {
            card(
                "Verified Account",
                auth.currentUser?.email ?: "Email Account"
            )
        }

        secondaryAction("Logout") {
            auth.signOut()
            showLogin()
        }
    }

    // --------------------------------------------------
    // AI ASSISTANT
    // --------------------------------------------------

    private fun showAI() {
        base("AI Assistant")

        card(
            "Choose Your AI",
            "API Key প্রয়োজন নেই। AI-এর নিজস্ব ওয়েবসাইট খুলবে।"
        )

        val providers = listOf(
            "ChatGPT" to "https://chatgpt.com/",
            "Gemini" to "https://gemini.google.com/",
            "Claude" to "https://claude.ai/",
            "DeepSeek" to "https://chat.deepseek.com/",
            "Microsoft Copilot" to "https://copilot.microsoft.com/",
            "Perplexity" to "https://www.perplexity.ai/"
        )

        providers.forEach {
            secondaryAction("✦  ${it.first}") {
                openExternal(it.second)
            }
        }
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("লিংক খোলা যাচ্ছে না")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // --------------------------------------------------
    // SINGLE PROFILE
    // --------------------------------------------------

    private fun showProfiles() {
        base("My Profile")

        val arr = profiles()

        if (arr.length() == 0) {
            card(
                "আপনার Profile তৈরি হয়নি",
                "একটি Profile তৈরি করুন। এই Profile সব Job Application ও Auto Fill-এ ব্যবহার হবে।"
            )

            action("＋ Create My Profile") {
                showAddProfile()
            }
            return
        }

        val p = arr.optJSONObject(0) ?: JSONObject()

        card(
            p.optString("name", "নাম নেই"),
            "মোবাইল: ${p.optString("mobile")}\n" +
                    "জন্ম তারিখ: ${p.optString("dob")}\n" +
                    "ইমেইল: ${p.optString("email")}"
        )

        val education = p.optJSONArray("education") ?: JSONArray()

        heading("Education Records")

        if (education.length() == 0) {
            card("Education নেই", "Edit Profile থেকে Education যোগ করুন।")
        } else {
            for (i in 0 until education.length()) {
                val item = education.optJSONObject(i) ?: continue

                card(
                    item.optString("degree", "Education"),
                    "প্রতিষ্ঠান: ${item.optString("institute")}\n" +
                            "Board: ${item.optString("board")}\n" +
                            "Subject/Group: ${item.optString("subject")}\n" +
                            "Passing Year: ${item.optString("year")}\n" +
                            "Result: ${item.optString("result")}\n" +
                            "Roll/Registration: ${item.optString("roll")}"
                )
            }
        }

        action("✎ Edit Profile & Education") {
            showAddProfile()
        }
    }

    // --------------------------------------------------
    // EDUCATION FORM HELPERS
    // --------------------------------------------------

    private fun educationField(
        parent: LinearLayout,
        title: String,
        value: String = ""
    ): EditText {
        val t = label(title, 12f, ink, true)
        t.setPadding(dp(2), dp(7), dp(2), dp(4))
        parent.addView(t)

        val e = EditText(this).apply {
            setText(value)
            textSize = 14f
            isSingleLine = true
            setTextColor(ink)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = shape(white, 10)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(4)
        parent.addView(e, lp)
        return e
    }

    private fun addEducationForm(
        area: LinearLayout,
        existing: JSONObject?,
        index: Int,
        onRemove: (LinearLayout) -> Unit
    ): EducationForm {

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = shape(Color.rgb(232, 241, 248), 14)
        }

        val panelLp = LinearLayout.LayoutParams(-1, -2)
        panelLp.bottomMargin = dp(12)
        area.addView(panel, panelLp)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        titleRow.addView(
            label("Education ${index + 1}", 15f, navy, true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        val remove = TextView(this).apply {
            text = "✕ Remove"
            textSize = 12f
            setTextColor(Color.RED)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { onRemove(panel) }
        }

        titleRow.addView(remove)
        panel.addView(titleRow)

        val degreeSpinner = Spinner(this)
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            educationStages
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        degreeSpinner.adapter = adapter

        val savedDegree = existing?.optString("degree") ?: ""
        val stageIndex = educationStages.indexOf(savedDegree)
        val customValue = if (stageIndex < 0) savedDegree else ""

        degreeSpinner.setSelection(
            if (stageIndex >= 0) stageIndex else educationStages.lastIndex
        )

        panel.addView(label("Education Level", 12f, ink, true))
        panel.addView(degreeSpinner)

        val customDegree = educationField(
            panel,
            "Custom Education Name",
            customValue
        )

        fun updateCustomVisibility() {
            customDegree.visibility =
                if (degreeSpinner.selectedItemPosition == educationStages.lastIndex) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
        }

        degreeSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    updateCustomVisibility()
                }
            }

        updateCustomVisibility()

        val institute = educationField(
            panel,
            "Institute / University",
            existing?.optString("institute") ?: ""
        )

        val board = educationField(
            panel,
            "Board",
            existing?.optString("board") ?: ""
        )

        val subject = educationField(
            panel,
            "Subject / Group",
            existing?.optString("subject") ?: ""
        )

        val year = educationField(
            panel,
            "Passing Year",
            existing?.optString("year") ?: ""
        )

        val result = educationField(
            panel,
            "Result / GPA / CGPA",
            existing?.optString("result") ?: ""
        )

        val roll = educationField(
            panel,
            "Roll / Registration Number",
            existing?.optString("roll") ?: ""
        )

        return EducationForm(
            panel,
            degreeSpinner,
            customDegree,
            institute,
            board,
            subject,
            year,
            result,
            roll
        )
    }

    // --------------------------------------------------
    // ADD / EDIT SINGLE PROFILE
    // --------------------------------------------------

    private fun showAddProfile() {
        base("My Profile & Education", false)

        val oldArray = profiles()
        val old = oldArray.optJSONObject(0) ?: JSONObject()

        card(
            "Personal Information",
            "আপনার একটি Profile থাকবে। সব Job Application এবং Teletalk Auto Fill এই তথ্য ব্যবহার করবে।"
        )

        val name = field(
            "Applicant Name (English)",
            old.optString("name")
        )
        val bangla = field(
            "আবেদনকারীর নাম (বাংলা)",
            old.optString("bangla")
        )
        val father = field(
            "Father's Name",
            old.optString("father")
        )
        val mother = field(
            "Mother's Name",
            old.optString("mother")
        )
        val dob = field(
            "Date of Birth (DD-MM-YYYY)",
            old.optString("dob")
        )
        val mobile = field(
            "Mobile Number",
            old.optString("mobile"),
            InputType.TYPE_CLASS_PHONE
        )
        val email = field(
            "Email",
            old.optString("email")
        )
        val nid = field(
            "NID / Birth Registration",
            old.optString("nid")
        )
        val address = field(
            "Present Address",
            old.optString("address")
        )
        val permanent = field(
            "Permanent Address",
            old.optString("permanent")
        )

        heading("Education Information")

        card(
            "Add Your Education",
            "প্রথমে JSC / সমমান থাকবে। এরপর + Add Education দিয়ে পরবর্তী যোগ করুন। যেটি আপনার নেই সেটি Remove করতে পারবেন।"
        )

        val educationArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(educationArea)

        val educationForms = mutableListOf<EducationForm>()

        val savedEducation = old.optJSONArray("education")

        if (savedEducation != null && savedEducation.length() > 0) {
            for (i in 0 until savedEducation.length()) {
                val item = savedEducation.optJSONObject(i) ?: continue

                val form = addEducationForm(
                    educationArea,
                    item,
                    educationForms.size
                ) { panel ->
                    educationArea.removeView(panel)
                    educationForms.removeAll { it.panel == panel }
                    refreshEducationTitles(educationForms)
                }

                educationForms.add(form)
            }
        } else {
            // Migrate legacy SSC/HSC data without losing it.
            val legacySsc = listOf(
                old.optString("sscRoll"),
                old.optString("sscBoard"),
                old.optString("sscYear"),
                old.optString("sscGpa")
            )

            val legacyHsc = listOf(
                old.optString("hscRoll"),
                old.optString("hscBoard"),
                old.optString("hscYear"),
                old.optString("hscGpa")
            )

            val hasSsc = legacySsc.any { it.isNotBlank() }
            val hasHsc = legacyHsc.any { it.isNotBlank() }

            if (hasSsc) {
                val item = JSONObject().apply {
                    put("degree", "SSC / সমমান")
                    put("roll", legacySsc[0])
                    put("board", legacySsc[1])
                    put("year", legacySsc[2])
                    put("result", legacySsc[3])
                }

                educationForms.add(
                    addEducationForm(
                        educationArea,
                        item,
                        educationForms.size
                    ) { panel ->
                        educationArea.removeView(panel)
                        educationForms.removeAll { it.panel == panel }
                        refreshEducationTitles(educationForms)
                    }
                )
            }

            if (hasHsc) {
                val item = JSONObject().apply {
                    put("degree", "HSC / সমমান")
                    put("roll", legacyHsc[0])
                    put("board", legacyHsc[1])
                    put("year", legacyHsc[2])
                    put("result", legacyHsc[3])
                }

                educationForms.add(
                    addEducationForm(
                        educationArea,
                        item,
                        educationForms.size
                    ) { panel ->
                        educationArea.removeView(panel)
                        educationForms.removeAll { it.panel == panel }
                        refreshEducationTitles(educationForms)
                    }
                )
            }

            if (educationForms.isEmpty()) {
                educationForms.add(
                    addEducationForm(
                        educationArea,
                        JSONObject().put("degree", "JSC / সমমান"),
                        0
                    ) { panel ->
                        educationArea.removeView(panel)
                        educationForms.removeAll { it.panel == panel }
                        refreshEducationTitles(educationForms)
                    }
                )
            }
        }

        action("＋ Add Education") {
            val nextIndex = educationForms.size.coerceAtMost(
                educationStages.lastIndex
            )

            val defaultItem = JSONObject().put(
                "degree",
                educationStages[nextIndex]
            )

            val form = addEducationForm(
                educationArea,
                defaultItem,
                educationForms.size
            ) { panel ->
                educationArea.removeView(panel)
                educationForms.removeAll { it.panel == panel }
                refreshEducationTitles(educationForms)
            }

            educationForms.add(form)
            refreshEducationTitles(educationForms)
        }

        action("Save Profile") {
            if (name.text.isBlank() || mobile.text.isBlank()) {
                toast("নাম ও মোবাইল নম্বর দিন")
                return@action
            }

            val educationArray = JSONArray()

            educationForms.forEach { form ->
                val degree =
                    if (form.degree.selectedItemPosition == educationStages.lastIndex) {
                        form.customDegree.text.toString().trim()
                            .ifBlank { "Other / Custom" }
                    } else {
                        educationStages[form.degree.selectedItemPosition]
                    }

                val item = JSONObject().apply {
                    put("degree", degree)
                    put("institute", form.institute.text.toString().trim())
                    put("board", form.board.text.toString().trim())
                    put("subject", form.subject.text.toString().trim())
                    put("year", form.year.text.toString().trim())
                    put("result", form.result.text.toString().trim())
                    put("roll", form.roll.text.toString().trim())
                }

                educationArray.put(item)
            }

            val obj = JSONObject().apply {
                put("name", name.text.toString().trim())
                put("bangla", bangla.text.toString().trim())
                put("father", father.text.toString().trim())
                put("mother", mother.text.toString().trim())
                put("dob", dob.text.toString().trim())
                put("mobile", mobile.text.toString().trim())
                put("email", email.text.toString().trim())
                put("nid", nid.text.toString().trim())
                put("address", address.text.toString().trim())
                put("permanent", permanent.text.toString().trim())
                put("education", educationArray)
            }

            // Always save exactly one profile.
            val oneProfile = JSONArray().put(obj)
            saveProfiles(oneProfile)

            toast("Profile ও Education সংরক্ষণ করা হয়েছে")
            showProfiles()
        }

        secondaryAction("Cancel") {
            showProfiles()
        }
    }

    private fun refreshEducationTitles(forms: List<EducationForm>) {
        forms.forEachIndexed { index, form ->
            val titleRow = form.panel.getChildAt(0) as? LinearLayout
            val title = titleRow?.getChildAt(0) as? TextView
            title?.text = "Education ${index + 1}"
        }
    }

    // --------------------------------------------------
    // APPLICATIONS
    // --------------------------------------------------

    private fun showApplications() {
        base("My Applications")

        val arr = applications()

        if (arr.length() == 0) {
            card("কোনো আবেদন নেই", "চাকরির আবেদন যোগ করুন।")
        }

        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)

            card(
                a.optString("organization", "প্রতিষ্ঠান"),
                "পদ: ${a.optString("post")}\n" +
                        "Application Date: ${a.optString("applicationDate")}\n" +
                        "Roll: ${a.optString("roll")}\n" +
                        "User ID: ${a.optString("userId")}\n" +
                        "Exam: ${a.optString("examDate")}\n" +
                        "Status: ${a.optString("status")}"
            )

            val url = a.optString("url")
            if (url.startsWith("https://")) {
                secondaryAction("Open Official Website") {
                    openExternal(url)
                }
            }

            val noticeUrl = a.optString("noticeUrl")
            if (noticeUrl.startsWith("https://")) {
                secondaryAction("Open Custom Notice Page") {
                    openExternal(noticeUrl)
                }
            }
        }

        action("＋  নতুন আবেদন যোগ করুন") {
            showAddApplication()
        }
    }

    private fun showAddApplication() {
        base("Add Application", false)

        card(
            "Job Information",
            "আবেদনের তারিখ সঠিকভাবে দিন। এর আগের নোটিশ নতুন নোটিশ হিসেবে দেখানো হবে না।"
        )

        val org = field("প্রতিষ্ঠানের নাম")
        val post = field("পদের নাম")
        val url = field("Official Website / Application URL")
        val noticeUrl = field("Custom Notice URL (Optional)")
        val roll = field("Roll Number")
        val uid = field("User ID")
        val applicationDate = field("Application Date (YYYY-MM-DD)", today)
        val exam = field("Exam Date (Optional)")
        val status = field("Status", "Applied")

        action("Save Application") {
            if (
                org.text.isBlank() ||
                post.text.isBlank() ||
                applicationDate.text.isBlank()
            ) {
                toast("প্রতিষ্ঠান, পদ ও আবেদনের তারিখ দিন")
                return@action
            }

            val obj = JSONObject().apply {
                put("organization", org.text.toString().trim())
                put("post", post.text.toString().trim())
                put("url", url.text.toString().trim())
                put("noticeUrl", noticeUrl.text.toString().trim())
                put("roll", roll.text.toString().trim())
                put("userId", uid.text.toString().trim())
                put("applicationDate", applicationDate.text.toString().trim())
                put("examDate", exam.text.toString().trim())
                put("status", status.text.toString().trim())
            }

            val updated = applications()
            updated.put(obj)
            saveApplications(updated)

            toast("আবেদন সংরক্ষণ করা হয়েছে")
            showApplications()
        }

        secondaryAction("Cancel") {
            showApplications()
        }
    }

    // --------------------------------------------------
    // NOTICE CENTER
    // --------------------------------------------------

    private fun showNoticeCenter() {
        base("Notice Center")

        val arr = notices()

        card(
            "Notice & Result History",
            "সর্বশেষ Notification সবার উপরে থাকবে। কোনো নোটিশ খুলতে তার লিংকে চাপ দিন।"
        )

        action("Check Saved Applications") {
            scheduleMonitoring()
            toast("Monitoring Schedule করা হয়েছে")
        }

        if (arr.length() == 0) {
            card(
                "No Notifications Yet",
                "নতুন নোটিশ বা ফলাফল পাওয়া গেলে এখানে দেখা যাবে।"
            )
        }

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue

            val title = item.optString("title", "Job Notice")
            val message = item.optString("message")
            val url = item.optString("url")
            val type = item.optString("type")
            val date = item.optString("date")

            val displayTitle = when (type) {
                "SUCCESS" -> "অভিনন্দন! 🎉 $title"
                "UNSUCCESSFUL" -> "দুঃখিত — $title"
                else -> title
            }

            card(displayTitle, "$message\n\nতারিখ: $date")

            if (url.startsWith("https://")) {
                secondaryAction("Open Official Notice / Result") {
                    openExternal(url)
                }
            }
        }
    }

    // --------------------------------------------------
    // TELETALK
    // --------------------------------------------------

    private fun showTeletalk() {
        base("Teletalk Auto Fill")

        card(
            "কীভাবে ব্যবহার করবেন?",
            "১. Profile-এ তথ্য সংরক্ষণ করুন।\n" +
                    "২. অফিসিয়াল Teletalk URL দিন।\n" +
                    "৩. ওয়েবসাইট খুলুন।\n" +
                    "৪. Auto Fill চাপুন।\n" +
                    "৫. সব তথ্য যাচাই করে নিজে Submit করুন।"
        )

        val url = field("Official Teletalk Application URL")

        action("Open Teletalk Website") {
            val u = url.text.toString().trim()
            val uri = Uri.parse(u)
            val host = uri.host ?: ""

            if (
                uri.scheme != "https" ||
                !(host == "teletalk.com.bd" ||
                        host.endsWith(".teletalk.com.bd"))
            ) {
                toast("শুধু HTTPS Teletalk official domain ব্যবহার করুন")
                return@action
            }

            openTeletalkWeb(u)
        }
    }

    private fun openTeletalkWeb(url: String) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(14))
            setBackgroundColor(navy)
        }

        header.addView(label("ALI JOB TRACKER", 12f, teal, true))
        header.addView(label("Teletalk Application", 20f, white, true))
        root.addView(header)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(white)
        }

        fun toolButton(text: String, callback: () -> Unit): TextView {
            return TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                setTextColor(navy)
                background = shape(bg, 12)
                setPadding(dp(10), dp(13), dp(10), dp(13))
                setOnClickListener { callback() }
            }
        }

        bar.addView(
            toolButton("Auto Fill") { injectProfile() },
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        bar.addView(
            toolButton("Reload") { web?.reload() },
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(6)
            }
        )

        bar.addView(
            toolButton("Back") {
                web?.destroy()
                web = null
                showTeletalk()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(6)
            }
        )

        root.addView(bar)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val host = request?.url?.host ?: return true

                    return !(host == "teletalk.com.bd" ||
                            host.endsWith(".teletalk.com.bd"))
                }
            }

            loadUrl(url)
        }

        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    // --------------------------------------------------
    // DYNAMIC EDUCATION AUTO FILL
    // --------------------------------------------------

    private fun injectProfile() {
        val arr = profiles()

        if (arr.length() == 0) {
            toast("আগে একটি Profile তৈরি করুন")
            return
        }

        val p = arr.optJSONObject(0) ?: run {
            toast("Profile পাওয়া যায়নি")
            return
        }

        val education = p.optJSONArray("education") ?: JSONArray()

        val educationData = JSONArray()

        for (i in 0 until education.length()) {
            val item = education.optJSONObject(i) ?: continue

            educationData.put(
                JSONObject().apply {
                    put("degree", item.optString("degree"))
                    put("institute", item.optString("institute"))
                    put("board", item.optString("board"))
                    put("subject", item.optString("subject"))
                    put("year", item.optString("year"))
                    put("result", item.optString("result"))
                    put("roll", item.optString("roll"))
                }
            )
        }

        val data = JSONObject().apply {
            put("name", p.optString("name"))
            put("bangla", p.optString("bangla"))
            put("father", p.optString("father"))
            put("mother", p.optString("mother"))
            put("dob", p.optString("dob"))
            put("mobile", p.optString("mobile"))
            put("email", p.optString("email"))
            put("nid", p.optString("nid"))
            put("address", p.optString("address"))
            put("permanent", p.optString("permanent"))
            put("education", educationData)
        }

        val js = """
            (function(){
              const d = $data;
              const rules = [
                [/applicant.?name|candidate.?name|full.?name/i, d.name],
                [/bangla.?name/i, d.bangla],
                [/father.?name/i, d.father],
                [/mother.?name/i, d.mother],
                [/date.?of.?birth|birth.?date|dob/i, d.dob],
                [/mobile|phone|contact/i, d.mobile],
                [/e.?mail/i, d.email],
                [/nid|national.?id/i, d.nid],
                [/present.?address/i, d.address],
                [/permanent.?address/i, d.permanent]
              ];

              let count = 0;

              function setValue(el, val) {
                if (!val || !el || el.disabled || el.type === 'file') return false;

                if (el.tagName === 'SELECT') {
                  const option = [...el.options].find(o =>
                    o.text.toLowerCase().includes(String(val).toLowerCase()) ||
                    o.value.toLowerCase() === String(val).toLowerCase()
                  );
                  if (!option) return false;
                  el.value = option.value;
                } else {
                  el.value = val;
                }

                el.dispatchEvent(new Event('input', {bubbles:true}));
                el.dispatchEvent(new Event('change', {bubbles:true}));
                return true;
              }

              document.querySelectorAll('input,textarea,select').forEach(el => {
                const hint = [
                  el.name, el.id, el.placeholder,
                  el.getAttribute('aria-label'),
                  el.getAttribute('autocomplete')
                ].join(' ');

                for (const [re,val] of rules) {
                  if (val && re.test(hint) && setValue(el,val)) {
                    count++;
                    break;
                  }
                }
              });

              const edu = d.education || [];

              edu.forEach(item => {
                const degree = item.degree || '';
                const prefix = degree
                  .replace('/ সমমান','')
                  .replace('/ সমমান','')
                  .trim();

                const eduRules = [
                  [new RegExp(prefix + '.?roll|roll.?number', 'i'), item.roll],
                  [new RegExp(prefix + '.?board|board', 'i'), item.board],
                  [new RegExp(prefix + '.?year|passing.?year', 'i'), item.year],
                  [new RegExp(prefix + '.?gpa|result|cgpa', 'i'), item.result],
                  [/institute|school|college|university/i, item.institute],
                  [/subject|group|department/i, item.subject]
                ];

                document.querySelectorAll('input,textarea,select').forEach(el => {
                  const hint = [
                    el.name, el.id, el.placeholder,
                    el.getAttribute('aria-label')
                  ].join(' ');

                  for (const [re,val] of eduRules) {
                    if (val && re.test(hint) && setValue(el,val)) {
                      count++;
                      break;
                    }
                  }
                });
              });

              return count;
            })();
        """.trimIndent()

        web?.evaluateJavascript(js) { result ->
            toast("Auto Fill: $result টি field match হয়েছে। সব তথ্য যাচাই করুন।")
        }
    }

    // --------------------------------------------------
    // BACK BUTTON
    // --------------------------------------------------

    override fun onBackPressed() {
        if (web != null) {
            web?.destroy()
            web = null
            showTeletalk()
        } else if (auth.currentUser == null) {
            showLogin()
        } else {
            showHome()
        }
    }
}
